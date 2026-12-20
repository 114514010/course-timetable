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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 离线 OCR：ML Kit 中文识别（模型在 assets 里，不联网）。
 * 同一张图跑多遍，谁认出的格子多用谁：
 *   1) 原图直接识别
 *   2) 用第一次结果里的表头/行标签框出表格区域，裁剪放大再识别（小字最关键的一招）
 *   3) 整图放大再识别
 * 坐标统一换算回原图像素，交给 OcrParser 排表。
 */
public class Ocr {

    /** OCR 用不到 alpha，RGB_565 让位图内存减半；2400 长边对 ML Kit 精度几乎无损 */
    static final int MAX_SIDE = 2400;

    /** 取消句柄：点「取消」时置 true，下一次轮次开始前就退出 */
    public static final class Token {
        volatile boolean cancelled;

        public void cancel() {
            cancelled = true;
        }

        public boolean isCancelled() {
            return cancelled;
        }
    }

    public static String recognize(Context ctx, Uri uri) throws Exception {
        return recognize(ctx, uri, null);
    }

    public static String recognize(Context ctx, Uri uri, Token token) throws Exception {
        Bitmap src = decode(ctx, uri);
        if (src == null) throw new Exception("图片打不开");

        TextRecognizer rec = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
        try {
            String best = null;
            int bestScore = -1;
            List<String> errors = new ArrayList<String>();

            try {
                if (token != null && token.isCancelled()) throw new Exception("已取消");
                String r1 = run(rec, src, 1f, 0, 0);
                best = r1;
                bestScore = score(r1);
            } catch (Exception e) {
                errors.add("原图 " + e.getMessage());
            }

            if (best != null) {
                try {
                    Rect roi = estimateTable(best, src.getWidth(), src.getHeight());
                    if (roi != null && roi.width() > 120 && roi.height() > 120) {
                        float f = pickScale(roi.width(), roi.height(), 2.6f);
                        if (token != null && token.isCancelled()) throw new Exception("已取消");
                        if (f > 1.05f) {
                            Bitmap crop = cropScale(src, roi, f);
                            if (crop != null) {
                                String r2 = run(rec, crop, 1f / f, roi.left, roi.top);
                                crop.recycle();
                                int s2 = score(r2);
                                if (s2 > bestScore) {
                                    best = r2;
                                    bestScore = s2;
                                }
                            }
                        }
                    }
                } catch (Exception e) {
                    errors.add("裁剪 " + e.getMessage());
                }
            }

            if (src.getWidth() < 2400) {
                try {
                    float f = pickScale(src.getWidth(), src.getHeight(), 1.8f);
                    if (token != null && token.isCancelled()) throw new Exception("已取消");
                    if (f > 1.05f) {
                        Bitmap up = Bitmap.createScaledBitmap(src,
                                (int) (src.getWidth() * f), (int) (src.getHeight() * f), true);
                        String r3 = run(rec, up, 1f / f, 0, 0);
                        up.recycle();
                        int s3 = score(r3);
                        if (s3 > bestScore) {
                            best = r3;
                            bestScore = s3;
                        }
                    }
                } catch (Exception e) {
                    errors.add("放大 " + e.getMessage());
                }
            }

            if (best == null) {
                StringBuilder sb = new StringBuilder("识别失败");
                for (String s : errors) sb.append(" / ").append(s);
                throw new Exception(sb.toString());
            }
            try {
                JSONObject o = new JSONObject(best);
                o.put("score", bestScore);
                return o.toString();
            } catch (Exception e) {
                return best;
            }
        } finally {
            try {
                rec.close();
            } catch (Exception ignored) {
            }
            if (!src.isRecycled()) src.recycle();
        }
    }

    /** 认出的有效格子数优先，排不成表就退回字符数 */
    static int score(String json) {
        if (json == null) return -1;
        try {
            OcrParser.Draft d = OcrParser.fromOcr(json);
            if (d != null && d.filled > 0) return 1000 + d.filled * 10 + d.subjectCount;
            return OcrParser.rawText(json).length();
        } catch (Exception e) {
            return 0;
        }
    }

    static float pickScale(int w, int h, float want) {
        float f = want;
        while (w * f > MAX_SIDE || h * f > MAX_SIDE) f *= 0.85f;
        return f;
    }

