package ru.ytkab0bp.slicebeam.engine;

import android.content.Context;
import android.os.Process;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import ru.ytkab0bp.slicebeam.SliceBeam;
import ru.ytkab0bp.slicebeam.config.ConfigObject;
import ru.ytkab0bp.slicebeam.slic3r.Bed3D;
import ru.ytkab0bp.slicebeam.slic3r.ConfigOptionDef;
import ru.ytkab0bp.slicebeam.slic3r.GCodeProcessorResult;
import ru.ytkab0bp.slicebeam.slic3r.Model;
import ru.ytkab0bp.slicebeam.slic3r.PrintConfigDef;
import ru.ytkab0bp.slicebeam.slic3r.Slic3rConfigWrapper;
import ru.ytkab0bp.slicebeam.utils.GCodeStats;
import ru.ytkab0bp.slicebeam.utils.GCodeThumbnail;
import ru.ytkab0bp.slicebeam.utils.HostTransfer;
import ru.ytkab0bp.slicebeam.utils.Vec3d;

/**
 * The plate of the local server.
 *
 * <p>It owns its own {@link Model}: the plate on screen belongs to the GL thread and to the user's
 * fingers, and the previous attempt crashed exactly by mutating that one from the server thread. Here
 * nothing is shared with the UI, every native call happens on the engine thread (see
 * {@link EngineQueue}) and a native death takes only this process down.
 *
 * <p>Profiles are read from the app's own {@code slic3r.ini} (so a preset picked on the phone shows up
 * here) but this class never writes it: web edits and the web's preset selection live in
 * {@code engine_overrides.json}, because two processes writing the same profile file is how settings
 * get lost.
 */
public final class RemotePlate implements Engine {

    private static final String LIST_PRINT = "print";
    private static final String LIST_FILAMENT = "filament";
    private static final String LIST_PRINTER = "printer";
    private static final String[] LISTS = {LIST_PRINT, LIST_FILAMENT, LIST_PRINTER};

    private static final Pattern TIME = Pattern.compile("(?i)^;\\s*estimated printing time[^=]*=\\s*(.*)$");
    private static final Pattern WEIGHT = Pattern.compile("(?i)^;\\s*total filament weight \\[g\\]\\s*=\\s*(.*)$");
    private static final Pattern DURATION = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*([dhms])", Pattern.CASE_INSENSITIVE);

    private final Context context;
    private final File workDir;
    private final File overrideFile;
    private final EngineQueue queue;
    private final SliceJob job;

    private final Model model = new Model();
    private final List<Part> parts = new ArrayList<>();
    private final Map<String, Map<String, String>> overrides = new LinkedHashMap<>();
    private final Map<String, String> selection = new LinkedHashMap<>();

    private Bed3D bed;
    private int configVersion;
    private int bedConfigVersion = -1;
    private long iniStamp = -1;
    private long lastSyncRev = -1;
    private GCodeProcessorResult lastResult;
    private File lastGcode;
    private SliceResult lastSlice;
    private String lastError = "";

    public RemotePlate(Context context, EngineQueue queue, SliceJob job) {
        this.context = context.getApplicationContext();
        this.workDir = new File(this.context.getCacheDir(), "engine");
        //noinspection ResultOfMethodCallIgnored
        workDir.mkdirs();
        this.overrideFile = new File(this.context.getFilesDir(), "engine_overrides.json");
        this.queue = queue;
        this.job = job;
        for (String list : LISTS) overrides.put(list, new LinkedHashMap<>());
        loadOverrides();
        lastSyncRev = PlateSync.read(context).rev;
        restoreWeb();
    }

    // ------------------------------------------------------------------ parts

    private static final class Part {
        int id;
        String name;
        File source;
        String ext;
        int first;
        int count;
    }

    @Override
    public int addPart(String name, File source) throws Exception {
        // No pull here: this plate is the owner. Pulling would add whatever the phone had on its bed
        // to the file being uploaded, and the same model ended up twice.
        ensureProfiles();
        Model incoming = new Model(source, 1);
        int added = incoming.getObjectsCount();
        if (added <= 0) {
            incoming.release();
            throw new IllegalArgumentException("model_empty");
        }
        int first = model.getObjectsCount();
        for (int i = 0; i < added; i++) model.addObject(incoming, i);
        incoming.release();
        model.resetBoundingBox();

        String ext = extensionOf(name);
        int firstPartId = -1;
        List<Part> created = "stl".equals(ext) ? null : bakeAsStl(first, added, name, null);
        if (created == null) {
            Part part = new Part();
            part.id = nextId();
            part.name = name;
            part.source = source;
            part.ext = ext;
            part.first = first;
            part.count = added;
            parts.add(part);
            firstPartId = part.id;
        } else {
            firstPartId = created.get(0).id;
        }
        recomputeFirsts();
        // Only the new part is placed: what the user already arranged stays where it is.
        placeNew(first, model.getObjectsCount() - first);
        lastError = "";
        persistWeb();
        return firstPartId;
    }

    // ------------------------------------------------------------------ placing and baking

    private File bakedDir() {
        File dir = new File(PlateSync.dir(context), "web_sources");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return dir;
    }

    /** Deletes baked STL files that no part uses any more. */
    private void pruneBaked() {
        File[] files = bakedDir().listFiles();
        if (files == null) return;
        for (File file : files) {
            boolean used = false;
            for (Part part : parts) {
                if (part.source != null && part.source.equals(file)) {
                    used = true;
                    break;
                }
            }
            if (!used) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        }
    }

