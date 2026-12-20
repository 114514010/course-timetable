package org.wyx.kcb;

import android.content.Context;
import android.graphics.Bitmap;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;

import org.json.JSONObject;
import org.tensorflow.lite.Interpreter;

import android.content.res.AssetFileDescriptor;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 单格 OCR（模块 B 的宿主容器）。
 *
 * 引擎优先级：
 *   1) assets/model.tflite 存在 → 自训模型（输入 [1,32,320,1] 灰度、白=1、等比补白；
 *      输出 [1,T,C]，CTC 贪心解码）
 *   2) 没有模型 → 退到 ML Kit 单格识别（标注 engine=mlkit，置信度固定偏低，走"待核"档）
 *
 * 模型三件套：model.tflite / charset.txt（首行 blank）/ model_meta.json
 */
public final class CellOcr {

    public static final int IN_H = 32, IN_W = 320;

    public static class Result {
        public String text = "";
        public float conf = 0f;
        public String engine = "";
        public String error = "";

        public boolean empty() {
            return text == null || text.trim().isEmpty();
        }
    }

    static Engine engine;
    static String loadError = "";
    /** 内置模型指纹，用于设置页自检；null=还没算过 */
    static String modelTag = null;

    public static String engineName() {
        return engine == null ? "none" : engine.name();
    }

    public static String loadError() {
        return loadError;
    }

    /** 内置模型指纹：读 assets/model.tflite 现算 SHA-256 前 4 字节，只算一次 */
    public static String modelTag() {
        return modelTag == null ? "未检测" : modelTag;
    }

