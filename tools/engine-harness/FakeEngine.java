package harness;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import ru.ytkab0bp.slicebeam.engine.Engine;
import ru.ytkab0bp.slicebeam.engine.Json;
import ru.ytkab0bp.slicebeam.engine.SliceResult;

/**
 * Engine double for the harness: same contract, no Android and no libslic3r, so the HTTP layer can be
 * exercised with curl on a desktop JVM.
 */
public class FakeEngine implements Engine {

    public static final class Part {
        int id;
        String name;
        File source;
        double[] translate = {0, 0, 0};
        double[] rotate = {0, 0, 0};
        double[] scale = {1, 1, 1};
    }

    public final List<Part> parts = new ArrayList<>();
    public final Map<String, String> overrides = new LinkedHashMap<>();
    public String selectedPrinter = "";
    public boolean failSlice;
    public int sentToApp;
    public boolean browserOpen;
    public int accepted;
    public long sliceMillis = 300;
    public int sliceCalls;
    private File work;
    private SliceResult last;

    public FakeEngine(File work) {
        this.work = work;
        //noinspection ResultOfMethodCallIgnored
        work.mkdirs();
    }

    @Override
    public String statusJson() {
        StringBuilder sb = new StringBuilder("{\"ready\":").append(!parts.isEmpty());
        sb.append(",\"reason\":").append(Json.str(parts.isEmpty() ? "no_model" : ""));
        sb.append(",\"parts\":[");
        for (int i = 0; i < parts.size(); i++) {
            Part part = parts.get(i);
            if (i > 0) sb.append(',');
            sb.append("{\"id\":").append(part.id);
            sb.append(",\"name\":").append(Json.str(part.name));
            sb.append(",\"ext\":\"stl\"");
            sb.append(",\"bytes\":").append(part.source == null ? 0 : part.source.length());
            sb.append(",\"translate\":").append(Json.arr(part.translate));
            sb.append(",\"rotate\":").append(Json.arr(part.rotate));
            sb.append(",\"scale\":").append(Json.arr(part.scale));
            sb.append(",\"bbox\":{\"min\":[0,0,0],\"max\":[20,20,10]}");
            sb.append('}');
        }
        sb.append("],\"presets\":{\"printers\":[\"AD5X\"],\"prints\":[\"0.20 Standard\"],");
        sb.append("\"filaments\":[\"PLA\"],\"selected\":{\"printer\":").append(Json.str(selectedPrinter));
        sb.append(",\"print\":\"0.20 Standard\",\"filament\":\"PLA\"}}");
        sb.append(",\"incoming\":{\"waiting\":").append(phoneOffers()).append(",\"rev\":1,\"ts\":0}");
        sb.append(",\"bed\":[220,220,250],\"language\":\"es\",\"pid\":").append(ProcessHandle.current().pid());
        sb.append(",\"job\":{\"state\":\"idle\",\"progress\":0,\"message\":\"\",\"error\":\"\",\"stats\":null}}");
        return sb.toString();
    }

    /** The test drops a file here to play "the phone sent its plate". */
    private File offerFile() {
        return new File(work, "phone_offer");
    }

    private boolean phoneOffers() {
        return offerFile().isFile();
    }

    @Override
    public void sendToApp() {
        if (parts.isEmpty()) throw new IllegalStateException("no_model");
        sentToApp++;
    }

    @Override
    public void acceptFromApp() {
        if (!phoneOffers()) throw new IllegalStateException("nothing_to_accept");
        //noinspection ResultOfMethodCallIgnored
        offerFile().delete();
        accepted++;
        parts.clear();
        addPart("Móvil 1", null);
    }

    @Override
    public void dismissFromApp() {
        //noinspection ResultOfMethodCallIgnored
        offerFile().delete();
    }

