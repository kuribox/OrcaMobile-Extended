package ru.ytkab0bp.slicebeam.engine;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;

import java.io.ByteArrayOutputStream;
import java.util.List;

/**
 * Top view of the plate as a PNG.
 *
 * <p>Draws the bounding boxes of the parts instead of the meshes: this process has no GL context and
 * the browser already gets the real geometry through {@code /api/parts/{id}/source}. It is a thumbnail
 * for the part list, not the 3D view.
 */
public final class PlateImage {

    public static final class Part {
        public String name = "";
        public double[] min = {0, 0};
        public double[] max = {0, 0};
    }

    private PlateImage() {}

    public static byte[] render(List<Part> parts, double[] bed, int maxWidth) {
        try {
            int width = maxWidth > 0 ? Math.max(160, Math.min(1024, maxWidth)) : 512;
            double bedX = bed != null && bed.length > 0 && bed[0] > 10 ? bed[0] : 250;
            double bedY = bed != null && bed.length > 1 && bed[1] > 10 ? bed[1] : 210;
            int height = (int) Math.max(64, Math.round(width * bedY / bedX));

            Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            canvas.drawColor(Color.rgb(28, 30, 34));

            Paint grid = new Paint();
            grid.setColor(Color.rgb(52, 56, 62));
            grid.setStrokeWidth(1);
            for (int i = 1; i < 10; i++) {
                float x = width * i / 10f;
                float y = height * i / 10f;
                canvas.drawLine(x, 0, x, height, grid);
                canvas.drawLine(0, y, width, y, grid);
            }

            Paint border = new Paint();
            border.setStyle(Paint.Style.STROKE);
            border.setColor(Color.rgb(90, 96, 104));
            border.setStrokeWidth(2);
            canvas.drawRect(1, 1, width - 2, height - 2, border);

            Paint box = new Paint();
            box.setColor(Color.rgb(240, 160, 70));
            box.setStyle(Paint.Style.FILL);

            Paint outline = new Paint();
            outline.setStyle(Paint.Style.STROKE);
            outline.setColor(Color.rgb(255, 200, 130));
            outline.setStrokeWidth(2);

            Paint label = new Paint();
            label.setColor(Color.WHITE);
            label.setTextSize(Math.max(13, width / 42f));

            float scaleX = (float) (width / bedX);
            float scaleY = (float) (height / bedY);
            for (Part part : parts) {
                // The bed origin is bottom-left in slicer space, top-left on the canvas.
                float left = (float) (part.min[0] * scaleX);
                float right = (float) (part.max[0] * scaleX);
                float top = (float) (height - part.max[1] * scaleY);
                float bottom = (float) (height - part.min[1] * scaleY);
                RectF rect = new RectF(Math.min(left, right), Math.min(top, bottom),
                        Math.max(left, right), Math.max(top, bottom));
                canvas.drawRect(rect, box);
                canvas.drawRect(rect, outline);
                canvas.drawText(part.name, rect.left + 4, Math.max(12, rect.top - 4), label);
            }

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.PNG, 90, out);
            bitmap.recycle();
            return out.toByteArray();
        } catch (Throwable t) {
            return null;
        }
    }
}