    static void computeModelTag(Context c) {
        if (modelTag != null) return;
        try {
            InputStream in = c.getAssets().open("model.tflite");
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] b = new byte[8192];
            int n;
            long total = 0;
            while ((n = in.read(b)) > 0) {
                md.update(b, 0, n);
                total += n;
            }
            in.close();
            byte[] d = md.digest();
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 4; i++) {
                if (i > 0) sb.append(' ');
                sb.append(String.format("%02x", d[i]));
            }
            modelTag = "内置 " + (total / 1024) + " KB · " + sb;
        } catch (Throwable t) {
            modelTag = "未内置（走外挂通道）";
        }
    }

    static Context appCtx;

    public static synchronized void init(Context ctx) {
        if (ctx != null) appCtx = ctx.getApplicationContext();
        if (appCtx == null) return;
        ctx = appCtx;
        computeModelTag(appCtx);
        if (engine != null) return;
        try {
            engine = new TfliteEngine(ctx.getApplicationContext());
        } catch (Throwable t) {
            loadError = t.getClass().getSimpleName() + ": " + t.getMessage();
            engine = new MlkitEngine(ctx.getApplicationContext());
        }
    }

    public static Result recognize(Bitmap cell) {
        // 懒初始化兜底：谁先调用谁负责把引擎拉起来，避免调用方顺序依赖
        if (engine == null && appCtx != null) init(appCtx);
        if (engine == null) {
            Result r = new Result();
            r.error = "引擎未初始化";
            return r;
        }
        try {
            return engine.run(cell);
        } catch (Throwable t) {
            Result r = new Result();
            r.error = t.getClass().getSimpleName() + ": " + t.getMessage();
            r.engine = engine.name();
            return r;
        }
    }

    interface Engine {
        Result run(Bitmap cell);

        String name();
    }

    /* ============ 自训模型（TFLite + CTC） ============ */

    static final class TfliteEngine implements Engine {
        Interpreter itp;
        List<String> charset = new ArrayList<String>();
        int T = 80, C = 0;
        boolean inInt8 = false, outInt8 = false;
        boolean outRank3 = true;
        boolean logits = true;


        TfliteEngine(Context ctx) throws Exception {
            Interpreter.Options opt = new Interpreter.Options();
            opt.setNumThreads(Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors())));

            // .tflite 在 assets 里必须是不压缩的（build.sh 已加 -0 tflite），才能走 openFd 内存映射
            boolean mapped = false;
            try {
                AssetFileDescriptor afd = ctx.getAssets().openFd("model.tflite");
                FileInputStream fis = afd.createInputStream();
                FileChannel ch = fis.getChannel();
                java.nio.MappedByteBuffer mb = ch.map(FileChannel.MapMode.READ_ONLY,
                        afd.getStartOffset(), afd.getDeclaredLength());
                itp = new Interpreter(mb, opt);
                mapped = true;
            } catch (Throwable ignored) {
                mapped = false;
            }
            if (!mapped) {
                byte[] model = readAsset(ctx, "model.tflite");
                if (model == null || model.length < 1024) throw new Exception("未找到 assets/model.tflite");
                ByteBuffer buf = ByteBuffer.allocateDirect(model.length).order(ByteOrder.nativeOrder());
                buf.put(model);
                buf.rewind();
                itp = new Interpreter(buf, opt);
            }

            byte[] cs = readAsset(ctx, "charset.txt");
            if (cs != null) {
                String str = new String(cs, "UTF-8");
                for (String line : str.split("\r?\n")) charset.add(line);
            }
            byte[] meta = readAsset(ctx, "model_meta.json");
            if (meta != null) {
                try {
                    JSONObject o = new JSONObject(new String(meta, "UTF-8"));
                    T = o.optInt("T", T);
                    C = o.optInt("charset_size", charset.size());
                    logits = "logits".equalsIgnoreCase(o.optString("output_type", "logits"));
                } catch (Exception ignored) {
                }
            }
            if (C <= 0) C = charset.size();
            if (C <= 1) throw new Exception("charset 为空，模型无法解码");
            int[] shape = itp.getInputTensor(0).shape();
            int[] oshape = itp.getOutputTensor(0).shape();
            // 训练导出的模型输出是 [1,T,C]（3 维），也兼容 [1,T,C,1]；两者容器不能混用
            outRank3 = oshape.length == 3;
            // 帧数也以模型为准：meta 里写死 80，模型若换版 T 变了会直接崩
            if (oshape.length >= 2 && oshape[1] > 0) T = oshape[1];
            // 3 维 [1,T,C] 取末维；4 维 [1,T,C,1] 必须取倒数第二维，末维是通道(=1)
            if (oshape.length >= 2) {
                int last = oshape.length == 3 ? oshape[2] : oshape[oshape.length - 2];
                if (last > 1) C = last;
            }
            inInt8 = itp.getInputTensor(0).dataType() == org.tensorflow.lite.DataType.INT8;
            outInt8 = itp.getOutputTensor(0).dataType() == org.tensorflow.lite.DataType.INT8;
            if (shape.length != 4 || shape[1] != IN_H || shape[2] != IN_W) {
                throw new Exception("模型输入形状不符：" + java.util.Arrays.toString(shape));
            }
        }

        @Override
        public String name() {
            return "tflite";
        }

        @Override
        public Result run(Bitmap cell) {
            float[] in = preprocess(cell);
            if (inInt8) {
                // 输入是 int8 时按对称量化映射（scale=1/255, zp=0 等价于 (x-0.5)*255），
                // 直接填进 q。旧代码把值写进一个从未被读取的 ByteBuffer，等于喂了全零。
                byte[][][][] q = new byte[1][IN_H][IN_W][1];
                for (int y = 0; y < IN_H; y++) {
                    for (int x = 0; x < IN_W; x++) {
                        q[0][y][x][0] = (byte) Math.round((in[y * IN_W + x] - 0.5f) * 255f);
                    }
                }
                if (outInt8) {
                    int CCC = Math.max(C, 2);
                    byte[][][] o3 = outRank3 ? new byte[1][T][CCC] : null;
                    byte[][][][] o = outRank3 ? null : new byte[1][T][CCC][1];
                    itp.run(q, outRank3 ? (Object) o3 : (Object) o);
                    float scale = 1f;
                    int zp = 0;
                    try {
                        org.tensorflow.lite.Tensor t = itp.getOutputTensor(0);
                        scale = t.quantizationParams().getScale();
                        zp = t.quantizationParams().getZeroPoint();
                    } catch (Throwable ignored) {
                    }
                    float[][] m = new float[T][CCC];
                    for (int i = 0; i < T; i++)
                        for (int c = 0; c < CCC; c++)
                            m[i][c] = ((outRank3 ? o3[0][i][c] : o[0][i][c][0]) - zp) * scale;
                    return decode(m);
                } else {
                    int CCC = Math.max(C, 2);
                    float[][][] o3 = outRank3 ? new float[1][T][CCC] : null;
                    float[][][][] o = outRank3 ? null : new float[1][T][CCC][1];
                    itp.run(q, outRank3 ? (Object) o3 : (Object) o);
                    float[][] m = new float[T][CCC];
                    for (int i = 0; i < T; i++)
                        for (int c = 0; c < CCC; c++) m[i][c] = outRank3 ? o3[0][i][c] : o[0][i][c][0];
                    return decode(m);
                }
            } else {
                float[][][][] inb = new float[1][IN_H][IN_W][1];
                for (int y = 0; y < IN_H; y++) {
                    for (int x = 0; x < IN_W; x++) inb[0][y][x][0] = in[y * IN_W + x];
                }
                int CCC = Math.max(C, 2);
                float[][][] o3 = outRank3 ? new float[1][T][CCC] : null;
                float[][][][] o = outRank3 ? null : new float[1][T][CCC][1];
                itp.run(inb, outRank3 ? (Object) o3 : (Object) o);
                float[][] m = new float[T][CCC];
                for (int i = 0; i < T; i++)
                    for (int c = 0; c < CCC; c++) m[i][c] = outRank3 ? o3[0][i][c] : o[0][i][c][0];
                return decode(m);
            }
        }

        /** CTC 贪心：逐帧 argmax → 去重 → 去 blank(0)。入参可能是 logits，先软最大化。 */
        Result decode(float[][] probs) {
            if (logits) {
                for (int t = 0; t < probs.length; t++) {
                    float[] p = probs[t];
                    float mx = -Float.MAX_VALUE;
                    for (float v : p) if (v > mx) mx = v;
                    double sum = 0;
                    for (int c = 0; c < p.length; c++) {
                        p[c] = (float) Math.exp(p[c] - mx);
                        sum += p[c];
                    }
                    if (sum > 0) for (int c = 0; c < p.length; c++) p[c] /= (float) sum;
                }
            }
            Result r = new Result();
            r.engine = "tflite";
            StringBuilder sb = new StringBuilder();
            double logSum = 0;
            int nChar = 0;
            int prev = -1;
            for (int t = 0; t < probs.length; t++) {
                float[] p = probs[t];
                int best = 0;
                float bp = -Float.MAX_VALUE;
                for (int c = 0; c < p.length; c++) {
                    if (p[c] > bp) {
                        bp = p[c];
                        best = c;
                    }
                }
                if (best == prev) {
                    // 同一字符多帧，取最大概率（提升置信度稳定性）
                    continue;
                }
                prev = best;
                if (best == 0) continue;
                String ch = (best < charset.size()) ? charset.get(best) : "";
                if (ch == null) ch = "";
                sb.append(ch);
                logSum += Math.log(Math.max(1e-6, Math.min(1f, bp)));
                nChar++;
            }
            r.text = sb.toString().trim();
            r.conf = nChar == 0 ? 1.0f : (float) Math.exp(logSum / nChar);
            return r;
        }

        /** 灰度、按高度缩到 32、等比、左对齐补白（1.0），严禁拉伸 */
        float[] preprocess(Bitmap cell) {
            int cw = cell.getWidth(), chh = cell.getHeight();
            float sc = (float) IN_H / Math.max(1, chh);
            int nw = Math.min(IN_W, Math.max(1, Math.round(cw * sc)));
            Bitmap small = Bitmap.createScaledBitmap(cell, nw, IN_H, true);
            int[] px = new int[nw * IN_H];
            small.getPixels(px, 0, nw, 0, 0, nw, IN_H);
            if (small != cell) small.recycle();
            float[] out = new float[IN_H * IN_W];
            java.util.Arrays.fill(out, 1.0f);
            for (int y = 0; y < IN_H; y++) {
                for (int x = 0; x < nw; x++) {
                    int c = px[y * nw + x];
                    int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
                    out[y * IN_W + x] = (0.299f * r + 0.587f * g + 0.114f * b) / 255f;
                }
            }
            return out;
        }
    }

    /* ============ 兜底：ML Kit 单格 ============ */

    static final class MlkitEngine implements Engine {
        TextRecognizer rec;

        MlkitEngine(Context ctx) {
            rec = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
        }

        @Override
        public String name() {
            return "mlkit";
        }

        @Override
        public Result run(Bitmap cell) {
            Result r = new Result();
            r.engine = "mlkit";
            Bitmap up = null;
            try {
                int scale = 2;
                up = Bitmap.createScaledBitmap(cell, cell.getWidth() * scale,
                        cell.getHeight() * scale, true);
                Text t = Tasks.await(rec.process(InputImage.fromBitmap(up, 0)), 8, TimeUnit.SECONDS);
                StringBuilder sb = new StringBuilder();
                for (Text.TextBlock b : t.getTextBlocks()) {
                    for (Text.Line line : b.getLines()) {
                        sb.append(line.getText());
                    }
                }
                r.text = sb.toString().replaceAll("\\s+", "").trim();
                // ML Kit 置信度口径与自训模型不同，统一压低到"待核"档
                r.conf = r.text.isEmpty() ? 0.95f : 0.62f;
            } catch (Throwable e) {
                r.error = e.getClass().getSimpleName();
            } finally {
                // 超时/异常路径原来不回收，一格漏几 MB，35 格足以把兜底路径拖进 OOM
                if (up != null && !up.isRecycled()) up.recycle();
            }
            return r;
        }

        void release() {
            try {
                if (rec != null) rec.close();
            } catch (Throwable ignored) {
            }
        }
    }

    static byte[] readAsset(Context ctx, String name) {
        try {
            InputStream in = ctx.getAssets().open(name);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) bo.write(b, 0, n);
            in.close();
            return bo.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }
}
