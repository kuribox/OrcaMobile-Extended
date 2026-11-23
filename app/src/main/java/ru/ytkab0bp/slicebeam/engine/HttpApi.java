package ru.ytkab0bp.slicebeam.engine;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;

import fi.iki.elonen.NanoHTTPD;
import fi.iki.elonen.NanoHTTPD.Response.Status;

/**
 * HTTP surface of the local server.
 *
 * <p>No Android type is imported here: this class is compiled and exercised on a desktop JVM against a
 * fake {@link Engine} ({@code tools/engine-harness}). Native work never happens on these threads —
 * every call is handed to {@link EngineQueue} and answers {@code 409 busy} when the engine is slicing.
 */
public final class HttpApi extends NanoHTTPD {

    public static final int DEFAULT_PORT = 8080;
    public static final long SLICE_TIMEOUT_MS = 3 * 60 * 1000L;
    private static final long MAX_UPLOAD_BYTES = 500L * 1024 * 1024;
    private static final long SHORT_OP_MS = 30_000L;
    private static final long MODEL_OP_MS = 180_000L;

    private final Engine engine;
    private final EngineQueue queue;
    private final SliceJob job;
    private final File webDir;
    private final File uploadDir;
    private final String token;

    private volatile long lastActivity = System.currentTimeMillis();
    private volatile int authFailures;

    public HttpApi(int port, Engine engine, EngineQueue queue, SliceJob job, File webDir, File uploadDir,
                   String token) throws IOException {
        super(port);
        this.engine = engine;
        this.queue = queue;
        this.job = job;
        this.webDir = webDir;
        this.uploadDir = uploadDir;
        this.token = token;
        //noinspection ResultOfMethodCallIgnored
        uploadDir.mkdirs();
        start(SOCKET_READ_TIMEOUT, true);
    }

    public SliceJob getJob() {
        return job;
    }

    public long getIdleMillis() {
        return System.currentTimeMillis() - lastActivity;
    }

    public int getAuthFailures() {
        return authFailures;
    }

