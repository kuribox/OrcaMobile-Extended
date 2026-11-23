package ru.ytkab0bp.slicebeam.engine;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

import ru.ytkab0bp.slicebeam.SliceBeam;
import ru.ytkab0bp.slicebeam.config.ConfigObject;
import ru.ytkab0bp.slicebeam.slic3r.Model;

/**
 * The plate shared between the app screen and the server process.
 *
 * <p>Two processes cannot share a native {@link Model}: the engine owns its own plate on purpose (that
 * is what keeps a native crash from taking the app down). So the plate travels as a `.gcode`-less 3MF
 * snapshot plus a revision stamp:
 *
 * <pre>
 *   filesDir/plate/plate.3mf   the geometry, transforms included
 *   filesDir/plate/plate.json  {"rev":N,"source":"app|engine","ts":...}
 *   filesDir/plate/sync.ini    the config used to export it
 * </pre>
 *
 * Whoever changes the plate writes a new revision and says who did it; the other side applies it when
 * the revision it has seen is older. That is what makes "move the part in the browser" show up on the
 * phone, and "slice what is on the phone" use the same parts.
 */
public final class PlateSync {

    public static final String SOURCE_APP = "app";
    public static final String SOURCE_ENGINE = "engine";

    private PlateSync() {}

    public static final class Rev {
        public long rev;
        public String source = "";
        public long ts;
    }

    public static File dir(Context context) {
        File dir = new File(context.getFilesDir(), "plate");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return dir;
    }

    public static File plateFile(Context context) {
        return new File(dir(context), "plate.3mf");
    }

    private static File metaFile(Context context) {
        return new File(dir(context), "plate.json");
    }

    private static File configFile(Context context) {
        return new File(dir(context), "sync.ini");
    }

    public static Rev read(Context context) {
        Rev rev = new Rev();
        try {
            File file = metaFile(context);
            if (!file.isFile()) return rev;
            byte[] buffer = new byte[512];
            java.io.FileInputStream in = new java.io.FileInputStream(file);
            int read = in.read(buffer);
            in.close();
            if (read <= 0) return rev;
            java.util.Map<String, Object> json =
                    Json.parseObject(new String(buffer, 0, read, StandardCharsets.UTF_8));
            rev.rev = (long) Json.number(json, "rev", 0);
            rev.source = Json.string(json, "source", "");
            rev.ts = (long) Json.number(json, "ts", 0);
        } catch (Throwable ignored) {
        }
        return rev;
    }

    /**
     * Exports the plate and bumps the revision. Caller guarantees it holds the model on the thread that
     * owns it: the GL thread in the app, the engine thread in ":engine".
     */
    public static Rev publish(Context context, Model model, String source) {
        if (model == null) return read(context);
        Rev previous = read(context);
        Rev next = new Rev();
        next.rev = previous.rev + 1;
        next.source = source;
        next.ts = System.currentTimeMillis();
        File plate = plateFile(context);
        File plateTemp = new File(plate.getParentFile(), "plate.3mf.tmp");
        File meta = metaFile(context);
        File metaTemp = new File(meta.getParentFile(), "plate.json.tmp");
        try {
            File config = writeConfig(context);
            // Write the snapshot next to the real one and rename it: the other process reads this file
            // from its own thread, and half a 3MF is not something the native reader survives.
            model.export3mf(config.getAbsolutePath(), plateTemp.getAbsolutePath());
            if (plate.exists() && !plate.delete()) return previous;
            if (!plateTemp.renameTo(plate)) return previous;
            StringBuilder sb = new StringBuilder("{");
            sb.append("\"rev\":").append(next.rev);
            sb.append(",\"source\":").append(Json.str(next.source));
            sb.append(",\"ts\":").append(next.ts);
            sb.append('}');
            FileOutputStream out = new FileOutputStream(metaTemp, false);
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            out.close();
            if (meta.exists() && !meta.delete()) return previous;
            if (!metaTemp.renameTo(meta)) return previous;
        } catch (Throwable t) {
            //noinspection ResultOfMethodCallIgnored
            plateTemp.delete();
            //noinspection ResultOfMethodCallIgnored
            metaTemp.delete();
            return previous;
        }
        return next;
    }

    // ------------------------------------------------------------------ plain export (no revision)

    /** Exports the model to {@code target} without touching the shared revision. */
    public static void exportTo(Context context, Model model, File target) throws Exception {
        File temp = new File(target.getParentFile(), target.getName() + ".tmp");
        File config = writeConfig(context);
        model.export3mf(config.getAbsolutePath(), temp.getAbsolutePath());
        if (target.exists() && !target.delete()) throw new java.io.IOException("cannot replace " + target);
        if (!temp.renameTo(target)) throw new java.io.IOException("cannot rename " + temp);
    }

    // ------------------------------------------------------------------ web session

    /** The browser pings while a tab is open; the phone enables "send to web" only while this is fresh. */
    public static final long SESSION_TTL_MS = 25_000;

    private static File sessionFile(Context context) {
        return new File(dir(context), "web_session.txt");
    }

    public static void touchWebSession(Context context) {
        try {
            File file = sessionFile(context);
            long now = System.currentTimeMillis();
            // Writing on every poll is pointless churn: once every few seconds is enough.
            if (file.isFile() && now - file.lastModified() < 3000) return;
            FileOutputStream out = new FileOutputStream(file, false);
            out.write(String.valueOf(now).getBytes(StandardCharsets.UTF_8));
            out.close();
        } catch (Throwable ignored) {
        }
    }

