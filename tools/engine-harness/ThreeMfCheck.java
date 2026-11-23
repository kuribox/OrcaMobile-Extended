package harness;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import ru.ytkab0bp.slicebeam.engine.ThreeMfReader;

/**
 * Checks the 3MF reader on a file written the way the app's exporter writes them (PrusaSlicer style) and,
 * when given, on real project files. Prints "ok name" / "FAIL name" lines for run.sh.
 */
public final class ThreeMfCheck {
    static int failures;

    static void check(String name, boolean ok, String detail) {
        System.out.println((ok ? "ok   " : "FAIL ") + name + (detail.isEmpty() ? "" : "  " + detail));
        if (!ok) failures++;
    }

    static boolean near(double a, double b) {
        return Math.abs(a - b) < 0.01;
    }

    public static void main(String[] args) throws Exception {
        File dir = new File(args[0]);
        dir.mkdirs();

        // A 10x20x30 box with a vertex list shared by 12 triangles, built twice: object 1 is the mesh,
        // object 2 is a second instance of it (a <component> pointing at object 1).
        File synthetic = new File(dir, "synthetic.3mf");
        String vertices =
                "<vertex x=\"0\" y=\"0\" z=\"0\"/><vertex x=\"10\" y=\"0\" z=\"0\"/><vertex x=\"10\" y=\"20\" z=\"0\"/>"
                + "<vertex x=\"0\" y=\"20\" z=\"0\"/><vertex x=\"0\" y=\"0\" z=\"30\"/><vertex x=\"10\" y=\"0\" z=\"30\"/>"
                + "<vertex x=\"10\" y=\"20\" z=\"30\"/><vertex x=\"0\" y=\"20\" z=\"30\"/>";
        String triangles =
                "<triangle v1=\"0\" v2=\"2\" v3=\"1\"/><triangle v1=\"0\" v2=\"3\" v3=\"2\"/>"
                + "<triangle v1=\"4\" v2=\"5\" v3=\"6\"/><triangle v1=\"4\" v2=\"6\" v3=\"7\"/>"
                + "<triangle v1=\"0\" v2=\"1\" v3=\"5\"/><triangle v1=\"0\" v2=\"5\" v3=\"4\"/>"
                + "<triangle v1=\"1\" v2=\"2\" v3=\"6\"/><triangle v1=\"1\" v2=\"6\" v3=\"5\"/>"
                + "<triangle v1=\"2\" v2=\"3\" v3=\"7\"/><triangle v1=\"2\" v2=\"7\" v3=\"6\"/>"
                + "<triangle v1=\"3\" v2=\"0\" v3=\"4\"/><triangle v1=\"3\" v2=\"4\" v3=\"7\"/>";
        String model = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<model unit=\"millimeter\" xml:lang=\"en-US\" xmlns=\"http://schemas.microsoft.com/3dmanufacturing/core/2015/02\">\n"
                + " <metadata name=\"Title\">x &gt; y</metadata>\n"
                + " <resources>\n"
                + "  <object id=\"1\" type=\"model\"><mesh><vertices>" + vertices + "</vertices><triangles>" + triangles + "</triangles></mesh></object>\n"
                + "  <object id=\"2\" type=\"model\"><components><component objectid=\"1\"/></components></object>\n"
                + " </resources>\n"
                + " <build>\n"
                // identity translated by (100, 50, 0)
                + "  <item objectid=\"1\" transform=\"1 0 0 0 1 0 0 0 1 100 50 0\" printable=\"1\"/>\n"
                // rotated 90 degrees about Z (x' = -y, y' = x) and translated by (10, 10, 0)
                + "  <item objectid=\"2\" transform=\"0 1 0 -1 0 0 0 0 1 10 10 0\" printable=\"1\"/>\n"
                + " </build>\n</model>\n";
        String config = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<config>\n"
                + " <object id=\"1\" instances_count=\"1\">\n"
                + "  <metadata type=\"object\" key=\"name\" value=\"Caja &amp; tapa\"/>\n"
                + "  <volume firstid=\"0\" lastid=\"11\"><metadata type=\"volume\" key=\"name\" value=\"volumen\"/></volume>\n"
                + " </object>\n"
                + " <object id=\"2\" instances_count=\"1\"><metadata type=\"object\" key=\"name\" value=\"Segunda\"/></object>\n"
                + "</config>\n";
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(synthetic))) {
            put(zip, "3D/3dmodel.model", model);
            put(zip, "Metadata/Slic3r_PE_model.config", config);
        }

        List<ThreeMfReader.Item> items = ThreeMfReader.read(synthetic);
        check("dos piezas desde <build>", items.size() == 2, "items=" + items.size());
        ThreeMfReader.Item first = items.get(0);
        check("12 triángulos", first.triangleCount() == 12, "n=" + first.triangleCount());
        double[] a = first.bounds();
        check("traslación aplicada", near(a[0], 100) && near(a[1], 50) && near(a[3], 110) && near(a[4], 70),
                java.util.Arrays.toString(a));
        check("nombre con entidad XML", "Caja & tapa".equals(first.name), "'" + first.name + "'");
        ThreeMfReader.Item second = items.get(1);
        double[] b = second.bounds();
        // 10x20 rotated 90 degrees about Z becomes 20x10: x in [10-20, 10], y in [10, 20]
        check("componente + rotación", near(b[0], -10) && near(b[3], 10) && near(b[1], 10) && near(b[4], 20)
                && near(b[5], 30), java.util.Arrays.toString(b));
        check("el nombre del volumen no pisa al del objeto", "Segunda".equals(second.name), "'" + second.name + "'");

        File stl = new File(dir, "baked.stl");
        ThreeMfReader.writeBinaryStl(first.triangles, stl);
        ByteBuffer buffer = ByteBuffer.wrap(Files.readAllBytes(stl.toPath())).order(ByteOrder.LITTLE_ENDIAN);
        check("STL: 84 + 50 bytes por triángulo", stl.length() == 84 + 50L * 12, "bytes=" + stl.length());
        check("STL: cuenta de triángulos", buffer.getInt(80) == 12, "n=" + buffer.getInt(80));
        float nz = buffer.getFloat(84 + 8);
        check("STL: normal unitaria", Math.abs(Math.abs(nz) - 1) < 0.001 || Math.abs(nz) < 1.001, "nz=" + nz);

        // Real files: geometry must come out, with a plausible size.
        for (int i = 1; i < args.length; i++) {
            File real = new File(args[i]);
            if (!real.isFile()) continue;
            long start = System.currentTimeMillis();
            List<ThreeMfReader.Item> list = ThreeMfReader.read(real);
            long ms = System.currentTimeMillis() - start;
            int total = 0;
            for (ThreeMfReader.Item item : list) total += item.triangleCount();
            double[] box = list.isEmpty() ? new double[6] : list.get(0).bounds();
            check("real " + real.getName() + ": hay geometría", !list.isEmpty() && total > 100,
                    list.size() + " objetos, " + total + " triángulos, " + ms + " ms");
            System.out.printf("     caja %.1f x %.1f x %.1f mm%n", box[3] - box[0], box[4] - box[1], box[5] - box[2]);
        }
        System.out.println(failures == 0 ? "THREEMF_OK" : "THREEMF_FAIL " + failures);
        System.exit(failures == 0 ? 0 : 1);
    }

    static void put(ZipOutputStream zip, String name, String text) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