    @Override
    public void webSeen(boolean open) {
        browserOpen = open;
        try {
            File mark = new File(work, "browser_open");
            if (open) {
                //noinspection ResultOfMethodCallIgnored
                mark.createNewFile();
            } else {
                //noinspection ResultOfMethodCallIgnored
                mark.delete();
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public int addPart(String name, File source) {
        Part part = new Part();
        part.id = parts.size() + 1;
        part.name = name;
        part.source = source;
        parts.add(part);
        return part.id;
    }

    @Override
    public void removePart(int id) {
        parts.removeIf(part -> part.id == id);
    }

    @Override
    public void arrange() {
        for (int i = 0; i < parts.size(); i++) {
            parts.get(i).translate = new double[]{20.0 * (i + 1), 30, 0};
        }
    }

    @Override
    public void transform(int id, double[] translate, double[] rotate, double[] scale) {
        Part part = find(id);
        if (translate != null) part.translate = translate;
        if (rotate != null) part.rotate = rotate;
        if (scale != null) part.scale = scale;
    }

    @Override
    public void tool(int id, String tool, Map<String, Object> args) {
        Part part = find(id);
        if ("orient".equals(tool)) part.rotate = new double[]{0, 0, 0};
        if ("center".equals(tool)) part.translate = new double[]{110, 110, 0};
        if ("split".equals(tool)) {
            Part clone = new Part();
            clone.id = parts.size() + 1;
            clone.name = part.name + " (2)";
            clone.source = part.source;
            parts.add(clone);
        }
        if (!"orient".equals(tool) && !"center".equals(tool) && !"split".equals(tool)
                && !"cut".equals(tool) && !"extruder".equals(tool)) {
            throw new IllegalArgumentException("unknown_tool:" + tool);
        }
    }

    private Part find(int id) {
        for (Part part : parts) {
            if (part.id == id) return part;
        }
        throw new IllegalArgumentException("no_such_part");
    }

    @Override
    public File sourceOf(int id) {
        return find(id).source;
    }

    private static String option(String key, String label, String type, String def, String tooltip) {
        return "{\"key\":" + Json.str(key) + ",\"label\":" + Json.str(label) + ",\"tooltip\":" + Json.str(tooltip)
                + ",\"type\":" + Json.str(type) + ",\"min\":0,\"max\":1000,\"default\":" + Json.str(def)
                + ",\"enumValues\":[],\"enumLabels\":[]}";
    }

    private static String category(String name, String... options) {
        return "{\"name\":" + Json.str(name) + ",\"options\":[" + String.join(",", options) + "]}";
    }

    /** Each list has its own options, like the real engine (print / filament / printer differ). */
    @Override
    public String schemaJson(String list, String language) {
        String body;
        switch (list) {
            case "filament":
                body = category("Temperature",
                        option("nozzle_temperature", "Nozzle temperature", "INT", "210", "Hotend target"),
                        option("hot_plate_temp", "Bed temperature", "INT", "60", "Bed target"));
                break;
            case "printer":
                body = category("General",
                        option("nozzle_diameter", "Nozzle diameter", "FLOAT", "0.4", "Nozzle size"),
                        option("printable_height", "Printable height", "FLOAT", "250", "Max Z"));
                break;
            default:
                body = category("Quality",
                        option("layer_height", "Layer height", "FLOAT", "0.2", "Height of every layer"),
                        option("enable_support", "Supports", "BOOL", "0", "Print supports"))
                        + "," + category("Speed",
                        option("outer_wall_speed", "Outer wall speed", "FLOAT", "60", "Speed of the outer wall"));
                break;
        }
        return "{\"list\":" + Json.str(list) + ",\"categories\":[" + body + "]}";
    }

    @Override
    public String configJson(String list) {
        Map<String, String> defaults = new LinkedHashMap<>();
        switch (list) {
            case "filament":
                defaults.put("nozzle_temperature", "210");
                defaults.put("hot_plate_temp", "60");
                break;
            case "printer":
                defaults.put("nozzle_diameter", "0.4");
                defaults.put("printable_height", "250");
                break;
            default:
                defaults.put("layer_height", "0.2");
                defaults.put("enable_support", "0");
                defaults.put("outer_wall_speed", "60");
                break;
        }
        StringBuilder sb = new StringBuilder("{\"list\":").append(Json.str(list)).append(",\"values\":{");
        boolean first = true;
        for (Map.Entry<String, String> entry : defaults.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append(Json.str(entry.getKey())).append(':')
                    .append(Json.str(overrides.getOrDefault(entry.getKey(), entry.getValue())));
        }
        return sb.append("}}").toString();
    }

    @Override
    public void setConfig(String list, Map<String, String> values) {
        overrides.putAll(values);
    }

    @Override
    public void resetConfig(String list) {
        overrides.clear();
    }

    @Override
    public void selectPreset(String list, String title) {
        if (!"AD5X".equals(title) && !"0.20 Standard".equals(title) && !"PLA".equals(title)) {
            throw new IllegalArgumentException("no_such_preset");
        }
        if ("printer".equals(list)) selectedPrinter = title;
    }

    @Override
    public SliceResult slice(Progress progress) throws Exception {
        sliceCalls++;
        if (parts.isEmpty()) throw new IllegalStateException("empty_plate");
        progress.onProgress(10, "preparando");
        Thread.sleep(sliceMillis);
        if (failSlice) throw new IllegalStateException("engine_failed");
        progress.onProgress(100, "listo");
        File gcode = new File(work, "slice.gcode");
        StringBuilder body = new StringBuilder();
        body.append("; estimated printing time (normal mode) = 3m 21s\n");
        body.append("; total filament weight [g] = 12.34\n");
        body.append("G1 X0 Y0 E0\nG1 X20 Y0 E1\n");
        try (FileOutputStream out = new FileOutputStream(gcode)) {
            out.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
        SliceResult result = new SliceResult();
        result.gcode = gcode;
        result.bytes = gcode.length();
        result.seconds = 201;
        result.grams = 12.34;
        result.layers = 3;
        result.averageSpeed = 45.6;
        result.sha256 = sha256(gcode);
        result.recommendedName = "benchy";
        result.startedAt = System.currentTimeMillis() - 1200;
        result.finishedAt = System.currentTimeMillis();
        last = result;
        return result;
    }

    private static String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] data = java.nio.file.Files.readAllBytes(file.toPath());
        StringBuilder hex = new StringBuilder();
        for (byte b : digest.digest(data)) hex.append(String.format("%02x", b));
        return hex.toString();
    }

    @Override
    public File gcodeFile() {
        return last == null ? null : last.gcode;
    }

    @Override
    public File packageFile() throws Exception {
        if (last == null) throw new IllegalStateException("no_slice");
        File target = new File(work, "package.gcode.3mf");
        try (FileOutputStream out = new FileOutputStream(target)) {
            out.write("fake3mf".getBytes(StandardCharsets.UTF_8));
        }
        return target;
    }

    @Override
    public String send(boolean print, boolean use3mf) {
        if (last == null) throw new IllegalStateException("no_slice");
        if (print) throw new IllegalStateException("No hay impresora configurada.");
        return "Archivo enviado a la impresora.";
    }

    @Override
    public byte[] previewPng(int maxWidth) {
        return new byte[]{(byte) 0x89, 'P', 'N', 'G'};
    }

    @Override
    public String logJson() {
        return "{\"panic\":\"\",\"lastExit\":\"\",\"log\":\"fake log\"}";
    }

    @Override
    public void reboot(String reason) {
    }
}
