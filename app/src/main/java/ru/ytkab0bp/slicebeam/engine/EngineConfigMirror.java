package ru.ytkab0bp.slicebeam.engine;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import ru.ytkab0bp.slicebeam.SliceBeam;

/**
 * Copies the web's settings into the app when the user accepts a hand-off from the browser.
 *
 * <p>The server keeps its edits in {@code files/engine_overrides.json} and never writes
 * {@code slic3r.ini} (two processes writing the same profile file is how settings get lost). The app
 * applies those values as <em>unsaved</em> edits on top of the active profiles: they show in the
 * settings screens, they are used when slicing from the phone, and saving the profile is still the
 * user's explicit decision.
 */
public final class EngineConfigMirror {

    private EngineConfigMirror() {}

    /**
     * Takes the settings the web had when it sent its plate: chosen presets plus unsaved edits.
     * Runs only when the user accepts a hand-off; nothing polls this file any more.
     */
    public static boolean applyNow(Context context) {
        try {
            File file = new File(context.getFilesDir(), "engine_overrides.json");
            if (!file.isFile()) return false;
            byte[] buffer = new byte[(int) Math.min(file.length(), 512 * 1024)];
            FileInputStream in = new FileInputStream(file);
            int read = in.read(buffer);
            in.close();
            if (read <= 0) return false;
            @SuppressWarnings("unchecked")
            Map<String, Object> root = (Map<String, Object>) Json.parseObject(
                    new String(buffer, 0, read, StandardCharsets.UTF_8));

            Map<String, Object> presets = asMap(root.get("presets"));
            if (presets != null && SliceBeam.CONFIG != null && SliceBeam.CONFIG.presets != null) {
                choose("print", presets.get("print"));
                choose("filament", presets.get("filament"));
                choose("printer", presets.get("printer"));
            }
            SliceBeam.clearLiveDiffs();
            copy(Json.flatten(asMap(root.get("print"))), SliceBeam.LIVE_DIFF_PRINT);
            copy(Json.flatten(asMap(root.get("filament"))), SliceBeam.LIVE_DIFF_FILAMENT);
            copy(Json.flatten(asMap(root.get("printer"))), SliceBeam.LIVE_DIFF_PRINTER);
            SliceBeam.saveConfig();
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void choose(String list, Object title) {
        if (title == null) return;
        String name = String.valueOf(title);
        boolean exists;
        switch (list) {
            case "print": exists = SliceBeam.CONFIG.findPrint(name) != null; break;
            case "filament": exists = SliceBeam.CONFIG.findFilament(name) != null; break;
            default: exists = SliceBeam.CONFIG.findPrinter(name) != null; break;
        }
        // A preset the phone does not have is skipped rather than leaving the app without a selection.
        if (exists) SliceBeam.CONFIG.presets.put(list, name);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return value instanceof Map ? (Map<String, Object>) value : null;
    }

    private static void copy(Map<String, String> from, ru.ytkab0bp.slicebeam.config.ConfigObject target) {
        if (from == null || from.isEmpty()) return;
        for (Map.Entry<String, String> entry : from.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (key == null || value == null) continue;
            if (!value.equals(target.values.get(key))) {
                target.values.put(key, value);
            }
        }
    }
}