    /**
     * Turns the objects [first, first + count) into plain STL-backed objects.
     *
     * <p>The browser draws STL only, and the native layer cannot hand out a mesh. So the model is exported
     * to 3MF, the triangles are read back here ({@link ThreeMfReader}), written as one STL per object, and
     * each object is re-created from its STL. From then on a part that came from a 3MF, a STEP, an OBJ or
     * the phone behaves exactly like an uploaded STL: the same file feeds the page and the same transform
     * pipeline moves it. Returns the new parts, or null when anything fails (the caller keeps the originals).
     */
    private List<Part> bakeAsStl(int first, int count, String baseName, List<String> names) {
        List<Model> loaded = new ArrayList<>();
        List<File> files = new ArrayList<>();
        try {
            File snapshot = new File(workDir, "bake.3mf");
            PlateSync.exportTo(context, model, snapshot);
            List<ThreeMfReader.Item> items = ThreeMfReader.read(snapshot);
            //noinspection ResultOfMethodCallIgnored
            snapshot.delete();
            // The export lists the objects in model order; if the counts disagree the pairing is unsafe.
            if (items.size() != model.getObjectsCount()) {
                EngineLog.write(context, "bake skipped: " + items.size() + " items for "
                        + model.getObjectsCount() + " objects");
                return null;
            }
            long stamp = System.currentTimeMillis();
            Vec3d min = new Vec3d(), max = new Vec3d();
            for (int k = 0; k < count; k++) {
                ThreeMfReader.Item item = items.get(first + k);
                if (item.triangleCount() == 0) return null;
                File stl = new File(bakedDir(), "part-" + stamp + "-" + k + ".stl");
                ThreeMfReader.writeBinaryStl(item.triangles, stl);
                files.add(stl);
                Model fresh = new Model(stl, 1);
                if (fresh.getObjectsCount() <= 0) {
                    fresh.release();
                    return null;
                }
                double[] wanted = item.bounds();
                fresh.getBoundingBoxExact(0, min, max);
                // Same place the object had on the plate.
                fresh.translate(0, wanted[0] - min.x, wanted[1] - min.y, wanted[2] - min.z);
                loaded.add(fresh);
            }
            // Nothing can fail from here on: swap the originals for the baked copies.
            for (int i = first + count - 1; i >= first; i--) model.deleteObject(i);
            List<Part> created = new ArrayList<>();
            for (int k = 0; k < loaded.size(); k++) {
                model.addObject(loaded.get(k), 0);
                loaded.get(k).release();
                Part part = new Part();
                part.id = nextId();
                String itemName = names != null && k < names.size() ? names.get(k) : "";
                part.name = !itemName.isEmpty() ? itemName
                        : (count > 1 ? stripExtension(baseName) + " " + (k + 1) : baseName);
                part.ext = "stl";
                part.source = files.get(k);
                part.first = first + k;
                part.count = 1;
                parts.add(part);
                created.add(part);
            }
            loaded.clear();
            model.resetBoundingBox();
            return created;
        } catch (Throwable t) {
            EngineLog.write(context, "could not bake the geometry, the part will show as a box: " + t);
            for (Model leftover : loaded) {
                try {
                    leftover.release();
                } catch (Throwable ignored) {
                }
            }
            for (File file : files) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
            return null;
        }
    }

    private static String stripExtension(String name) {
        int dot = name == null ? -1 : name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : (name == null ? "" : name);
    }

    /**
     * Puts the new objects [first, first + count) on the plate without touching the others: where they
     * already are if that is inside the bed and free, otherwise the free spot nearest to the bed centre.
     */
    private void placeNew(int first, int count) {
        if (count <= 0) return;
        try {
            ensureBed();
            double bedMinX = 0, bedMinY = 0, bedMaxX = 250, bedMaxY = 210;
            if (bed != null && bed.isValid()) {
                Vec3d lo = bed.getVolumeMin(), hi = bed.getVolumeMax();
                if (hi.x - lo.x > 10 && hi.y - lo.y > 10) {
                    bedMinX = lo.x;
                    bedMinY = lo.y;
                    bedMaxX = hi.x;
                    bedMaxY = hi.y;
                }
            }
            Vec3d min = new Vec3d(), max = new Vec3d();
            double gMinX = Double.MAX_VALUE, gMinY = Double.MAX_VALUE, gMaxX = -Double.MAX_VALUE, gMaxY = -Double.MAX_VALUE;
            for (int i = first; i < first + count && i < model.getObjectsCount(); i++) {
                model.getBoundingBoxExact(i, min, max);
                gMinX = Math.min(gMinX, min.x);
                gMinY = Math.min(gMinY, min.y);
                gMaxX = Math.max(gMaxX, max.x);
                gMaxY = Math.max(gMaxY, max.y);
            }
            double width = gMaxX - gMinX, depth = gMaxY - gMinY;
            final double gap = 5;

            List<double[]> others = new ArrayList<>();
            for (int i = 0; i < first && i < model.getObjectsCount(); i++) {
                model.getBoundingBoxExact(i, min, max);
                others.add(new double[]{min.x, min.y, max.x, max.y});
            }

            double dx = 0, dy = 0;
            boolean inside = gMinX >= bedMinX && gMaxX <= bedMaxX && gMinY >= bedMinY && gMaxY <= bedMaxY;
            if (!(inside && isFree(gMinX, gMinY, gMaxX, gMaxY, others, gap))) {
                double centerX = (bedMinX + bedMaxX) / 2, centerY = (bedMinY + bedMaxY) / 2;
                double bestX = centerX, bestY = centerY, bestDistance = Double.MAX_VALUE;
                boolean found = false;
                final double step = 5;
                for (double cx = bedMinX + width / 2; cx <= bedMaxX - width / 2 + 1e-6; cx += step) {
                    for (double cy = bedMinY + depth / 2; cy <= bedMaxY - depth / 2 + 1e-6; cy += step) {
                        double distance = (cx - centerX) * (cx - centerX) + (cy - centerY) * (cy - centerY);
                        if (distance >= bestDistance) continue;
                        if (!isFree(cx - width / 2, cy - depth / 2, cx + width / 2, cy + depth / 2, others, gap)) continue;
                        bestDistance = distance;
                        bestX = cx;
                        bestY = cy;
                        found = true;
                    }
                }
                // No room: centre it and let the user move things; never push the others around.
                dx = (found ? bestX : centerX) - (gMinX + gMaxX) / 2;
                dy = (found ? bestY : centerY) - (gMinY + gMaxY) / 2;
            }
            for (int i = first; i < first + count && i < model.getObjectsCount(); i++) {
                if (dx != 0 || dy != 0) model.translate(i, dx, dy, 0);
                model.ensureOnBed(i);
            }
            model.resetBoundingBox();
        } catch (Throwable t) {
            EngineLog.write(context, "could not place the new part: " + t);
        }
    }

    private static boolean isFree(double minX, double minY, double maxX, double maxY, List<double[]> others, double gap) {
        for (double[] box : others) {
            boolean apart = maxX + gap <= box[0] || minX - gap >= box[2] || maxY + gap <= box[1] || minY - gap >= box[3];
            if (!apart) return false;
        }
        return true;
    }

    private int nextId() {
        int max = 0;
        for (Part part : parts) max = Math.max(max, part.id);
        return max + 1;
    }

