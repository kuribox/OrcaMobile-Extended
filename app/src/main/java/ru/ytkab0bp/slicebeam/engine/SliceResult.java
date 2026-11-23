package ru.ytkab0bp.slicebeam.engine;

import java.io.File;

/** Result of one successful slice, as the web page reports it. */
public final class SliceResult {
    public File gcode;
    public long bytes;
    public String sha256 = "";
    public int seconds;
    public double grams;
    public int layers;
    public double averageSpeed;
    public double layerHeightAverage;
    public String recommendedName = "print";
    public long startedAt;
    public long finishedAt;

    public String toJson() {
        StringBuilder sb = new StringBuilder("{");
        sb.append("\"bytes\":").append(bytes);
        sb.append(",\"sha256\":").append(Json.str(sha256));
        sb.append(",\"seconds\":").append(seconds);
        sb.append(",\"grams\":").append(Json.num(grams));
        sb.append(",\"layers\":").append(layers);
        sb.append(",\"averageSpeed\":").append(Json.num(averageSpeed));
        sb.append(",\"layerHeight\":").append(Json.num(layerHeightAverage));
        sb.append(",\"recommendedName\":").append(Json.str(recommendedName));
        sb.append(",\"elapsedMs\":").append(finishedAt - startedAt);
        return sb.append('}').toString();
    }
}
