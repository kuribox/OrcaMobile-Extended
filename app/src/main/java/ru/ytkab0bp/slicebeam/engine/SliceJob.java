package ru.ytkab0bp.slicebeam.engine;

/**
 * State of the current (or last) slice, shared between the engine thread and the HTTP threads.
 *
 * <p>Plain Java: the web page polls it and the harness asserts on it.
 */
public final class SliceJob {

    public static final String IDLE = "idle";
    public static final String SLICING = "slicing";
    public static final String DONE = "done";
    public static final String ERROR = "error";
    public static final String TIMEOUT = "timeout";

    private volatile String state = IDLE;
    private volatile int progress;
    private volatile String message = "";
    private volatile String error = "";
    private volatile SliceResult result;
    private volatile long startedAt;

    public synchronized boolean start() {
        if (SLICING.equals(state)) return false;
        state = SLICING;
        progress = 0;
        message = "";
        error = "";
        result = null;
        startedAt = System.currentTimeMillis();
        return true;
    }

    public void onProgress(int percent, String text) {
        // The engine reports -1/0 while it works out the first layer; keep the number monotonic.
        if (percent > progress) progress = Math.min(100, percent);
        if (text != null && !text.isEmpty()) message = text;
    }

    public void done(SliceResult value) {
        result = value;
        progress = 100;
        message = "";
        state = DONE;
    }

    public void fail(String reason) {
        error = reason == null ? "error" : reason;
        state = ERROR;
    }

    public void timeout() {
        error = "slice_timeout";
        state = TIMEOUT;
    }

    public String getState() {
        return state;
    }

    public SliceResult getResult() {
        return result;
    }

    public boolean isDone() {
        return DONE.equals(state);
    }

    public boolean isSlicing() {
        return SLICING.equals(state);
    }

    public String toJson() {
        StringBuilder sb = new StringBuilder("{");
        sb.append("\"state\":").append(Json.str(state));
        sb.append(",\"progress\":").append(progress);
        sb.append(",\"message\":").append(Json.str(message));
        sb.append(",\"error\":").append(Json.str(error));
        sb.append(",\"startedAt\":").append(startedAt);
        SliceResult value = result;
        sb.append(",\"stats\":").append(value == null ? "null" : value.toJson());
        return sb.append('}').toString();
    }
}
