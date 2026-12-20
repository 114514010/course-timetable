import org.json.*;
import org.wyx.kcb.OcrParser;
import java.nio.file.*;

/** 用法：javac -cp json.jar OcrParser.java Dump.java && java -cp .:json.jar Dump sample-ocr.json */
public class Dump {
    public static void main(String[] a) throws Exception {
        String s = new String(Files.readAllBytes(Paths.get(a[0])), "UTF-8");
        OcrParser.Draft d = OcrParser.fromOcr(s);
        if (d == null) {
            System.out.println("排不出表");
            return;
        }
        System.out.println(d.summary);
        for (int i = 0; i < d.periods.length(); i++) {
            JSONObject p = d.periods.getJSONObject(i);
            StringBuilder sb = new StringBuilder(p.optString("name") + " ["
                    + p.optString("start") + "-" + p.optString("end") + "] ");
            for (int day = 0; day < 7; day++) {
                JSONObject r = d.cells.optJSONObject(String.valueOf(day));
                sb.append(r == null ? "-" : r.optString(String.valueOf(i), "·")).append(" | ");
            }
            System.out.println(sb);
        }
    }
}
