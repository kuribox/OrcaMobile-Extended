package ru.ytkab0bp.slicebeam.engine;

import java.io.File;
import java.util.Map;

/**
 * What the HTTP layer needs from the slicer.
 *
 * <p>Every method here is called from the single engine thread and nothing else touches the native
 * model. The interface has no Android types on purpose: {@link HttpApi} compiles and runs on a plain
 * JVM against a fake implementation.
 */
public interface Engine {

    /** JSON for {@code GET /api/status}: parts, presets, job and readiness. */
    String statusJson();

    /** Loads a file into the plate. Returns the stable part id (never an index). */
    int addPart(String name, File source) throws Exception;

    void removePart(int id) throws Exception;

    void arrange() throws Exception;

    /**
     * Absolute transform of one part. Any array may be null (leave that axis alone). Translation is in
     * mm from the bed origin, rotation in degrees, scale as a factor (1 = original).
     */
    void transform(int id, double[] translate, double[] rotate, double[] scale) throws Exception;

    /** One of: orient, center, split, cut, extruder. */
    void tool(int id, String tool, Map<String, Object> args) throws Exception;

    /** The uploaded file of a part, so the browser can draw it. */
    File sourceOf(int id);

    /** JSON with the option definitions of one list: print, filament or printer. */
    String schemaJson(String list, String language) throws Exception;

    /** JSON with the effective values of one list. */
    String configJson(String list) throws Exception;

    /** Overrides values of one list (only takes effect in the server, never rewrites the app profile). */
    void setConfig(String list, Map<String, String> values) throws Exception;

    void resetConfig(String list) throws Exception;

    void selectPreset(String list, String title) throws Exception;

    /** Blocks until the engine finishes. Called on the engine thread, never on the HTTP thread. */
    SliceResult slice(Progress progress) throws Exception;

    File gcodeFile();

    /** Builds the .gcode.3mf on demand. */
    File packageFile() throws Exception;

    /** Uploads the last slice through the same protocol the app uses. */
    String send(boolean print, boolean use3mf) throws Exception;

    /** Publishes this plate and settings for the phone to take when its user agrees. */
    void sendToApp() throws Exception;

    /** Replaces this plate and settings by the ones the phone published. */
    void acceptFromApp() throws Exception;

    /** Forgets the phone's offer without applying it. */
    void dismissFromApp();

    /** A browser tab is (open=true) or is no longer (open=false) looking at this engine. */
    void webSeen(boolean open);

    /** Top view of the plate as PNG; never null: falls back to plain boxes when there is no slice. */
    byte[] previewPng(int maxWidth) throws Exception;

    /** Last native-crash reason and own log tail. */
    String logJson();

    /**
     * Drops and restarts the engine process. The only way out of a wedged native call: it cannot be
     * interrupted, so the process holding it has to die.
     */
    void reboot(String reason);

    interface Progress {
        void onProgress(int percent, String message);
    }
}
