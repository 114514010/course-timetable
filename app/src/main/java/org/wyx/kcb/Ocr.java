package org.wyx.kcb;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.net.Uri;

import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.util.concurrent.TimeUnit;

/**
 * 离线 OCR：ML Kit 中文识别（模型打包在 assets 里，不联网、不依赖 GMS）。
 * 输出每个文本块的文字与像素坐标，交给网页层做表格版式还原。
 */
public class Ocr {

    public static String recognize(Context ctx, Uri uri) throws Exception {
        Bitmap bmp = decode(ctx, uri);
        if (bmp == null) throw new Exception("图片打不开");

        TextRecognizer rec = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
        try {
            InputImage img = InputImage.fromBitmap(bmp, 0);
            Task<Text> task = rec.process(img);
            Text text = Tasks.await(task, 120, TimeUnit.SECONDS);

            JSONObject out = new JSONObject();
            out.put("imgW", bmp.getWidth());
            out.put("imgH", bmp.getHeight());
            String full = text.getText();
            out.put("text", full == null ? "" : full);
            JSONArray blocks = new JSONArray();
            for (Text.TextBlock b : text.getTextBlocks()) {
                JSONObject bo = new JSONObject();
                bo.put("t", oneLine(b.getText()));
                Rect r = b.getBoundingBox();
                if (r != null) {
                    bo.put("x", r.left);
                    bo.put("y", r.top);
                    bo.put("w", r.width());
                    bo.put("h", r.height());
                }
                JSONArray lines = new JSONArray();
                for (Text.Line ln : b.getLines()) {
                    JSONObject lo = new JSONObject();
                    lo.put("t", oneLine(ln.getText()));
                    Rect lr = ln.getBoundingBox();
                    if (lr != null) {
                        lo.put("x", lr.left);
                        lo.put("y", lr.top);
                        lo.put("w", lr.width());
                        lo.put("h", lr.height());
                        lo.put("cy", lr.centerY());
                        lo.put("cx", lr.centerX());
                    }
                    lines.put(lo);
                }
                bo.put("lines", lines);
                blocks.put(bo);
            }
            out.put("blocks", blocks);
            return out.toString();
        } finally {
            rec.close();
            if (!bmp.isRecycled()) bmp.recycle();
        }
    }

    private static String oneLine(String s) {
        return s == null ? "" : s.replaceAll("[\\r\\n]+", " ").trim();
    }

    private static Bitmap decode(Context ctx, Uri uri) throws Exception {
        BitmapFactory.Options probe = new BitmapFactory.Options();
        probe.inJustDecodeBounds = true;
        InputStream is = ctx.getContentResolver().openInputStream(uri);
        if (is == null) return null;
        BitmapFactory.decodeStream(is, null, probe);
        is.close();

        int scale = 1;
        int max = 2200;
        while (probe.outWidth / scale > max || probe.outHeight / scale > max) scale *= 2;

        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = scale;
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        is = ctx.getContentResolver().openInputStream(uri);
        if (is == null) return null;
        Bitmap bmp = BitmapFactory.decodeStream(is, null, o);
        is.close();
        return bmp;
    }
}