    public void shutdown() {
        try {
            stop();
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ routing

    @Override
    public Response serve(IHTTPSession session) {
        lastActivity = System.currentTimeMillis();
        String uri = session.getUri() == null ? "/" : session.getUri();
        Method method = session.getMethod();
        try {
            if (!uri.startsWith("/api/")) {
                // The page itself carries no secret; it asks for the token and keeps it.
                return asset(uri);
            }
            if (!authorized(session)) {
                authFailures++;
                return json(Status.UNAUTHORIZED, "{\"error\":\"unauthorized\"}");
            }
            authFailures = 0;

            if (uri.equals("/api/status")) {
                return json(Status.OK, statusJson());
            }
            if (uri.equals("/api/preview.png")) {
                int width = intParam(session, "w", 512);
                byte[] png = call(() -> engine.previewPng(width), MODEL_OP_MS);
                if (png == null) return json(Status.CONFLICT, "{\"error\":\"no_preview\"}");
                return newFixedLengthResponse(Status.OK, "image/png",
                        new java.io.ByteArrayInputStream(png), png.length);
            }
            if (uri.equals("/api/arrange") && method == Method.POST) {
                call(() -> {
                    engine.arrange();
                    return null;
                }, MODEL_OP_MS);
                return json(Status.OK, "{\"ok\":true}");
            }
            if (uri.equals("/api/slice") && method == Method.POST) {
                return slice();
            }
            if (uri.equals("/api/job")) {
                return json(Status.OK, job.toJson());
            }
            if (uri.equals("/api/gcode")) {
                File file = call(engine::gcodeFile, SHORT_OP_MS);
                if (file == null) return json(Status.CONFLICT, "{\"error\":\"no_slice\"}");
                return download(file, "application/x-gcode", "print.gcode");
            }
            if (uri.equals("/api/package")) {
                return packageDownload();
            }
            if (uri.equals("/api/send") && method == Method.POST) {
                boolean print = intParam(session, "print", 0) != 0;
                boolean use3mf = "3mf".equalsIgnoreCase(param(session, "format", "gcode"));
                String message = call(() -> engine.send(print, use3mf), MODEL_OP_MS);
                return json(Status.OK, "{\"ok\":true,\"message\":" + Json.str(message) + "}");
            }
            if (uri.equals("/api/log")) {
                return json(Status.OK, engine.logJson());
            }
            if (uri.startsWith("/api/config/")) {
                return config(uri, method, session);
            }
            if (uri.equals("/api/presets/select") && method == Method.POST) {
                Map<String, Object> body = Json.parseObject(readBody(session));
                String list = Json.string(body, "list", "print");
                String title = Json.string(body, "title", "");
                call(() -> {
                    engine.selectPreset(list, title);
                    return null;
                }, SHORT_OP_MS);
                return json(Status.OK, "{\"ok\":true}");
            }
            if (uri.equals("/api/session") && method == Method.POST) {
                boolean open = intParam(session, "bye", 0) == 0;
                engine.webSeen(open);
                return json(Status.OK, "{\"ok\":true}");
            }
            if (uri.equals("/api/handoff/send") && method == Method.POST) {
                call(() -> {
                    engine.sendToApp();
                    return null;
                }, MODEL_OP_MS);
                return json(Status.OK, "{\"ok\":true}");
            }
            if (uri.equals("/api/handoff/accept") && method == Method.POST) {
                call(() -> {
                    engine.acceptFromApp();
                    return null;
                }, MODEL_OP_MS);
                return json(Status.OK, "{\"ok\":true}");
            }
            if (uri.equals("/api/handoff/dismiss") && method == Method.POST) {
                engine.dismissFromApp();
                return json(Status.OK, "{\"ok\":true}");
            }
            if (uri.startsWith("/api/parts/")) {
                return parts(uri.substring("/api/parts/".length()), method, session);
            }
            return json(Status.NOT_FOUND, "{\"error\":\"not_found\"}");
        } catch (EngineQueue.EngineTimeoutException e) {
            // The native call cannot be interrupted: the process has to go so the next request works.
            if (job.isSlicing()) job.timeout();
            engine.reboot("request_timeout " + uri);
            return json(Status.INTERNAL_ERROR, "{\"error\":\"timeout\"}");
        } catch (IllegalStateException e) {
            String message = e.getMessage() == null ? "state" : e.getMessage();
            Status status = "busy".equals(message) ? Status.CONFLICT : Status.CONFLICT;
            return json(status, "{\"error\":" + Json.str(message) + "}");
        } catch (Json.JsonException e) {
            return json(Status.BAD_REQUEST, "{\"error\":\"bad_json\",\"message\":" + Json.str(e.getMessage()) + "}");
        } catch (IllegalArgumentException e) {
            return json(Status.BAD_REQUEST,
                    "{\"error\":" + Json.str(e.getMessage() == null ? "bad_request" : e.getMessage()) + "}");
        } catch (Throwable t) {
            return json(Status.INTERNAL_ERROR, "{\"error\":" + Json.str(String.valueOf(t)) + "}");
        }
    }

    private String statusJson() throws Exception {
        return queue.call(MODEL_OP_MS, engine::statusJson);
    }

    // ------------------------------------------------------------------ routes

    private Response parts(String tail, Method method, IHTTPSession session) throws Exception {
        // An upload is PUT/POST to /api/parts/{name}: exactly one segment. Anything with a second
        // segment is an operation on a part id, and must not be mistaken for a file called "orient".
        if ((method == Method.PUT || method == Method.POST) && tail.indexOf('/') < 0) {
            String name = sanitize(tail);
            if (name.isEmpty()) return json(Status.BAD_REQUEST, "{\"error\":\"bad_name\"}");
            return upload(name, session);
        }

        String[] pieces = tail.split("/");
        int id = parseId(pieces[0]);

        if (method == Method.DELETE) {
            call(() -> {
                engine.removePart(id);
                return null;
            }, MODEL_OP_MS);
            return json(Status.OK, "{\"ok\":true}");
        }
        if (pieces.length == 2 && "source".equals(pieces[1])) {
            File file = call(() -> engine.sourceOf(id), SHORT_OP_MS);
            if (file == null || !file.isFile()) return json(Status.NOT_FOUND, "{\"error\":\"no_source\"}");
            String mime = "stl".equalsIgnoreCase(extension(file.getName()))
                    ? "model/stl" : "application/octet-stream";
            return download(file, mime, file.getName());
        }
        if (pieces.length == 2 && "transform".equals(pieces[1]) && method == Method.POST) {
            Map<String, Object> body = Json.parseObject(readBody(session));
            double[] translate = Json.vector(body, "translate");
            double[] rotate = Json.vector(body, "rotate");
            double[] scale = Json.vector(body, "scale");
            call(() -> {
                engine.transform(id, translate, rotate, scale);
                return null;
            }, MODEL_OP_MS);
            return json(Status.OK, "{\"ok\":true}");
        }
        if (pieces.length == 2 && method == Method.POST) {
            Map<String, Object> body = new LinkedHashMap<>();
            String raw = readBody(session);
            if (raw != null && !raw.trim().isEmpty()) {
                body = Json.parseObject(raw);
            }
            final Map<String, Object> args = body;
            final String tool = pieces[1];
            call(() -> {
                engine.tool(id, tool, args);
                return null;
            }, MODEL_OP_MS);
            return json(Status.OK, "{\"ok\":true}");
        }
        return json(Status.METHOD_NOT_ALLOWED, "{\"error\":\"method\"}");
    }

    private Response config(String uri, Method method, IHTTPSession session) throws Exception {
        // /api/config/schema?list=print
        if (uri.equals("/api/config/schema")) {
            final String list = param(session, "list", "print");
            final String language = param(session, "lang", "");
            checkConfigList(list);
            return json(Status.OK, call(() -> engine.schemaJson(list, language), MODEL_OP_MS));
        }
        String tail = uri.substring("/api/config/".length());
        int slash = tail.indexOf('/');
        final String list = slash > 0 ? tail.substring(0, slash) : tail;
        final String action = slash > 0 ? tail.substring(slash + 1) : "";
        checkConfigList(list);

        if ("reset".equals(action) && method == Method.POST) {
            call(() -> {
                engine.resetConfig(list);
                return null;
            }, SHORT_OP_MS);
            return json(Status.OK, "{\"ok\":true}");
        }
        if (method == Method.PUT || method == Method.POST) {
            Map<String, Object> body = Json.parseObject(readBody(session));
            final Map<String, String> values = Json.flatten(body);
            call(() -> {
                engine.setConfig(list, values);
                return null;
            }, SHORT_OP_MS);
            return json(Status.OK, "{\"ok\":true}");
        }
        return json(Status.OK, call(() -> engine.configJson(list), MODEL_OP_MS));
    }

    private Response slice() throws Exception {
        // Busy first: the readiness check below needs the engine thread, and while a slice owns it the
        // answer would arrive minutes later.
        if (busyResponse() != null) {
            return json(Status.CONFLICT, "{\"error\":\"busy\",\"job\":" + job.toJson() + "}");
        }
        // Refuse synchronously: a plate with nothing on it (or no profiles) is not a job that starts
        // and then fails, it is a request that cannot run.
        Map<String, Object> status = Json.parseObject(statusJson());
        if (!Boolean.TRUE.equals(status.get("ready"))) {
            return json(Status.CONFLICT, "{\"error\":" + Json.str(Json.string(status, "reason", "not_ready")) + "}");
        }
        if (!job.start()) {
            return json(Status.CONFLICT, "{\"error\":\"busy\",\"job\":" + job.toJson() + "}");
        }
        queue.submitLong(() -> {
            try {
                SliceResult result = engine.slice(job::onProgress);
                job.done(result);
            } catch (Throwable t) {
                job.fail(String.valueOf(t.getMessage() == null ? t : t.getMessage()));
            }
        });
        queue.schedule(SLICE_TIMEOUT_MS, () -> {
            if (!job.isSlicing()) return;
            job.timeout();
            engine.reboot("slice_timeout");
        });
        return json(Status.ACCEPTED, "{\"job\":" + job.toJson() + "}");
    }

    /** Non-null while another engine operation owns the thread (a slice, a load, an arrange). */
    private Object busyResponse() {
        return queue.isBusy() || job.isSlicing() ? Boolean.TRUE : null;
    }

    private Response packageDownload() throws Exception {
        File file;
        try {
            file = call(engine::packageFile, MODEL_OP_MS);
        } catch (IllegalStateException e) {
            return json(Status.CONFLICT, "{\"error\":" + Json.str(e.getMessage()) + "}");
        }
        return download(file, "application/vnd.ms-package.3dmanufacturing-3dmodel+xml",
                "print.gcode.3mf");
    }

    private Response upload(String name, IHTTPSession session) throws Exception {
        Map<String, String> headers = session.getHeaders();
        long length;
        try {
            length = Long.parseLong(headers.get("content-length"));
        } catch (Exception e) {
            return json(Status.LENGTH_REQUIRED, "{\"error\":\"content_length_required\"}");
        }
        if (length <= 0) return json(Status.BAD_REQUEST, "{\"error\":\"empty_body\"}");
        if (length > MAX_UPLOAD_BYTES) return json(Status.PAYLOAD_TOO_LARGE, "{\"error\":\"too_large\"}");

        File target = new File(uploadDir, System.currentTimeMillis() + "-" + name);
        InputStream in = session.getInputStream(); // never close: it wraps the socket
        long written = 0;
        try (OutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while (written < length && (read = in.read(buffer, 0, (int) Math.min(buffer.length, length - written))) > 0) {
                out.write(buffer, 0, read);
                written += read;
            }
        }
        if (written != length) {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
            return json(Status.BAD_REQUEST, "{\"error\":\"truncated\",\"expected\":" + length
                    + ",\"received\":" + written + "}");
        }
        final File source = target;
        final String partName = name;
        int id = call(() -> engine.addPart(partName, source), MODEL_OP_MS);
        return json(Status.OK, "{\"id\":" + id + ",\"name\":" + Json.str(partName)
                + ",\"bytes\":" + written + "}");
    }

    private static int parseId(String text) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("bad_id");
        }
    }