    /** 用识别结果里的表头与行标签估一个表格外框 */
    static Rect estimateTable(String json, int imgW, int imgH) {
        try {
            JSONObject o = new JSONObject(json);
            JSONArray blocks = o.optJSONArray("blocks");
            if (blocks == null) return null;
            List<int[]> dayBoxes = new ArrayList<int[]>();
            List<int[]> labelBoxes = new ArrayList<int[]>();
            List<int[]> allBoxes = new ArrayList<int[]>();
            for (int i = 0; i < blocks.length(); i++) {
                JSONObject b = blocks.optJSONObject(i);
                JSONArray lines = b == null ? null : b.optJSONArray("lines");
                if (lines == null) continue;
                for (int j = 0; j < lines.length(); j++) {
                    JSONObject l = lines.optJSONObject(j);
                    if (l == null) continue;
                    String t = l.optString("t", "").replaceAll("\\s+", "");
                    int x = l.optInt("x", 0), y = l.optInt("y", 0),
                            w = l.optInt("w", 0), h = l.optInt("h", 0);
                    if (w <= 0 || h <= 0) continue;
                    int[] box = new int[]{x, y, w, h};
                    allBoxes.add(box);
                    if (t.matches(".*(星期|周[一二三四五六日天]|礼拜).*")) dayBoxes.add(box);
                    else if (t.matches("^第?([一二三四五六七八九十]{1,2}|\\d{1,2})节?$")) labelBoxes.add(box);
                }
            }
            if (dayBoxes.isEmpty() && labelBoxes.isEmpty()) return null;

            int left = Integer.MAX_VALUE, top = Integer.MAX_VALUE,
                    right = Integer.MIN_VALUE, bottom = Integer.MIN_VALUE;
            for (int[] b : dayBoxes) {
                left = Math.min(left, b[0]);
                right = Math.max(right, b[0] + b[2]);
                top = Math.min(top, b[1]);
                bottom = Math.max(bottom, b[1] + b[3]);
            }
            int labTop = Integer.MAX_VALUE, labBottom = Integer.MIN_VALUE;
            for (int[] b : labelBoxes) {
                if (!dayBoxes.isEmpty() && b[1] < top - b[3]) continue;
                labTop = Math.min(labTop, b[1]);
                labBottom = Math.max(labBottom, b[1] + b[3]);
                left = Math.min(left, b[0]);
            }
            if (labTop != Integer.MAX_VALUE) bottom = Math.max(bottom, labBottom);
            else if (bottom == Integer.MIN_VALUE) bottom = top;

            if (right <= left || bottom <= top) {
                for (int[] b : allBoxes) {
                    if (b[1] + b[3] < top || b[1] > bottom) continue;
                    right = Math.max(right, b[0] + b[2]);
                }
            }
            if (right <= left || bottom <= top) return null;

            int padX = Math.max(20, (right - left) / 20);
            int padY = Math.max(20, (bottom - top) / 14);
            left = Math.max(0, left - padX);
            top = Math.max(0, top - padY * 2);
            right = Math.min(imgW, right + padX);
            bottom = Math.min(imgH, bottom + padY * 2);
            if (right <= left || bottom <= top) return null;
            return new Rect(left, top, right, bottom);
        } catch (Exception e) {
            return null;
        }
    }

    static Bitmap cropScale(Bitmap src, Rect roi, float f) {
        try {
            Rect r = new Rect(Math.max(0, roi.left), Math.max(0, roi.top),
                    Math.min(src.getWidth(), roi.right), Math.min(src.getHeight(), roi.bottom));
            if (r.width() <= 0 || r.height() <= 0) return null;
            Bitmap crop = Bitmap.createBitmap(src, r.left, r.top, r.width(), r.height());
            int w = (int) (crop.getWidth() * f), h = (int) (crop.getHeight() * f);
            if (w > MAX_SIDE) {
                float k = (float) MAX_SIDE / w;
                w = MAX_SIDE;
                h = (int) (h * k);
            }
            if (w < 40 || h < 40) {
                crop.recycle();
                return null;
            }
            Bitmap out = Bitmap.createScaledBitmap(crop, w, h, true);
            crop.recycle();
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    /** 识别一张位图，坐标换算回原图（scale 为位图相对原图缩放，offX/offY 为裁剪偏移） */
    static String run(TextRecognizer rec, Bitmap bmp, float scale, int offX, int offY) throws Exception {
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
                bo.put("x", map(r.left, scale, offX));
                bo.put("y", map(r.top, scale, offY));
                bo.put("w", Math.round(r.width() * scale));
                bo.put("h", Math.round(r.height() * scale));
            }
            JSONArray lines = new JSONArray();
            for (Text.Line ln : b.getLines()) {
                JSONObject lo = new JSONObject();
                lo.put("t", oneLine(ln.getText()));
                Rect lr = ln.getBoundingBox();
                if (lr != null) {
                    lo.put("x", map(lr.left, scale, offX));
                    lo.put("y", map(lr.top, scale, offY));
                    lo.put("w", Math.round(lr.width() * scale));
                    lo.put("h", Math.round(lr.height() * scale));
                    lo.put("cx", map(lr.centerX(), scale, offX));
                    lo.put("cy", map(lr.centerY(), scale, offY));
                }
                lines.put(lo);
            }
            bo.put("lines", lines);
            blocks.put(bo);
        }
        out.put("blocks", blocks);
        return out.toString();
    }

    static int map(int v, float scale, int off) {
        return Math.round(v * scale) + off;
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
        if (probe.outWidth <= 0) return null;

        int scale = 1;
        while (probe.outWidth / scale > MAX_SIDE || probe.outHeight / scale > MAX_SIDE) scale *= 2;

        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = scale;
        o.inPreferredConfig = Bitmap.Config.RGB_565;
        is = ctx.getContentResolver().openInputStream(uri);
        if (is == null) return null;
        Bitmap bmp = BitmapFactory.decodeStream(is, null, o);
        is.close();
        return bmp;
    }
}
