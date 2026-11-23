package ru.ytkab0bp.slicebeam.engine;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Reads the geometry out of a 3MF so the browser can draw it.
 *
 * <p>The native layer does not expose meshes to Java, and the 3D view of the page only understands STL.
 * A 3MF is a zip of XML, so this reads it directly: every build item becomes one {@link Item} with its
 * triangles already in plate coordinates (component and build transforms applied), and
 * {@link #writeBinaryStl} turns that into a file the page can load.
 *
 * <p>Pure Java on purpose (no Android types): the JVM harness exercises it with real files.
 */
public final class ThreeMfReader {

    /** One printable object, in plate coordinates. */
    public static final class Item {
        public String name = "";
        /** 9 floats per triangle: x1 y1 z1 x2 y2 z2 x3 y3 z3. */
        public float[] triangles = new float[0];

        public int triangleCount() {
            return triangles.length / 9;
        }

        /** {minX, minY, minZ, maxX, maxY, maxZ}; zeros when empty. */
        public double[] bounds() {
            double[] b = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE,
                    -Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
            for (int i = 0; i + 2 < triangles.length; i += 3) {
                for (int axis = 0; axis < 3; axis++) {
                    double v = triangles[i + axis];
                    if (v < b[axis]) b[axis] = v;
                    if (v > b[axis + 3]) b[axis + 3] = v;
                }
            }
            if (triangles.length == 0) return new double[6];
            return b;
        }
    }

    private ThreeMfReader() {}

    // ------------------------------------------------------------------ model

    private static final class Mesh {
        float[] vertices = new float[48];
        int vertexCount;
        int[] triangles = new int[48];
        int triangleCount;

        void addVertex(float x, float y, float z) {
            if ((vertexCount + 1) * 3 > vertices.length) vertices = grow(vertices, vertices.length * 2);
            vertices[vertexCount * 3] = x;
            vertices[vertexCount * 3 + 1] = y;
            vertices[vertexCount * 3 + 2] = z;
            vertexCount++;
        }

        void addTriangle(int a, int b, int c) {
            if ((triangleCount + 1) * 3 > triangles.length) triangles = grow(triangles, triangles.length * 2);
            triangles[triangleCount * 3] = a;
            triangles[triangleCount * 3 + 1] = b;
            triangles[triangleCount * 3 + 2] = c;
            triangleCount++;
        }
    }

    private static final class Component {
        String entry; // null: same file
        int objectId;
        double[] matrix;
    }

    private static final class Obj {
        Mesh mesh;
        final List<Component> components = new ArrayList<>();
    }

    private static final class BuildItem {
        int objectId;
        double[] matrix;
    }

    private static final String ROOT_MODEL = "3d/3dmodel.model";

    // ------------------------------------------------------------------ public api

    public static List<Item> read(File file) throws IOException {
        try (ZipFile zip = new ZipFile(file)) {
            Map<String, Map<Integer, Obj>> files = new HashMap<>();
            List<BuildItem> build = new ArrayList<>();
            List<String> names = new ArrayList<>();

            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String key = normalize(entry.getName());
                if (entry.isDirectory()) continue;
                if (key.endsWith(".model")) {
                    try (InputStream in = new BufferedInputStream(zip.getInputStream(entry), 1 << 16)) {
                        files.put(key, parseModel(in, key.equals(ROOT_MODEL) ? build : null));
                    }
                } else if (key.equals("metadata/slic3r_pe_model.config") || key.equals("metadata/model_settings.config")) {
                    // PrusaSlicer-style first; Orca's file is only a fallback for names.
                    if (names.isEmpty()) {
                        try (InputStream in = new BufferedInputStream(zip.getInputStream(entry), 1 << 16)) {
                            names = parseNames(in);
                        }
                    }
                }
            }

            List<Item> items = new ArrayList<>();
            Map<Integer, Obj> root = files.get(ROOT_MODEL);
            if (root == null) return items;
            for (int i = 0; i < build.size(); i++) {
                BuildItem buildItem = build.get(i);
                Obj object = root.get(buildItem.objectId);
                if (object == null) continue;
                List<float[]> parts = new ArrayList<>();
                collect(object, ROOT_MODEL, buildItem.matrix, files, parts, 0);
                int total = 0;
                for (float[] part : parts) total += part.length;
                if (total == 0) continue;
                Item item = new Item();
                item.triangles = new float[total];
                int cursor = 0;
                for (float[] part : parts) {
                    System.arraycopy(part, 0, item.triangles, cursor, part.length);
                    cursor += part.length;
                }
                item.name = i < names.size() ? names.get(i) : "";
                items.add(item);
            }
            return items;
        }
    }

    /** Writes the triangles as a binary STL (with real facet normals: the page shades by them). */
    public static void writeBinaryStl(float[] triangles, File target) throws IOException {
        int count = triangles.length / 9;
        try (FileOutputStream out = new FileOutputStream(target, false)) {
            FileChannel channel = out.getChannel();
            ByteBuffer header = ByteBuffer.allocate(84).order(ByteOrder.LITTLE_ENDIAN);
            byte[] label = "OrcaM baked from 3MF".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            header.put(label);
            header.position(80);
            header.putInt(count);
            header.flip();
            channel.write(header);

            ByteBuffer body = ByteBuffer.allocate(50 * 4096).order(ByteOrder.LITTLE_ENDIAN);
            for (int t = 0; t < count; t++) {
                int o = t * 9;
                float ax = triangles[o + 3] - triangles[o], ay = triangles[o + 4] - triangles[o + 1],
                        az = triangles[o + 5] - triangles[o + 2];
                float bx = triangles[o + 6] - triangles[o], by = triangles[o + 7] - triangles[o + 1],
                        bz = triangles[o + 8] - triangles[o + 2];
                float nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx;
                float length = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                if (length > 0) {
                    nx /= length;
                    ny /= length;
                    nz /= length;
                }
                body.putFloat(nx).putFloat(ny).putFloat(nz);
                for (int k = 0; k < 9; k++) body.putFloat(triangles[o + k]);
                body.putShort((short) 0);
                if (body.remaining() < 50) {
                    body.flip();
                    channel.write(body);
                    body.clear();
                }
            }
            body.flip();
            if (body.hasRemaining()) channel.write(body);
        }
    }

    // ------------------------------------------------------------------ resolving geometry

    private static void collect(Obj object, String entry, double[] matrix, Map<String, Map<Integer, Obj>> files,
                                List<float[]> out, int depth) {
        if (depth > 8) return; // a component cycle must not hang the engine
        if (object.mesh != null && object.mesh.triangleCount > 0) out.add(transform(object.mesh, matrix));
        for (Component component : object.components) {
            String target = component.entry != null ? component.entry : entry;
            Map<Integer, Obj> table = files.get(target);
            Obj child = table == null ? null : table.get(component.objectId);
            if (child == null) continue;
            collect(child, target, multiply(matrix, component.matrix), files, out, depth + 1);
        }
    }

    private static float[] transform(Mesh mesh, double[] m) {
        float[] out = new float[mesh.triangleCount * 9];
        int cursor = 0;
        for (int t = 0; t < mesh.triangleCount; t++) {
            boolean valid = true;
            for (int k = 0; k < 3; k++) {
                if (mesh.triangles[t * 3 + k] < 0 || mesh.triangles[t * 3 + k] >= mesh.vertexCount) valid = false;
            }
            if (!valid) continue;
            for (int k = 0; k < 3; k++) {
                int v = mesh.triangles[t * 3 + k] * 3;
                double x = mesh.vertices[v], y = mesh.vertices[v + 1], z = mesh.vertices[v + 2];
                out[cursor++] = (float) (m[0] * x + m[3] * y + m[6] * z + m[9]);
                out[cursor++] = (float) (m[1] * x + m[4] * y + m[7] * z + m[10]);
                out[cursor++] = (float) (m[2] * x + m[5] * y + m[8] * z + m[11]);
            }
        }
        if (cursor == out.length) return out;
        float[] trimmed = new float[cursor];
        System.arraycopy(out, 0, trimmed, 0, cursor);
        return trimmed;
    }

    private static final double[] IDENTITY = {1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0};

    /** Applies {@code b} first and then {@code a}. Layout: the 3MF order m00 m01 m02 m10 ... m30 m31 m32. */
    private static double[] multiply(double[] a, double[] b) {
        double[] r = new double[12];
        // v' = v * B * A with row vectors; rows of the 3x3 are (0,1,2) (3,4,5) (6,7,8), translation (9,10,11).
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                double sum = 0;
                for (int k = 0; k < 3; k++) sum += b[row * 3 + k] * a[k * 3 + col];
                r[row * 3 + col] = sum;
            }
        }
        for (int col = 0; col < 3; col++) {
            double sum = a[9 + col];
            for (int k = 0; k < 3; k++) sum += b[9 + k] * a[k * 3 + col];
            r[9 + col] = sum;
        }
        return r;
    }

    // ------------------------------------------------------------------ xml

    /** A start tag: its name and raw attribute text. No dependency on any XML library (Android has none of StAX). */
    private static final class Tag {
        char[] text = new char[256];
        int length;
        int nameEnd;
        boolean closing;

        String name() {
            return new String(text, closing ? 1 : 0, nameEnd - (closing ? 1 : 0));
        }

        boolean is(String expected) {
            int start = closing ? 1 : 0;
            if (nameEnd - start != expected.length()) return false;
            for (int i = 0; i < expected.length(); i++) {
                if (text[start + i] != expected.charAt(i)) return false;
            }
            return true;
        }

        /** Index just after {@code key="}, or -1. The key must start at a space or colon. */
        private int find(String key) {
            int n = key.length();
            for (int i = nameEnd; i + n + 1 < length; i++) {
                if (text[i + n] != '=') continue;
                char before = i == 0 ? ' ' : text[i - 1];
                if (before != ' ' && before != ':' && before != '\t' && before != '\n' && before != '\r') continue;
                boolean same = true;
                for (int k = 0; k < n; k++) {
                    if (text[i + k] != key.charAt(k)) {
                        same = false;
                        break;
                    }
                }
                if (!same) continue;
                char quote = text[i + n + 1];
                if (quote == '"' || quote == '\'') return i + n + 2;
            }
            return -1;
        }

        String str(String key) {
            int start = find(key);
            if (start < 0) return null;
            char quote = text[start - 1];
            int end = start;
            while (end < length && text[end] != quote) end++;
            return unescape(new String(text, start, end - start));
        }

        double num(String key, double fallback) {
            int start = find(key);
            if (start < 0) return fallback;
            char quote = text[start - 1];
            int end = start;
            while (end < length && text[end] != quote) end++;
            try {
                return Double.parseDouble(new String(text, start, end - start).trim());
            } catch (NumberFormatException e) {
                return fallback;
            }
        }
    }

    private interface TagHandler {
        void onTag(Tag tag);
    }

    private static void scan(InputStream in, TagHandler handler) throws IOException {
        Tag tag = new Tag();
        Tag synthetic = new Tag();
        int c;
        while ((c = in.read()) >= 0) {
            if (c != '<') continue;
            int next = in.read();
            if (next < 0) return;
            if (next == '?') {
                skipUntil(in, "?>");
                continue;
            }
            if (next == '!') {
                int third = in.read();
                if (third == '-') {
                    skipUntil(in, "-->");
                } else {
                    skipUntil(in, ">");
                }
                continue;
            }
            tag.length = 0;
            tag.closing = false;
            tag.nameEnd = -1;
            int quote = 0;
            int ch = next;
            while (ch >= 0) {
                if (quote != 0) {
                    if (ch == quote) quote = 0;
                } else if (ch == '"' || ch == '\'') {
                    quote = ch;
                } else if (ch == '>') {
                    break;
                }
                if (tag.length == tag.text.length) tag.text = grow(tag.text, tag.text.length * 2);
                tag.text[tag.length++] = (char) ch;
                if (tag.nameEnd < 0 && (ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r' || ch == '/')
                        && tag.length > 1) {
                    tag.nameEnd = tag.length - 1;
                }
                ch = in.read();
            }
            if (tag.length == 0) continue;
            if (tag.text[0] == '/') tag.closing = true;
            if (tag.nameEnd < 0) tag.nameEnd = tag.length;
            handler.onTag(tag);
            // A self-closing <object/>, <volume/> or <part/> must still close what it opened. Vertices and
            // triangles (millions of them) are self-closing too, and do not need a closing event.
            if (!tag.closing && tag.text[tag.length - 1] == '/'
                    && (tag.is("object") || tag.is("volume") || tag.is("part"))) {
                String name = new String(tag.text, 0, tag.nameEnd);
                synthetic.text = ("/" + name).toCharArray();
                synthetic.length = synthetic.text.length;
                synthetic.nameEnd = synthetic.length;
                synthetic.closing = true;
                handler.onTag(synthetic);
            }
        }
    }

    private static void skipUntil(InputStream in, String end) throws IOException {
        int matched = 0;
        int c;
        while ((c = in.read()) >= 0) {
            if (c == end.charAt(matched)) {
                if (++matched == end.length()) return;
            } else {
                matched = c == end.charAt(0) ? 1 : 0;
            }
        }
    }

    private static Map<Integer, Obj> parseModel(InputStream in, List<BuildItem> build) throws IOException {
        final Map<Integer, Obj> objects = new HashMap<>();
        final Obj[] current = {null};
        scan(in, tag -> {
            if (tag.closing) {
                if (tag.is("object")) current[0] = null;
                return;
            }
            if (tag.is("object")) {
                Obj object = new Obj();
                objects.put((int) tag.num("id", -1), object);
                current[0] = object;
            } else if (tag.is("mesh") && current[0] != null) {
                current[0].mesh = new Mesh();
            } else if (tag.is("vertex") && current[0] != null && current[0].mesh != null) {
                current[0].mesh.addVertex((float) tag.num("x", 0), (float) tag.num("y", 0), (float) tag.num("z", 0));
            } else if (tag.is("triangle") && current[0] != null && current[0].mesh != null) {
                current[0].mesh.addTriangle((int) tag.num("v1", -1), (int) tag.num("v2", -1), (int) tag.num("v3", -1));
            } else if (tag.is("component") && current[0] != null) {
                Component component = new Component();
                component.objectId = (int) tag.num("objectid", -1);
                String path = tag.str("path");
                component.entry = path == null || path.isEmpty() ? null : normalize(path);
                component.matrix = matrix(tag.str("transform"));
                current[0].components.add(component);
            } else if (tag.is("item") && build != null) {
                BuildItem item = new BuildItem();
                item.objectId = (int) tag.num("objectid", -1);
                item.matrix = matrix(tag.str("transform"));
                build.add(item);
            }
        });
        return objects;
    }

    /** Object names from the slicer's own config part, one entry per build item (instances repeat). */
    private static List<String> parseNames(InputStream in) throws IOException {
        final List<String> names = new ArrayList<>();
        final String[] objectName = {null};
        final int[] instances = {1};
        final boolean[] inObject = {false};
        final int[] insideSub = {0}; // depth inside <volume>/<part>: their metadata names are not the object's
        scan(in, tag -> {
            if (tag.closing) {
                if (tag.is("volume") || tag.is("part")) {
                    if (insideSub[0] > 0) insideSub[0]--;
                } else if (tag.is("object") && inObject[0]) {
                    String name = objectName[0] == null ? "" : objectName[0];
                    for (int i = 0; i < Math.max(1, instances[0]); i++) names.add(name);
                    inObject[0] = false;
                }
                return;
            }
            if (tag.is("object")) {
                inObject[0] = true;
                objectName[0] = null;
                instances[0] = (int) tag.num("instances_count", 1);
                insideSub[0] = 0;
            } else if (tag.is("volume") || tag.is("part")) {
                insideSub[0]++;
            } else if (tag.is("metadata") && inObject[0] && insideSub[0] == 0) {
                String key = tag.str("key");
                String type = tag.str("type");
                if ("name".equals(key) && (type == null || "object".equals(type))) {
                    objectName[0] = tag.str("value");
                }
            }
        });
        return names;
    }

    // ------------------------------------------------------------------ helpers

    private static double[] matrix(String text) {
        if (text == null) return IDENTITY;
        String[] parts = text.trim().split("\\s+");
        if (parts.length != 12) return IDENTITY;
        double[] m = new double[12];
        try {
            for (int i = 0; i < 12; i++) m[i] = Double.parseDouble(parts[i]);
        } catch (NumberFormatException e) {
            return IDENTITY;
        }
        return m;
    }

    private static String normalize(String name) {
        String key = name.replace('\\', '/').toLowerCase(Locale.ROOT);
        while (key.startsWith("/")) key = key.substring(1);
        return key;
    }

    private static String unescape(String raw) {
        if (raw.indexOf('&') < 0) return raw;
        return raw.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&apos;", "'").replace("&amp;", "&");
    }

    private static float[] grow(float[] source, int size) {
        float[] bigger = new float[size];
        System.arraycopy(source, 0, bigger, 0, source.length);
        return bigger;
    }

    private static int[] grow(int[] source, int size) {
        int[] bigger = new int[size];
        System.arraycopy(source, 0, bigger, 0, source.length);
        return bigger;
    }

    private static char[] grow(char[] source, int size) {
        char[] bigger = new char[size];
        System.arraycopy(source, 0, bigger, 0, source.length);
        return bigger;
    }
}