    public static void endWebSession(Context context) {
        //noinspection ResultOfMethodCallIgnored
        sessionFile(context).delete();
    }

    public static boolean webSessionOpen(Context context) {
        File file = sessionFile(context);
        return file.isFile() && System.currentTimeMillis() - file.lastModified() < SESSION_TTL_MS;
    }

    // ------------------------------------------------------------------ phone settings, for the web

    /** Writes the phone's unsaved edits and chosen presets so the browser can take them over. */
    public static void writeAppConfig(Context context) {
        try {
            StringBuilder sb = new StringBuilder("{");
            sb.append("\"print\":").append(valuesJson(ru.ytkab0bp.slicebeam.SliceBeam.LIVE_DIFF_PRINT));
            sb.append(",\"filament\":").append(valuesJson(ru.ytkab0bp.slicebeam.SliceBeam.LIVE_DIFF_FILAMENT));
            sb.append(",\"printer\":").append(valuesJson(ru.ytkab0bp.slicebeam.SliceBeam.LIVE_DIFF_PRINTER));
            sb.append(",\"selection\":{");
            java.util.Map<String, String> chosen = ru.ytkab0bp.slicebeam.SliceBeam.CONFIG == null
                    || ru.ytkab0bp.slicebeam.SliceBeam.CONFIG.presets == null ? null
                    : ru.ytkab0bp.slicebeam.SliceBeam.CONFIG.presets.values;
            boolean first = true;
            if (chosen != null) {
                for (java.util.Map.Entry<String, String> entry : chosen.entrySet()) {
                    if (entry.getKey() == null || entry.getValue() == null) continue;
                    if (!first) sb.append(',');
                    first = false;
                    sb.append(Json.str(entry.getKey())).append(':').append(Json.str(entry.getValue()));
                }
            }
            sb.append("}}");
            writeAtomically(new File(dir(context), "app_config.json"), sb.toString());
        } catch (Throwable ignored) {
        }
    }

    private static String valuesJson(ru.ytkab0bp.slicebeam.config.ConfigObject object) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (java.util.Map.Entry<String, String> entry : object.values.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) continue;
            if (!first) sb.append(',');
            first = false;
            sb.append(Json.str(entry.getKey())).append(':').append(Json.str(entry.getValue()));
        }
        return sb.append('}').toString();
    }

    private static void writeAtomically(File target, String content) throws java.io.IOException {
        File temp = new File(target.getParentFile(), target.getName() + ".tmp");
        FileOutputStream out = new FileOutputStream(temp, false);
        out.write(content.getBytes(StandardCharsets.UTF_8));
        out.close();
        if (target.exists() && !target.delete()) throw new java.io.IOException("cannot replace " + target);
        if (!temp.renameTo(target)) throw new java.io.IOException("cannot rename " + temp);
    }

    // ------------------------------------------------------------------ last slice

    /** What the server last sliced, so the app can show the same result. */
    public static final class SliceInfo {
        public long rev;
        public String file = "";
        public String stats = "{}";
        public long ts;
    }

    private static File sliceFile(Context context) {
        return new File(dir(context), "slice.json");
    }

    public static SliceInfo readSlice(Context context) {
        SliceInfo info = new SliceInfo();
        try {
            File file = sliceFile(context);
            if (!file.isFile()) return info;
            byte[] buffer = new byte[8192];
            java.io.FileInputStream in = new java.io.FileInputStream(file);
            int read = in.read(buffer);
            in.close();
            if (read <= 0) return info;
            java.util.Map<String, Object> json =
                    Json.parseObject(new String(buffer, 0, read, StandardCharsets.UTF_8));
            info.rev = (long) Json.number(json, "rev", 0);
            info.file = Json.string(json, "file", "");
            info.ts = (long) Json.number(json, "ts", 0);
            Object stats = json.get("stats");
            info.stats = stats == null ? "{}" : String.valueOf(stats);
        } catch (Throwable ignored) {
        }
        return info;
    }

    /** Called by the engine after a slice: bumps its own revision so the app picks it up. */
    public static SliceInfo publishSlice(Context context, File gcode, String statsJson) {
        SliceInfo previous = readSlice(context);
        SliceInfo next = new SliceInfo();
        next.rev = previous.rev + 1;
        next.file = gcode == null ? "" : gcode.getAbsolutePath();
        next.stats = statsJson == null ? "{}" : statsJson;
        next.ts = System.currentTimeMillis();
        File temp = new File(dir(context), "slice.json.tmp");
        File target = sliceFile(context);
        try {
            StringBuilder sb = new StringBuilder("{");
            sb.append("\"rev\":").append(next.rev);
            sb.append(",\"file\":").append(Json.str(next.file));
            sb.append(",\"ts\":").append(next.ts);
            sb.append(",\"stats\":").append(next.stats);
            sb.append('}');
            FileOutputStream out = new FileOutputStream(temp, false);
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            out.close();
            if (target.exists() && !target.delete()) return previous;
            if (!temp.renameTo(target)) return previous;
        } catch (Throwable t) {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
            return previous;
        }
        return next;
    }

    /** The configuration the snapshot is exported with: the live one, without touching the slice file. */
    private static File writeConfig(Context context) throws Exception {
        File target = configFile(context);
        ConfigObject single = SliceBeam.buildCurrentConfigObject();
        FileOutputStream out = new FileOutputStream(target, false);
        out.write(single.serialize().getBytes(StandardCharsets.UTF_8));
        out.close();
        return target;
    }
}