    @Override
    public void removePart(int id) throws Exception {
        Part part = part(id);
        // Highest index first: deleting shifts every object above it.
        for (int i = part.first + part.count - 1; i >= part.first; i--) {
            if (i < model.getObjectsCount()) model.deleteObject(i);
        }
        parts.remove(part);
        recomputeFirsts();
        model.resetBoundingBox();
        ensureOnBedQuietly();
        persistWeb();
        pruneBaked();
    }

    private Part part(int id) {
        for (Part part : parts) {
            if (part.id == id) return part;
        }
        throw new IllegalArgumentException("no_such_part");
    }

    private void recomputeFirsts() {
        int cursor = 0;
        for (Part part : parts) {
            part.first = cursor;
            cursor += part.count;
        }
    }

    @Override
    public void arrange() throws Exception {
        arrangeQuietly();
        persistWeb();
    }

    private void arrangeQuietly() {
        if (parts.isEmpty()) return;
        try {
            ensureBed();
            if (bed != null && bed.isValid()) {
                bed.arrange(model);
                for (int i = 0; i < model.getObjectsCount(); i++) model.ensureOnBed(i);
            } else {
                fallbackArrange();
            }
        } catch (Throwable t) {
            EngineLog.write(context, "arrange failed, using the grid fallback: " + t);
            try {
                fallbackArrange();
            } catch (Throwable ignored) {
            }
        }
        model.resetBoundingBox();
    }

    /**
     * Bed3D needs no GL context to arrange, but if it turns out not to work in this process (that is
     * what the F0 check was for) this lays the parts out in rows without the native helper.
     */
    private void fallbackArrange() {
        double bedX = 250, bedY = 210;
        try {
            if (bed != null && bed.isValid()) {
                Vec3d min = bed.getVolumeMin(), max = bed.getVolumeMax();
                if (max.x - min.x > 10 && max.y - min.y > 10) {
                    bedX = max.x - min.x;
                    bedY = max.y - min.y;
                }
            }
        } catch (Throwable ignored) {
        }
        double gap = 4;
        double cursorX = gap, cursorY = gap, rowHeight = 0;
        Vec3d min = new Vec3d(), max = new Vec3d(), translation = new Vec3d();
        for (Part part : parts) {
            double width = 0, depth = 0, height = 0;
            for (int i = part.first; i < part.first + part.count && i < model.getObjectsCount(); i++) {
                model.getBoundingBoxExact(i, min, max);
                width = Math.max(width, max.x - min.x);
                depth = Math.max(depth, max.y - min.y);
                height = Math.max(height, max.z - min.z);
            }
            if (cursorX + width > bedX - gap && cursorX > gap) {
                cursorX = gap;
                cursorY += rowHeight + gap;
                rowHeight = 0;
            }
            int index = part.first;
            if (index < model.getObjectsCount()) {
                model.getTranslation(index, translation);
                model.getBoundingBoxExact(index, min, max);
                model.translate(index, cursorX - min.x, cursorY - min.y, -min.z);
                model.ensureOnBed(index);
            }
            cursorX += width + gap;
            rowHeight = Math.max(rowHeight, depth);
        }
    }