    /** Only [A-Za-z0-9._-]: "..%2f" must never reach the uploads directory. */
    private static String sanitize(String name) {
        if (name == null) return "";
        String leaf = name.substring(name.lastIndexOf('/') + 1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < leaf.length(); i++) {
            char c = leaf.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '.' || c == '_' || c == '-') {
                sb.append(c);
            }
        }
        String clean = sb.toString();
        if (clean.startsWith(".") || clean.isEmpty()) return "";
        return clean;
    }

    // ------------------------------------------------------------------ responses

    private Response asset(String uri) {
        String path = uri.split("\\?")[0];
        if (path.equals("/") || path.isEmpty()) path = "/index.html";
        String relative = path.substring(1);
        if (relative.contains("..")) return json(Status.FORBIDDEN, "{\"error\":\"forbidden\"}");
        File file = new File(webDir, relative);
        if (!file.isFile()) return json(Status.NOT_FOUND, "{\"error\":\"not_found\"}");
        try {
            Response response = newFixedLengthResponse(Status.OK, mimeOf(file.getName()),
                    new FileInputStream(file), file.length());
            response.addHeader("Cache-Control", "no-store");
            return response;
        } catch (IOException e) {
            return json(Status.INTERNAL_ERROR, "{\"error\":\"read_failed\"}");
        }
    }

    private Response download(File file, String mime, String name) throws IOException {
        Response response = newFixedLengthResponse(Status.OK, mime, new FileInputStream(file), file.length());
        response.addHeader("Content-Disposition", "attachment; filename=\"" + name + "\"");
        return response;
    }

    private static Response json(Status status, String body) {
        Response response = newFixedLengthResponse(status, "application/json", body);
        // The plate and the job change constantly: a cached copy is a stale UI (deleted parts that keep
        // showing up). Chrome happily reuses a GET without cache headers.
        response.addHeader("Cache-Control", "no-store, must-revalidate");
        response.addHeader("Pragma", "no-cache");
        return response;
    }

    private static String mimeOf(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".html")) return "text/html";
        if (lower.endsWith(".js")) return "application/javascript";
        if (lower.endsWith(".css")) return "text/css";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".svg")) return "image/svg+xml";
        return "application/octet-stream";
    }

    // ------------------------------------------------------------------ helpers

    private <T> T call(Callable<T> task, long timeoutMs) throws Exception {
        return queue.call(timeoutMs, task);
    }

    private boolean authorized(IHTTPSession session) {
        String header = session.getHeaders().get("x-orca-token");
        String query = null;
        try {
            query = session.getParms().get("t");
        } catch (Throwable ignored) {
        }
        return token.equals(header) || token.equals(query);
    }

    /** Only the three profile lists exist; a typo must answer 400, not reach the engine. */
    private static void checkConfigList(String list) {
        if (!"print".equals(list) && !"filament".equals(list) && !"printer".equals(list)) {
            throw new IllegalArgumentException("bad_list");
        }
    }

    private static String param(IHTTPSession session, String name, String fallback) {
        try {
            String value = session.getParms().get(name);
            return value == null || value.isEmpty() ? fallback : value;
        } catch (Throwable t) {
            return fallback;
        }
    }

    private static int intParam(IHTTPSession session, String name, int fallback) {
        try {
            return Integer.parseInt(param(session, name, String.valueOf(fallback)));
        } catch (Throwable t) {
            return fallback;
        }
    }

    /**
     * Raw body. NanoHTTPD parses POST bodies into {@code postData} only when asked to; PUT bodies are
     * read from the stream. Keeping it explicit avoids buffering half a gigabyte in memory.
     */
    private static String readBody(IHTTPSession session) throws IOException, NanoHTTPD.ResponseException {
        String lengthHeader = session.getHeaders().get("content-length");
        int length;
        try {
            length = lengthHeader == null ? 0 : Integer.parseInt(lengthHeader);
        } catch (NumberFormatException e) {
            length = 0;
        }
        if (length <= 0) return "";
        if (length > 4 * 1024 * 1024) throw new IllegalArgumentException("body_too_large");
        byte[] buffer = new byte[length];
        int read = 0;
        InputStream in = session.getInputStream();
        while (read < length) {
            int got = in.read(buffer, read, length - read);
            if (got <= 0) break;
            read += got;
        }
        return read == 0 ? "" : new String(buffer, 0, read, StandardCharsets.UTF_8);
    }

    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1);
    }

    /** Unused helper kept for the harness: part ids in a deterministic order. */
    static List<Integer> idsOf(String statusJson) throws Json.JsonException {
        List<Integer> ids = new ArrayList<>();
        Object parts = Json.parseObject(statusJson).get("parts");
        if (parts instanceof List) {
            for (Object part : (List<?>) parts) {
                if (part instanceof Map) {
                    ids.add((int) Json.number((Map<String, Object>) part, "id", 0));
                }
            }
        }
        return ids;
    }
}