    private void ensureOnBedQuietly() {
        try {
            for (int i = 0; i < model.getObjectsCount(); i++) model.ensureOnBed(i);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void transform(int id, double[] translate, double[] rotate, double[] scale) throws Exception {
        Part part = part(id);
        Vec3d current = new Vec3d();
        for (int i = part.first; i < part.first + part.count && i < model.getObjectsCount(); i++) {
            if (translate != null) {
                model.getTranslation(i, current);
                model.translate(i, translate[0] - current.x, translate[1] - current.y,
                        translate[2] - current.z);
            }
            if (rotate != null) {
                model.getRotation(i, current);
                model.rotate(i, Math.toRadians(rotate[0]) - current.x,
                        Math.toRadians(rotate[1]) - current.y,
                        Math.toRadians(rotate[2]) - current.z);
            }
            if (scale != null) {
                model.getScale(i, current);
                double sx = current.x == 0 ? 1 : scale[0] / current.x;
                double sy = current.y == 0 ? 1 : scale[1] / current.y;
                double sz = current.z == 0 ? 1 : scale[2] / current.z;
                if (sx > 0 && sy > 0 && sz > 0) model.scale(i, sx, sy, sz);
            }
        }
        model.resetBoundingBox();
        persistWeb();
    }

    @Override
    public void tool(int id, String tool, Map<String, Object> args) throws Exception {
        Part part = part(id);
        int index = part.first;
        if (index >= model.getObjectsCount()) throw new IllegalArgumentException("no_such_part");
        String name = tool == null ? "" : tool.toLowerCase(Locale.ROOT);
        switch (name) {
            case "orient":
                model.autoOrient(index);
                model.ensureOnBed(index);
                break;
            case "center": {
                Vec3d min = new Vec3d(), max = new Vec3d(), translation = new Vec3d();
                model.getBoundingBoxExact(index, min, max);
                model.getTranslation(index, translation);
                double cx = 125, cy = 105;
                try {
                    if (bed != null && bed.isValid()) {
                        Vec3d center = bed.getVolumeMin().center(bed.getVolumeMax());
                        cx = center.x;
                        cy = center.y;
                    }
                } catch (Throwable ignored) {
                }
                model.translate(index, cx - (min.x + max.x) / 2, cy - (min.y + max.y) / 2, 0);
                model.ensureOnBed(index);
                break;
            }
            case "split": {
                int created = model.split(index);
                if (created > 1) part.count += created - 1;
                model.ensureOnBed(index);
                break;
            }
            case "cut": {
                double z = Json.number(args, "z", 0);
                boolean keepUpper = Json.number(args, "keepUpper", 1) != 0;
                boolean keepLower = Json.number(args, "keepLower", 1) != 0;
                double rotX = Json.number(args, "rotX", 0);
                double rotY = Json.number(args, "rotY", 0);
                boolean ok = model.cut(index, z, Math.toRadians(rotX), Math.toRadians(rotY), keepUpper, keepLower);
                if (!ok) throw new IllegalStateException("cut_failed");
                model.ensureOnBed(index);
                break;
            }
            case "extruder": {
                int extruder = (int) Json.number(args, "extruder", 1);
                model.setExtruder(index, Math.max(1, extruder));
                break;
            }
            default:
                throw new IllegalArgumentException("unknown_tool:" + tool);
        }
        recomputeFirsts();
        model.resetBoundingBox();
        persistWeb();
    }

    @Override
    public File sourceOf(int id) {
        Part part = part(id);
        return part.source;
    }

    // ------------------------------------------------------------------ profiles and options

    /** Reloads slic3r.ini when the phone changed it, so presets picked on the phone show up here. */
    private void ensureProfiles() {
        File ini = SliceBeam.getConfigFile();
        long stamp = ini.lastModified();
        if (SliceBeam.CONFIG == null || stamp != iniStamp) {
            try {
                if (ini.exists()) {
                    SliceBeam.CONFIG = new Slic3rConfigWrapper(ini);
                    iniStamp = stamp;
                }
            } catch (Throwable t) {
                EngineLog.write(context, "could not read slic3r.ini: " + t);
            }
            applySavedSelection();
            configVersion++;
        }
        if (SliceBeam.CONFIG == null) {
            throw new IllegalStateException("no_profiles");
        }
        applySavedSelection();
    }

    private void applySavedSelection() {
        if (SliceBeam.CONFIG == null || SliceBeam.CONFIG.presets == null) return;
        for (Map.Entry<String, String> entry : selection.entrySet()) {
            SliceBeam.CONFIG.presets.put(entry.getKey(), entry.getValue());
        }
    }

    private ConfigObject presetFor(String list) {
        if (SliceBeam.CONFIG == null) return null;
        String title = SliceBeam.CONFIG.presets == null ? null : SliceBeam.CONFIG.presets.get(list);
        switch (list) {
            case LIST_PRINT: return SliceBeam.CONFIG.findPrint(title);
            case LIST_FILAMENT: return SliceBeam.CONFIG.findFilament(title);
            case LIST_PRINTER: return SliceBeam.CONFIG.findPrinter(title);
            default: return null;
        }
    }

    private static List<ConfigObject> configsFor(String list) {
        if (SliceBeam.CONFIG == null) return new ArrayList<>();
        switch (list) {
            case LIST_PRINT: return SliceBeam.CONFIG.printConfigs;
            case LIST_FILAMENT: return SliceBeam.CONFIG.filamentConfigs;
            case LIST_PRINTER: return SliceBeam.CONFIG.printerConfigs;
            default: return new ArrayList<>();
        }
    }

    @Override
    public String schemaJson(String list, String language) throws Exception {
        checkList(list);
        PrintConfigDef def = PrintConfigDef.getInstance();
        Map<String, List<StringBuilder>> categories = new LinkedHashMap<>();
        for (Map.Entry<String, ConfigOptionDef> entry : def.options.entrySet()) {
            ConfigOptionDef option = entry.getValue();
            // One tab per profile kind: each shows only the options libslic3r keeps in that kind of preset.
            if (!ConfigLists.contains(list, entry.getKey())) continue;
            // The web shows the same wording as the app: the engine defs are English and the app
            // translates them through its .po files, so the schema does the same here.
            String categoryKey = option.category == null || option.category.isEmpty()
                    ? "Other" : option.category;
            String category = localize(categoryKey, language);
            List<StringBuilder> options = categories.get(category);
            if (options == null) {
                options = new ArrayList<>();
                categories.put(category, options);
            }
            StringBuilder sb = new StringBuilder("{");
            sb.append("\"key\":").append(Json.str(entry.getKey()));
            sb.append(",\"label\":").append(Json.str(localize(
                    option.label == null ? entry.getKey() : option.label, language)));
            sb.append(",\"fullLabel\":").append(Json.str(localize(option.getFullLabel(), language)));
            sb.append(",\"tooltip\":").append(Json.str(localize(
                    option.tooltip == null ? "" : option.tooltip, language)));
            sb.append(",\"type\":").append(Json.str(option.type.name()));
            sb.append(",\"gui\":").append(Json.str(option.guiType.name()));
            sb.append(",\"mode\":").append(Json.str(option.mode.name()));
            sb.append(",\"sidetext\":").append(Json.str(option.sidetext == null ? "" : option.sidetext));
            sb.append(",\"default\":").append(Json.str(option.defaultValue));
            sb.append(",\"min\":").append(Json.num(option.min));
            sb.append(",\"max\":").append(Json.num(option.max));
            if (option.enumValues != null) {
                List<String> values = new ArrayList<>();
                for (String value : option.enumValues) values.add(value);
                sb.append(",\"enumValues\":").append(Json.arr(values));
            } else {
                sb.append(",\"enumValues\":[]");
            }
            if (option.enumLabels != null) {
                List<String> labels = new ArrayList<>();
                for (String value : option.enumLabels) labels.add(localize(value, language));
                sb.append(",\"enumLabels\":").append(Json.arr(labels));
            } else {
                sb.append(",\"enumLabels\":[]");
            }
            sb.append('}');
            options.add(sb);
        }

        StringBuilder out = new StringBuilder("{");
        out.append("\"list\":").append(Json.str(list));
        out.append(",\"categories\":[");
        boolean firstCategory = true;
        for (Map.Entry<String, List<StringBuilder>> entry : categories.entrySet()) {
            if (!firstCategory) out.append(',');
            firstCategory = false;
            out.append("{\"name\":").append(Json.str(entry.getKey()));
            out.append(",\"options\":[");
            for (int i = 0; i < entry.getValue().size(); i++) {
                if (i > 0) out.append(',');
                out.append(entry.getValue().get(i));
            }
            out.append("]}");
        }
        out.append("]}");
        return out.toString();
    }

    @Override
    public String configJson(String list) throws Exception {
        checkList(list);
        PrintConfigDef def = PrintConfigDef.getInstance();
        Map<String, String> values = new LinkedHashMap<>();
        for (Map.Entry<String, ConfigOptionDef> entry : def.options.entrySet()) {
            if (entry.getValue().defaultValue != null) {
                values.put(entry.getKey(), entry.getValue().defaultValue);
            }
        }
        try {
            ensureProfiles();
            ConfigObject preset = presetFor(list);
            if (preset != null) values.putAll(preset.values);
        } catch (Throwable t) {
            lastError = String.valueOf(t.getMessage());
        }
        values.putAll(overrides.get(list));

        StringBuilder sb = new StringBuilder("{");
        sb.append("\"list\":").append(Json.str(list));
        sb.append(",\"values\":{");
        boolean first = true;
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append(Json.str(entry.getKey())).append(':').append(Json.str(entry.getValue()));
        }
        sb.append("}}");
        return sb.toString();
    }

    @Override
    public void setConfig(String list, Map<String, String> values) throws Exception {
        checkList(list);
        overrides.get(list).putAll(values);
        configVersion++;
        saveOverrides();
    }

    @Override
    public void resetConfig(String list) throws Exception {
        checkList(list);
        overrides.get(list).clear();
        configVersion++;
        saveOverrides();
    }

    @Override
    public void selectPreset(String list, String title) throws Exception {
        checkList(list);
        ensureProfiles();
        boolean found = false;
        for (ConfigObject object : configsFor(list)) {
            if (title != null && title.equals(object.getTitle())) {
                found = true;
                break;
            }
        }
        if (!found) throw new IllegalArgumentException("no_such_preset");
        selection.put(list, title);
        if (SliceBeam.CONFIG.presets != null) SliceBeam.CONFIG.presets.put(list, title);
        // A preset brings its own values: the web edits of the previous one do not apply to it.
        overrides.get(list).clear();
        configVersion++;
        saveOverrides();
    }

    /**
     * Same translation layer the app uses for the engine's own English labels, in the language the page
     * asks for (the browser and the phone can be set to different ones).
     */
    private static String localize(String text, String language) {
        if (text == null || text.isEmpty()) return text == null ? "" : text;
        try {
            ru.ytkab0bp.slicebeam.slic3r.Slic3rLocalization localization =
                    ru.ytkab0bp.slicebeam.slic3r.Slic3rLocalization.getInstance(
                            language == null || language.isEmpty() ? "en" : language);
            return localization == null ? text : localization.get(text);
        } catch (Throwable t) {
            return text;
        }
    }

    private static void checkList(String list) {
        if (!LIST_PRINT.equals(list) && !LIST_FILAMENT.equals(list) && !LIST_PRINTER.equals(list)) {
            throw new IllegalArgumentException("bad_list");
        }
    }

    // ------------------------------------------------------------------ overrides file

    private void loadOverrides() {
        try {
            if (!overrideFile.isFile()) return;
            Map<String, Object> root = Json.parseObject(readText(overrideFile, 4 * 1024 * 1024));
            Object presets = root.get("presets");
            if (presets instanceof Map) {
                for (Map.Entry<String, Object> entry : ((Map<String, Object>) presets).entrySet()) {
                    if (entry.getValue() != null) selection.put(entry.getKey(), String.valueOf(entry.getValue()));
                }
            }
            for (String list : LISTS) {
                Object block = root.get(list);
                if (block instanceof Map) overrides.get(list).putAll(Json.flatten((Map<String, Object>) block));
            }
        } catch (Throwable t) {
            EngineLog.write(context, "could not read engine_overrides.json: " + t);
        }
    }

    private void saveOverrides() {
        StringBuilder sb = new StringBuilder("{\"presets\":{");
        boolean first = true;
        for (Map.Entry<String, String> entry : selection.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append(Json.str(entry.getKey())).append(':').append(Json.str(entry.getValue()));
        }
        sb.append('}');
        for (String list : LISTS) {
            sb.append(',').append(Json.str(list)).append(":{");
            boolean firstValue = true;
            for (Map.Entry<String, String> entry : overrides.get(list).entrySet()) {
                if (!firstValue) sb.append(',');
                firstValue = false;
                sb.append(Json.str(entry.getKey())).append(':').append(Json.str(entry.getValue()));
            }
            sb.append('}');
        }
        sb.append('}');
        try {
            FileOutputStream out = new FileOutputStream(overrideFile, false);
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            out.close();
        } catch (Throwable t) {
            EngineLog.write(context, "could not save engine_overrides.json: " + t);
        }
    }

    // ------------------------------------------------------------------ config file

    private void ensureBed() throws Exception {
        File config = writeConfig();
        if (bed == null) bed = new Bed3D();
        if (bedConfigVersion != configVersion) {
            bed.configure(config);
            bedConfigVersion = configVersion;
        }
    }

    /** Writes the effective configuration to workDir/engine.ini and returns it. */
    private File writeConfig() throws IOException {
        if (SliceBeam.CONFIG == null) throw new IllegalStateException("no_profiles");
        ConfigObject single = SliceBeam.buildCurrentConfigObject();
        single.values.putAll(overrides.get(LIST_PRINTER));
        single.values.putAll(overrides.get(LIST_PRINT));
        single.values.putAll(overrides.get(LIST_FILAMENT));

        // Bed3D does not understand 'auto_brim' and crashes on it (same workaround as SliceBeam),
        // so it is written as outer_only and Model.slice() restores the real value at slice time.
        boolean autoBrim = "auto_brim".equals(single.get("brim_type"));
        SliceBeam.AUTO_BRIM_SELECTED = autoBrim;
        if (autoBrim) single.put("brim_type", "outer_only");

        File target = new File(workDir, "engine.ini");
        FileOutputStream out = new FileOutputStream(target, false);
        out.write(single.serialize().getBytes(StandardCharsets.UTF_8));
        out.close();
        return target;
    }

    // ------------------------------------------------------------------ slice

    @Override
    public SliceResult slice(Progress progress) throws Exception {
        ensureProfiles();
        if (parts.isEmpty()) throw new IllegalStateException("empty_plate");

        File config = writeConfig();
        // The engine rewrites the config file it is given (the auto-brim swap), so it gets a copy:
        // engine.ini has to stay valid for Bed3D.
        File sliceConfig = new File(workDir, "engine_slice.ini");
        copy(config, sliceConfig);

        File gcode = new File(workDir, "slice.gcode");
        long started = System.currentTimeMillis();
        GCodeProcessorResult result = model.slice(sliceConfig.getAbsolutePath(),
                gcode.getAbsolutePath(), progress::onProgress);
        lastResult = result;

        SliceResult stats = new SliceResult();
        stats.gcode = gcode;
        stats.startedAt = started;
        stats.finishedAt = System.currentTimeMillis();
        stats.bytes = gcode.length();
        stats.sha256 = sha256(gcode);
        try {
            stats.recommendedName = result == null ? "print" : result.getRecommendedName();
        } catch (Throwable ignored) {
        }
        readComments(gcode, stats);
        try {
            GCodeStats measured = GCodeStats.analyze(gcode);
            stats.layers = measured.layers;
            stats.averageSpeed = measured.speed.hasData() ? measured.speed.avg : 0;
            stats.layerHeightAverage = measured.height.hasData() ? measured.height.avg : 0;
        } catch (Throwable t) {
            EngineLog.write(context, "GCodeStats failed: " + t);
        }
        lastGcode = gcode;
        lastSlice = stats;
        // The phone shows the same slice: the app reads this pointer and loads the G-code.
        PlateSync.publishSlice(context, gcode, stats.toJson());
        return stats;
    }

    private void readComments(File gcode, SliceResult stats) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(gcode), StandardCharsets.ISO_8859_1), 1 << 16)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith(";")) continue;
                Matcher time = TIME.matcher(line);
                if (time.matches() && stats.seconds == 0) stats.seconds = parseDuration(time.group(1));
                Matcher weight = WEIGHT.matcher(line);
                if (weight.matches() && stats.grams == 0) {
                    try {
                        stats.grams = Double.parseDouble(weight.group(1).trim().replace("\"", ""));
                    } catch (NumberFormatException ignored) {
                    }
                }
                if (stats.seconds > 0 && stats.grams > 0) break;
            }
        } catch (Throwable ignored) {
        }
    }

    private static int parseDuration(String text) {
        if (text == null) return 0;
        Matcher matcher = DURATION.matcher(text);
        int total = 0;
        while (matcher.find()) {
            double value = Double.parseDouble(matcher.group(1));
            switch (matcher.group(2).toLowerCase(Locale.ROOT)) {
                case "d": total += value * 86400; break;
                case "h": total += value * 3600; break;
                case "m": total += value * 60; break;
                default: total += value; break;
            }
        }
        return total;
    }

    private static String sha256(File file) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (FileInputStream in = new FileInputStream(file)) {
                byte[] buffer = new byte[1 << 16];
                int read;
                while ((read = in.read(buffer)) > 0) digest.update(buffer, 0, read);
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    @Override
    public File gcodeFile() {
        return lastGcode != null && lastGcode.isFile() ? lastGcode : null;
    }

    @Override
    public File packageFile() throws Exception {
        File gcode = gcodeFile();
        if (gcode == null) throw new IllegalStateException("no_slice");
        ConfigObject printer = SliceBeam.CONFIG == null ? null
                : SliceBeam.CONFIG.findPrinter(SliceBeam.CONFIG.presets.get(LIST_PRINTER));
        File target = new File(workDir, "orcam_package.gcode.3mf");
        try {
            ru.ytkab0bp.slicebeam.utils.GCode3mfPackager.create(gcode, target, printer, lastResult);
        } catch (Throwable t) {
            throw new IllegalStateException("package_failed: " + t.getMessage());
        }
        return target;
    }

    @Override
    public String send(boolean print, boolean use3mf) throws Exception {
        final File gcode = gcodeFile();
        if (gcode == null) throw new IllegalStateException("no_slice");
        final String[] message = {""};
        final boolean[] ok = {false};
        HostTransfer.sendFile(gcode, lastResult, print, use3mf, (success, text) -> {
            ok[0] = success;
            message[0] = text;
        });
        if (!ok[0]) throw new IllegalStateException(message[0] == null ? "send_failed" : message[0]);
        return message[0] == null ? "ok" : message[0];
    }

    @Override
    public byte[] previewPng(int maxWidth) throws Exception {
        File gcode = gcodeFile();
        if (gcode != null) {
            byte[] png = GCodeThumbnail.render(gcode, maxWidth);
            if (png != null) return png;
        }
        return PlateImage.render(partsOf(), bedVolume(), maxWidth);
    }

    // ------------------------------------------------------------------ status

    @Override
    public String statusJson() {
        String reason = notReadyReason();
        StringBuilder sb = new StringBuilder("{");
        sb.append("\"ready\":").append(reason.isEmpty());
        sb.append(",\"reason\":").append(Json.str(reason));
        sb.append(",\"pid\":").append(Process.myPid());
        sb.append(",\"uptimeMs\":").append(System.currentTimeMillis() - startTime);
        sb.append(",\"lastError\":").append(Json.str(lastError));
        sb.append(",\"incoming\":").append(incomingJson());

        sb.append(",\"parts\":[");
        Vec3d min = new Vec3d(), max = new Vec3d(), translation = new Vec3d(),
                rotation = new Vec3d(), scale = new Vec3d();
        for (int p = 0; p < parts.size(); p++) {
            Part part = parts.get(p);
            if (p > 0) sb.append(',');
            sb.append("{\"id\":").append(part.id);
            sb.append(",\"name\":").append(Json.str(part.name));
            sb.append(",\"ext\":").append(Json.str(part.ext));
            sb.append(",\"objects\":").append(part.count);
            sb.append(",\"bytes\":").append(part.source == null ? 0 : part.source.length());
            int index = part.first;
            if (index < model.getObjectsCount()) {
                try {
                    model.getTranslation(index, translation);
                    model.getRotation(index, rotation);
                    model.getScale(index, scale);
                    model.getBoundingBoxExact(index, min, max);
                    sb.append(",\"translate\":").append(Json.arr(new double[]{translation.x, translation.y, translation.z}));
                    sb.append(",\"rotate\":").append(Json.arr(new double[]{
                            Math.toDegrees(rotation.x), Math.toDegrees(rotation.y), Math.toDegrees(rotation.z)}));
                    sb.append(",\"scale\":").append(Json.arr(new double[]{scale.x, scale.y, scale.z}));
                    sb.append(",\"bbox\":{\"min\":").append(Json.arr(new double[]{min.x, min.y, min.z}));
                    sb.append(",\"max\":").append(Json.arr(new double[]{max.x, max.y, max.z})).append('}');
                } catch (Throwable ignored) {
                }
            }
            sb.append('}');
        }
        sb.append(']');

        sb.append(",\"presets\":{\"printers\":");
        sb.append(titles(configsFor(LIST_PRINTER)));
        sb.append(",\"prints\":").append(titles(configsFor(LIST_PRINT)));
        sb.append(",\"filaments\":").append(titles(configsFor(LIST_FILAMENT)));
        sb.append(",\"selected\":{");
        sb.append("\"printer\":").append(Json.str(presetTitle(LIST_PRINTER)));
        sb.append(",\"print\":").append(Json.str(presetTitle(LIST_PRINT)));
        sb.append(",\"filament\":").append(Json.str(presetTitle(LIST_FILAMENT)));
        sb.append("}}");

        sb.append(",\"bed\":").append(Json.arr(bedVolume()));
        sb.append(",\"language\":").append(Json.str(
                java.util.Locale.getDefault().getLanguage()));
        sb.append(",\"job\":").append(job.toJson());
        return sb.append('}').toString();
    }

    private String presetTitle(String list) {
        try {
            ConfigObject preset = presetFor(list);
            String title = preset == null ? null : preset.getTitle();
            return title == null ? "" : title;
        } catch (Throwable t) {
            return "";
        }
    }

    private static String titles(List<ConfigObject> configs) {
        List<String> values = new ArrayList<>();
        for (ConfigObject object : configs) {
            String title = object.getTitle();
            if (title != null) values.add(title);
        }
        return Json.arr(values);
    }

    private String notReadyReason() {
        if (parts.isEmpty()) return "no_model";
        if (SliceBeam.CONFIG == null) return "no_profiles";
        return "";
    }

    private double[] bedVolume() {
        // The printer profile is the truth: Bed3D only gets configured when something is arranged, and
        // until then the page would draw a made-up 250x210 bed.
        try {
            ConfigObject printer = SliceBeam.CONFIG == null ? null
                    : SliceBeam.CONFIG.findPrinter(SliceBeam.CONFIG.presets.get(LIST_PRINTER));
            if (printer != null) {
                String area = printer.get("printable_area");
                if (area != null && !area.isEmpty()) {
                    double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE;
                    double maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
                    for (String pair : area.split(",")) {
                        String[] parts = pair.trim().split("x");
                        if (parts.length != 2) continue;
                        double x = Double.parseDouble(parts[0].trim());
                        double y = Double.parseDouble(parts[1].trim());
                        minX = Math.min(minX, x);
                        minY = Math.min(minY, y);
                        maxX = Math.max(maxX, x);
                        maxY = Math.max(maxY, y);
                    }
                    double height = 250;
                    String printableHeight = printer.get("printable_height");
                    if (printableHeight != null) {
                        try {
                            height = Double.parseDouble(printableHeight.trim());
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    if (maxX > minX && maxY > minY) {
                        return new double[]{maxX - minX, maxY - minY, height};
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            if (bed != null && bed.isValid()) {
                Vec3d min = bed.getVolumeMin(), max = bed.getVolumeMax();
                return new double[]{max.x - min.x, max.y - min.y, max.z - min.z};
            }
        } catch (Throwable ignored) {
        }
        return new double[]{250, 210, 250};
    }

    /** Snapshot for the PNG fallback: id, name and bounds, without touching the native model. */
    private List<PlateImage.Part> partsOf() {
        List<PlateImage.Part> out = new ArrayList<>();
        Vec3d min = new Vec3d(), max = new Vec3d();
        for (Part part : parts) {
            PlateImage.Part item = new PlateImage.Part();
            item.name = part.name;
            int index = part.first;
            try {
                if (index < model.getObjectsCount()) {
                    model.getBoundingBoxExact(index, min, max);
                    item.min = new double[]{min.x, min.y};
                    item.max = new double[]{max.x, max.y};
                }
            } catch (Throwable ignored) {
            }
            out.add(item);
        }
        return out;
    }

    private static final long startTime = System.currentTimeMillis();

    @Override
    public String logJson() {
        StringBuilder sb = new StringBuilder("{");
        sb.append("\"panic\":").append(Json.str(EngineLog.takePanic(context)));
        sb.append(",\"lastExit\":").append(Json.str(EngineLog.lastExitReason(context)));
        sb.append(",\"log\":").append(Json.str(readText(EngineLog.file(context), 128 * 1024)));
        return sb.append('}').toString();
    }

    @Override
    public void reboot(String reason) {
        EngineLog.write(context, "reboot requested: " + reason);
        EngineLog.markPanic(context, reason);
        // Give the HTTP answer time to leave before the process dies.
        queue.schedule(400, () -> Process.killProcess(Process.myPid()));
    }

    // ------------------------------------------------------------------ own plate + hand-off

    // This plate belongs to the browser. Nothing here follows the phone and the phone does not follow
    // this: the only traffic between the two is a hand-off somebody asked for with a button.

    private File webPlateFile() {
        return new File(PlateSync.dir(context), "web_plate.3mf");
    }

    private File webMetaFile() {
        return new File(PlateSync.dir(context), "web_plate.json");
    }

    /** Saves this plate to disk so a restart of the engine process does not lose what is on screen. */
    private void persistWeb() {
        try {
            if (parts.isEmpty()) {
                //noinspection ResultOfMethodCallIgnored
                webPlateFile().delete();
                //noinspection ResultOfMethodCallIgnored
                webMetaFile().delete();
                return;
            }
            PlateSync.exportTo(context, model, webPlateFile());
            StringBuilder sb = new StringBuilder("{\"parts\":[");
            for (int i = 0; i < parts.size(); i++) {
                Part part = parts.get(i);
                if (i > 0) sb.append(',');
                sb.append("{\"id\":").append(part.id);
                sb.append(",\"name\":").append(Json.str(part.name));
                sb.append(",\"ext\":").append(Json.str(part.ext));
                sb.append(",\"count\":").append(part.count);
                sb.append(",\"source\":").append(Json.str(part.source == null ? "" : part.source.getAbsolutePath()));
                sb.append('}');
            }
            sb.append("]}");
            writeText(webMetaFile(), sb.toString());
            pruneBaked();
        } catch (Throwable t) {
            EngineLog.write(context, "could not autosave the web plate: " + t);
        }
    }

    /** Brings back the plate that was on screen before the process restarted. */
    @SuppressWarnings("unchecked")
    private void restoreWeb() {
        try {
            File plate = webPlateFile();
            File meta = webMetaFile();
            if (!plate.isFile() || !meta.isFile() || plate.length() == 0) return;
            Map<String, Object> json = Json.parseObject(readText(meta, 256 * 1024));
            Object list = json.get("parts");
            if (!(list instanceof List)) return;
            Model incoming = new Model(plate, 1);
            int total = incoming.getObjectsCount();
            int cursor = 0;
            for (Object item : (List<Object>) list) {
                if (!(item instanceof Map)) continue;
                Map<String, Object> entry = (Map<String, Object>) item;
                int count = (int) Json.number(entry, "count", 1);
                if (count <= 0 || cursor + count > total) break;
                Part part = new Part();
                part.id = (int) Json.number(entry, "id", nextId());
                part.name = Json.string(entry, "name", "pieza");
                part.ext = Json.string(entry, "ext", "");
                part.count = count;
                String path = Json.string(entry, "source", "");
                part.source = path.isEmpty() ? null : new File(path);
                parts.add(part);
                cursor += count;
            }
            // Keep the layout the plate was saved with: arranging would move everything.
            for (int i = 0; i < cursor; i++) model.addObject(incoming, i);
            incoming.release();
            recomputeFirsts();
            model.resetBoundingBox();
        } catch (Throwable t) {
            EngineLog.write(context, "could not restore the web plate: " + t);
            try {
                while (model.getObjectsCount() > 0) model.deleteObject(0);
            } catch (Throwable ignored) {
            }
            parts.clear();
        }
    }

    /** "Send to phone": publishes this plate and the web settings for the app to take on request. */
    @Override
    public void sendToApp() throws Exception {
        if (parts.isEmpty()) throw new IllegalStateException("no_model");
        if (job.isSlicing()) throw new IllegalStateException("busy");
        saveOverrides();
        PlateSync.Rev rev = PlateSync.publish(context, model, PlateSync.SOURCE_ENGINE);
        lastSyncRev = rev.rev;
    }

    /** What the phone has offered, if anything is waiting for an answer here. */
    private String incomingJson() {
        PlateSync.Rev rev = PlateSync.read(context);
        boolean waiting = rev.rev > lastSyncRev && PlateSync.SOURCE_APP.equals(rev.source)
                && PlateSync.plateFile(context).isFile();
        return "{\"waiting\":" + waiting + ",\"rev\":" + rev.rev + ",\"ts\":" + rev.ts + "}";
    }

    /** "Load what the phone sent": replaces this plate and settings by the phone's. */
    @Override
    public void acceptFromApp() throws Exception {
        if (job.isSlicing()) throw new IllegalStateException("busy");
        PlateSync.Rev rev = PlateSync.read(context);
        if (!PlateSync.SOURCE_APP.equals(rev.source)) throw new IllegalStateException("nothing_to_accept");
        File file = PlateSync.plateFile(context);
        if (!file.isFile() || file.length() == 0) throw new IllegalStateException("nothing_to_accept");
        ensureProfiles();
        importPlate(file);
        importAppConfig();
        lastSyncRev = rev.rev;
        persistWeb();
    }

    @Override
    public void webSeen(boolean open) {
        if (open) PlateSync.touchWebSession(context);
        else PlateSync.endWebSession(context);
    }

    @Override
    public void dismissFromApp() {
        lastSyncRev = PlateSync.read(context).rev;
    }

    /** Takes the phone's unsaved edits and chosen presets as this side's overrides. */
    @SuppressWarnings("unchecked")
    private void importAppConfig() {
        try {
            File file = new File(PlateSync.dir(context), "app_config.json");
            if (!file.isFile()) return;
            Map<String, Object> root = Json.parseObject(readText(file, 512 * 1024));
            for (String list : LISTS) {
                Object block = root.get(list);
                overrides.get(list).clear();
                if (block instanceof Map) overrides.get(list).putAll(Json.flatten((Map<String, Object>) block));
            }
            Object chosen = root.get("selection");
            if (chosen instanceof Map) {
                for (Map.Entry<String, Object> entry : ((Map<String, Object>) chosen).entrySet()) {
                    if (entry.getValue() != null) selection.put(entry.getKey(), String.valueOf(entry.getValue()));
                }
            }
            applySavedSelection();
            saveOverrides();
            configVersion++;
        } catch (Throwable t) {
            EngineLog.write(context, "could not read the phone settings: " + t);
        }
    }

    /** Replaces this plate by the phone's: real geometry per object when it can be read, boxes if not. */
    private void importPlate(File file) throws Exception {
        List<ThreeMfReader.Item> items = null;
        try {
            items = ThreeMfReader.read(file);
        } catch (Throwable t) {
            EngineLog.write(context, "could not read the phone plate geometry: " + t);
        }
        while (model.getObjectsCount() > 0) model.deleteObject(0);
        parts.clear();
        File[] old = bakedDir().listFiles();
        if (old != null) {
            for (File f : old) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }

        Model incoming = new Model(file, 1);
        int count = incoming.getObjectsCount();
        if (count <= 0) {
            incoming.release();
            throw new IllegalStateException("nothing_to_accept");
        }
        // Same X/Y the phone had; the objects were already on its bed.
        for (int i = 0; i < count; i++) model.addObject(incoming, i);
        incoming.release();
        model.resetBoundingBox();

        List<String> names = new ArrayList<>();
        if (items != null) {
            for (ThreeMfReader.Item item : items) names.add(item.name == null ? "" : item.name);
        }
        List<Part> baked = items != null && items.size() == count ? bakeAsStl(0, count, "Móvil", fillNames(names, count)) : null;
        if (baked == null) {
            for (int i = 0; i < count; i++) {
                Part part = new Part();
                part.id = nextId();
                part.name = "Móvil " + (i + 1);
                part.ext = "3mf";
                part.count = 1;
                part.first = i;
                part.source = file;
                parts.add(part);
            }
        }
        recomputeFirsts();
        model.resetBoundingBox();
    }

    /** Names from the 3MF, with "Móvil N" for the objects that have none. */
    private static List<String> fillNames(List<String> names, int count) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String name = i < names.size() ? names.get(i) : "";
            out.add(name == null || name.isEmpty() ? "Móvil " + (i + 1) : name);
        }
        return out;
    }

    private static void writeText(File target, String content) throws IOException {
        File temp = new File(target.getParentFile(), target.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(temp, false)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
        if (target.exists() && !target.delete()) throw new IOException("cannot replace " + target);
        if (!temp.renameTo(target)) throw new IOException("cannot rename " + temp);
    }

    // ------------------------------------------------------------------ helpers

    private static String extensionOf(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static void copy(File from, File to) throws IOException {
        try (FileInputStream in = new FileInputStream(from);
             FileOutputStream out = new FileOutputStream(to, false)) {
            byte[] buffer = new byte[1 << 16];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
        }
    }

    private static String readText(File file, int limit) {
        if (file == null || !file.isFile()) return "";
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[(int) Math.min(limit, Math.max(1, file.length()))];
            int read = in.read(buffer);
            return read <= 0 ? "" : new String(buffer, 0, read, StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        }
    }
}
