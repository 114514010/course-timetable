package org.wyx.kcb;

import android.graphics.Bitmap;
import android.graphics.Color;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 切格 v2.1 的 Java 移植（对应 PIPELINE-SPEC v1.1 的模块 A）。
 *
 * 输出**物理网格**：含表头行与节次列，语义剥离交给上层（layout.headerRows / labelCols）。
 *
 * 流程：灰度 → 自适应二值化 → 长线段连通域直接量倾斜角（PCA，不做旋转搜索）
 *      → 旋正 → 横竖长线形态学开运算 → 线聚类 + 等距栅格补漏
 *      → 上下补带（表头）/ 去底部空带 → 逐格内缩裁切 → 统一 400×128
 */
public final class GridCut {

    public static final int CELL_W = 400, CELL_H = 128;
    static final int WORK_MAX = 1400;     // 分析用最大边
    static final int BLOCK = 31, C_CONST = 15;
    static final float BAND_INK = 0.012f, BAND_EMPTY = 0.010f;

    public static class Cell {
        public int r, c;
        public int[] quad = new int[8];   // 原图坐标 x1,y1,x2,y1,x2,y2,x1,y2
        public float ink;
        public Bitmap img;                // 400×128 灰度
        public String text = "";
        public float conf = -1f;
        public String engine = "";
    }

    public static class Grid {
        public String status = "ok";

        void warn(String s) {
            if (!warnings.contains(s)) warnings.add(s);
        }
        public int hLines = 0, vLines = 0;
        public final List<String> warnings = new ArrayList<String>();
        public int rows, cols;
        public int headerRows = 1, labelCols = 1;
        public int w, h;
        public float skew;
        public long ms;
        public final List<Cell> cells = new ArrayList<Cell>();
        public int[] rowBounds, colBounds;
        /** 1-based；true = 这条横带是空白分隔带（午休/课间那种），不识别、不写入 */
        public boolean[] skipRow;

        /** 实际数据行数（不含表头行与空带），渲染与写入都按它对齐 */
        public int dataRows() {
            int n = 0;
            for (int r = 2; r <= rows; r++) if (skipRow == null || !skipRow[r]) n++;
            return n;
        }

        /** 第 k 个数据行（0 起）对应的网格行号，跳过表头与空带 */
        public int dataRowAt(int k) {
            int i = 0;
            for (int r = 2; r <= rows; r++) {
                if (skipRow != null && skipRow[r]) continue;
                if (i == k) return r;
                i++;
            }
            return -1;
        }

        public boolean ok() {
            return "ok".equals(status) || "manual".equals(status);
        }
    }

    /* ===================== 对外入口 ===================== */

    /** 表格感：弯/糊的课表抽不出长直线，但总有若干整行或整列墨迹很重。
     *  用它区分"这是张课表但没切出来"（need_retake）与"压根没课表"（error）。 */
    private static boolean looksLikeTable(boolean[] ink, int w, int h) {
        int rows = 0, cols = 0;
        for (int y = 0; y < h; y++) {
            int base = y * w, c = 0;
            for (int x = 0; x < w; x++) if (ink[base + x]) c++;
            if (c > w * 0.35f) rows++;
        }
        if (rows >= 4) return true;
        for (int x = 0; x < w; x++) {
            int c = 0;
            for (int y = 0; y < h; y++) if (ink[y * w + x]) c++;
            if (c > h * 0.35f) cols++;
        }
        return cols >= 4;
    }

    public static Grid cut(Bitmap src) {
        long t0 = System.currentTimeMillis();
        Grid g = new Grid();
        g.w = src.getWidth();
        g.h = src.getHeight();

        // 1) 缩放到分析尺寸
        float s = 1f;
        int maxSide = Math.max(g.w, g.h);
        if (maxSide > WORK_MAX) s = (float) WORK_MAX / maxSide;
        int w = Math.max(1, Math.round(g.w * s)), h = Math.max(1, Math.round(g.h * s));
        Bitmap small = (s < 1f) ? Bitmap.createScaledBitmap(src, w, h, true) : src;
        int[] px = new int[w * h];
        small.getPixels(px, 0, w, 0, 0, w, h);
        int[] gray = new int[w * h];
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            int r = (c >> 16) & 0xFF, gg = (c >> 8) & 0xFF, b = c & 0xFF;
            gray[i] = (299 * r + 587 * gg + 114 * b) / 1000;
        }
        if (small != src) small.recycle();

        // 2) 倾斜角：从长线段连通域直接量
        boolean[] ink = adaptive(gray, w, h);
        float skewDeg = measureSkew(ink, w, h);
        g.skew = skewDeg;

        // 3) 旋正
        int[] rot = rotate(gray, w, h, skewDeg);
        boolean[] rink = adaptive(rot, w, h);
        long[] integ = integral(rink, w, h);

        int kh = Math.max(9, w / 10), kv = Math.max(9, h / 15);
        boolean[] hor = openH(rink, w, h, kh);
        // 竖线先水平膨胀 5px 再开运算：实拍照片有透视，竖线斜个一两度，
        // 1px 宽的严格垂直核就整条抽不出来（实测一张手机照片只抽出 2 条竖线 → 直接判"切不出来"）
        boolean[] ver = openV(dilateH(rink, w, h, 5), w, h, kv);

        List<Integer> hl = cluster(lineCenters(hor, w, h, true, 0.30f), 14);
        // 竖线保留每段的上下端：同一条物理线在照片上半和下半可能差 20~30px（透视），
        // 用整表平均位置会让上半把线切进格内、下半把字切掉
        int vtol = Math.max(14, Math.round(w * 0.021f));
        List<int[]> vraw = lineSegs(ver, w, h, false, 0.15f);
        List<int[]> vseg = clusterSeg(vraw, vtol);
        List<Integer> vl = new ArrayList<Integer>();
        for (int[] q : vseg) vl.add(q[0]);

        // 4) 行栅格
        int[] rowB = rowLattice(hl, w, h, integ);
        // 5) 列
        int[] colB = columnBounds(vl, w, h);

        g.hLines = hl.size();
        g.vLines = vl.size();
        if (rowB.length < 3 || colB.length < 3) {
            // 找到线但栅格不自洽 → 让用户重拍；一条线都没有 → 根本没课表
            if (hl.size() >= 3 || vl.size() >= 3) {
                g.status = "need_retake";
                g.warn("TOO_WARPED");
                if (hl.size() < 3) g.warn("LINES_MISSING_H");
                if (vl.size() < 3) g.warn("LINES_MISSING_V");
            } else if (looksLikeTable(ink, w, h)) {
                // 有线感但抽不出直栅格：十有八九是弯纸/透视，让用户重拍，别报"没找到课表"
                g.status = "need_retake";
                g.warn("TOO_WARPED");
            } else {
                g.status = "error";
                g.warn("NO_TABLE");
            }
            g.ms = System.currentTimeMillis() - t0;
            return g;
        }
        g.rowBounds = rowB;
        g.colBounds = colB;
        g.rows = rowB.length - 1;
        g.cols = colB.length - 1;

        // 空白分隔带（真实课表里"午休"那段常是一条没有字的窄带）标记出来：
        // 它独立成带时字不会被压扁，识别率最高；但绝不能当数据行写进课表
        g.skipRow = new boolean[g.rows + 1];
        {
            int[] dhs = new int[g.rows];
            for (int ri = 0; ri < g.rows; ri++) dhs[ri] = rowB[ri + 1] - rowB[ri];
            int[] sorted = dhs.clone();
            java.util.Arrays.sort(sorted);
            int medH = sorted[sorted.length / 2];
            float sum = 0;
            int n = 0;
            for (int ri = 1; ri <= g.rows; ri++) {
                sum += rectInk(integ, w, h, colB[1], rowB[ri - 1], colB[g.cols], rowB[ri]);
                n++;
            }
            float avg = n > 0 ? sum / n : 0f;
            for (int ri = 2; ri <= g.rows; ri++) {
                int hh = rowB[ri] - rowB[ri - 1];
                float v = rectInk(integ, w, h, colB[1], rowB[ri - 1], colB[g.cols], rowB[ri]);
                // 高度不到正常行 62%，或墨量不到平均行 1/3 → 空白分隔带。
                // 只看墨量不行：空带里竖线照样穿过去，ink 跟正常行差不多。
                if (hh < medH * 0.62f || (avg > 0 && v < avg * 0.34f)) {
                    g.skipRow[ri] = true;
                    g.warn("SKIP_EMPTY_ROW");
                }
            }
        }

        // 6) 列宽严重不均 → 溢出格
        float medW = medianDiff(colB);
        float minW = Float.MAX_VALUE;
        for (int i = 1; i < colB.length; i++) minW = Math.min(minW, colB[i] - colB[i - 1]);
        if (minW < medW * 0.35f) {
            g.warn("OVERFLOW_CELL");
            g.status = "manual";
        }
        if (Math.abs(skewDeg) > 15f) {
            g.warn("LOW_CONTRAST");
            g.status = "need_retake";
        }

        // 7) 逐格裁切：列边界按行取（见 xAt），贴着线内侧切而不是按格宽百分比内缩
        for (int ri = 0; ri + 1 < rowB.length; ri++) {
            int y1 = rowB[ri], y2 = rowB[ri + 1];
            int ymid = (y1 + y2) / 2;
            int py = Math.round((y2 - y1) * 0.06f);
            int[] rx = new int[colB.length];
            int[] rt = new int[colB.length];
            for (int i = 0; i < colB.length; i++) {
                int[] q = xAt(vraw, colB[i], ymid, w);
                rx[i] = q[0];
                rt[i] = q[1];
            }
            for (int ci = 0; ci + 1 < colB.length; ci++) {
                int cwv = rx[ci + 1] - rx[ci];
                int padL = Math.max(Math.round(cwv * 0.06f), rt[ci] == 0 ? 0 : Math.min(8, rt[ci] / 2 + 1));
                int padR = Math.max(Math.round(cwv * 0.06f), rt[ci + 1] == 0 ? 0 : Math.min(8, rt[ci + 1] / 2 + 1));
                int ax1 = rx[ci] + padL, ax2 = rx[ci + 1] - padR;
                int ay1 = y1 + py, ay2 = y2 - py;
                if (ax2 - ax1 < 8 || ay2 - ay1 < 8) continue;

                Cell cell = new Cell();
                cell.r = ri + 1;
                cell.c = ci + 1;
                cell.ink = rectInk(integ, w, h, ax1, ay1, ax2, ay2);
                cell.img = cropResize(rot, w, h, ax1, ay1, ax2, ay2);
                // 原始图坐标（反旋 + 反缩放）
                int[] q = untransform(ax1, ay1, ax2, ay2, w, h, skewDeg, 1f / s);
                System.arraycopy(q, 0, cell.quad, 0, 8);
                g.cells.add(cell);
            }
        }
        g.ms = System.currentTimeMillis() - t0;
        return g;
    }

    /* ===================== 二值化 / 积分图 ===================== */

    static boolean[] adaptive(int[] gray, int w, int h) {
        long[] ii = new long[(w + 1) * (h + 1)];
        for (int y = 0; y < h; y++) {
            long rowSum = 0;
            for (int x = 0; x < w; x++) {
                rowSum += gray[y * w + x];
                ii[(y + 1) * (w + 1) + (x + 1)] = ii[y * (w + 1) + (x + 1)] + rowSum;
            }
        }
        boolean[] out = new boolean[w * h];
        int r = BLOCK / 2;
        for (int y = 0; y < h; y++) {
            int y0 = Math.max(0, y - r), y1 = Math.min(h, y + r + 1);
            for (int x = 0; x < w; x++) {
                int x0 = Math.max(0, x - r), x1 = Math.min(w, x + r + 1);
                long sum = ii[y1 * (w + 1) + x1] - ii[y0 * (w + 1) + x1]
                        - ii[y1 * (w + 1) + x0] + ii[y0 * (w + 1) + x0];
                int cnt = (y1 - y0) * (x1 - x0);
                int mean = (int) (sum / Math.max(1, cnt));
                out[y * w + x] = gray[y * w + x] < mean - C_CONST;
            }
        }
        return out;
    }

    static long[] integral(boolean[] ink, int w, int h) {
        long[] ii = new long[(w + 1) * (h + 1)];
        for (int y = 0; y < h; y++) {
            long rowSum = 0;
            for (int x = 0; x < w; x++) {
                if (ink[y * w + x]) rowSum++;
                ii[(y + 1) * (w + 1) + (x + 1)] = ii[y * (w + 1) + (x + 1)] + rowSum;
            }
        }
        return ii;
    }

    static float rectInk(long[] ii, int w, int h, int x1, int y1, int x2, int y2) {
        x1 = Math.max(0, x1); y1 = Math.max(0, y1);
        x2 = Math.min(w, x2); y2 = Math.min(h, y2);
        if (x2 <= x1 || y2 <= y1) return 0f;
        long s = ii[y2 * (w + 1) + x2] - ii[y1 * (w + 1) + x2]
                - ii[y2 * (w + 1) + x1] + ii[y1 * (w + 1) + x1];
        return (float) s / ((x2 - x1) * (y2 - y1));
    }

    /* ===================== 倾斜角 ===================== */

    /** 长线段连通域做 PCA，取角度中位数；不做角度遍历搜索。 */
    static float measureSkew(boolean[] ink, int w, int h) {
        boolean[] big = dilate(ink, w, h, 2);
        int[] lab = new int[w * h];
        Arrays.fill(lab, -1);
        int[] stack = new int[w * h];
        List<Float> angles = new ArrayList<Float>();
        int minLen = (int) (w * 0.25f);
        for (int i = 0; i < w * h; i++) {
            if (!big[i] || lab[i] >= 0) continue;
            int sp = 0;
            stack[sp++] = i;
            lab[i] = i;
            int n = 0;
            double sx = 0, sy = 0, sxx = 0, sxy = 0, syy = 0;
            int minX = w, maxX = 0, minY = h, maxY = 0;
            while (sp > 0) {
                int p = stack[--sp];
                int x = p % w, y = p / w;
                n++;
                sx += x; sy += y; sxx += (double) x * x; sxy += (double) x * y; syy += (double) y * y;
                if (x < minX) minX = x;
                if (x > maxX) maxX = x;
                if (y < minY) minY = y;
                if (y > maxY) maxY = y;
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int nx = x + dx, ny = y + dy;
                        if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                        int q = ny * w + nx;
                        if (big[q] && lab[q] < 0) {
                            lab[q] = i;
                            stack[sp++] = q;
                        }
                    }
                }
            }
            int bw = maxX - minX + 1, bh = maxY - minY + 1;
            if (n < minLen || bw < minLen || bh > 90 || bh > bw) continue;
            double mx = sx / n, my = sy / n;
            double cxx = sxx / n - mx * mx, cyy = syy / n - my * my, cxy = sxy / n - mx * my;
            if (Math.abs(cxx) < 1e-6) continue;
            double slope;
            // 主轴角度：cov 矩阵特征向量
            double theta = 0.5 * Math.atan2(2 * cxy, cxx - cyy);
            slope = Math.tan(theta);
            double deg = Math.toDegrees(Math.atan(slope));
            if (Math.abs(deg) < 8) angles.add((float) deg);
        }
        if (angles.isEmpty()) return 0f;
        float[] arr = new float[angles.size()];
        for (int i = 0; i < arr.length; i++) arr[i] = angles.get(i);
        Arrays.sort(arr);
        return arr[arr.length / 2];
    }

    static boolean[] dilate(boolean[] ink, int w, int h, int r) {
        long[] ii = integral(ink, w, h);
        boolean[] out = new boolean[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int x0 = Math.max(0, x - r), x1 = Math.min(w, x + r + 1);
                int y0 = Math.max(0, y - r), y1 = Math.min(h, y + r + 1);
                long s = ii[y1 * (w + 1) + x1] - ii[y0 * (w + 1) + x1]
                        - ii[y1 * (w + 1) + x0] + ii[y0 * (w + 1) + x0];
                out[y * w + x] = s > 0;
            }
        }
        return out;
    }

    static int[] rotate(int[] gray, int w, int h, float deg) {
        if (Math.abs(deg) < 0.15f) return gray.clone();
        double a = Math.toRadians(-deg), ca = Math.cos(a), sa = Math.sin(a);
        double cx = w / 2.0, cy = h / 2.0;
        int[] out = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double dx = x - cx, dy = y - cy;
                double sx = ca * dx - sa * dy + cx;
                double sy = sa * dx + ca * dy + cy;
                out[y * w + x] = bilinear(gray, w, h, sx, sy);
            }
        }
        return out;
    }

    static int bilinear(int[] g, int w, int h, double x, double y) {
        if (x < 0 || y < 0 || x > w - 1 || y > h - 1) return 255;
        int x0 = (int) x, y0 = (int) y;
        int x1 = Math.min(w - 1, x0 + 1), y1 = Math.min(h - 1, y0 + 1);
        double fx = x - x0, fy = y - y0;
        double v = g[y0 * w + x0] * (1 - fx) * (1 - fy) + g[y0 * w + x1] * fx * (1 - fy)
                + g[y1 * w + x0] * (1 - fx) * fy + g[y1 * w + x1] * fx * fy;
        return (int) Math.max(0, Math.min(255, v));
    }

    /** 工作坐标 → 原图坐标（反旋 + 反缩放），返回四个角 x1,y1,x2,y1,x2,y2,x1,y2 的 bbox */
    static int[] untransform(int ax1, int ay1, int ax2, int ay2, int w, int h, float deg, float invScale) {
        double a = Math.toRadians(deg), ca = Math.cos(a), sa = Math.sin(a);
        double cx = w / 2.0, cy = h / 2.0;
        int[] xs = {ax1, ax2, ax2, ax1}, ys = {ay1, ay1, ay2, ay2};
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, maxX = 0, maxY = 0;
        for (int i = 0; i < 4; i++) {
            double dx = xs[i] - cx, dy = ys[i] - cy;
            double ox = (ca * dx - sa * dy + cx) * invScale;
            double oy = (sa * dx + ca * dy + cy) * invScale;
            minX = (int) Math.min(minX, ox);
            maxX = (int) Math.max(maxX, ox);
            minY = (int) Math.min(minY, oy);
            maxY = (int) Math.max(maxY, oy);
        }
        return new int[]{minX, minY, maxX, minY, maxX, maxY, minX, maxY};
    }

    /* ===================== 形态学 / 线检测 ===================== */

    static boolean[] openH(boolean[] ink, int w, int h, int k) {
        long[] ii = integral(ink, w, h);
        boolean[] er = new boolean[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x + k <= w; x++) {
                long s = ii[(y + 1) * (w + 1) + (x + k)] - ii[y * (w + 1) + (x + k)]
                        - ii[(y + 1) * (w + 1) + x] + ii[y * (w + 1) + x];
                if (s == k) er[y * w + x + k / 2] = true;
            }
        }
        return dilateH(er, w, h, k);
    }

    static boolean[] openV(boolean[] ink, int w, int h, int k) {
        long[] ii = integral(ink, w, h);
        boolean[] er = new boolean[w * h];
        for (int x = 0; x < w; x++) {
            for (int y = 0; y + k <= h; y++) {
                long s = ii[(y + k) * (w + 1) + (x + 1)] - ii[y * (w + 1) + (x + 1)]
                        - ii[(y + k) * (w + 1) + x] + ii[y * (w + 1) + x];
                if (s == k) er[(y + k / 2) * w + x] = true;
            }
        }
        return dilateV(er, w, h, k);
    }

    static boolean[] dilateH(boolean[] m, int w, int h, int k) {
        int[] pref = new int[w + 1];
        boolean[] out = new boolean[w * h];
        for (int y = 0; y < h; y++) {
            pref[0] = 0;
            for (int x = 0; x < w; x++) pref[x + 1] = pref[x] + (m[y * w + x] ? 1 : 0);
            for (int x = 0; x < w; x++) {
                int a = Math.max(0, x - k / 2), b = Math.min(w, x + k / 2 + 1);
                out[y * w + x] = (pref[b] - pref[a]) > 0;
            }
        }
        return out;
    }

    static boolean[] dilateV(boolean[] m, int w, int h, int k) {
        boolean[] out = new boolean[w * h];
        for (int x = 0; x < w; x++) {
            int[] pref = new int[h + 1];
            for (int y = 0; y < h; y++) pref[y + 1] = pref[y] + (m[y * w + x] ? 1 : 0);
            for (int y = 0; y < h; y++) {
                int a = Math.max(0, y - k / 2), b = Math.min(h, y + k / 2 + 1);
                out[y * w + x] = (pref[b] - pref[a]) > 0;
            }
        }
        return out;
    }

    /** 线中心：连通域外接框宽度>ratio*w（横线）或高度>ratio*h（竖线） */
    static List<Integer> lineCenters(boolean[] m, int w, int h, boolean horizontal, float ratio) {
        List<Integer> out = new ArrayList<Integer>();
        int[] lab = new int[w * h];
        Arrays.fill(lab, -1);
        int[] stack = new int[w * h];
        for (int i = 0; i < w * h; i++) {
            if (!m[i] || lab[i] >= 0) continue;
            int sp = 0;
            stack[sp++] = i;
            lab[i] = 1;
            int minX = w, maxX = 0, minY = h, maxY = 0;
            while (sp > 0) {
                int p = stack[--sp];
                int x = p % w, y = p / w;
                if (x < minX) minX = x;
                if (x > maxX) maxX = x;
                if (y < minY) minY = y;
                if (y > maxY) maxY = y;
                int[] nb = {p - 1, p + 1, p - w, p + w};
                for (int q : nb) {
                    if (q < 0 || q >= w * h) continue;
                    if (Math.abs((q % w) - x) > 1) continue;
                    if (m[q] && lab[q] < 0) {
                        lab[q] = 1;
                        stack[sp++] = q;
                    }
                }
            }
            int bw = maxX - minX + 1, bh = maxY - minY + 1;
            if (horizontal) {
                if (bw > w * ratio && bh < Math.max(60, h * 0.05f)) out.add((minY + maxY) / 2);
            } else {
                if (bh > h * ratio && bw < Math.max(60, w * 0.05f)) out.add((minX + maxX) / 2);
            }
        }
        return out;
    }

    /** 线段：{中心, 上端, 下端, 线宽} */
    static List<int[]> lineSegs(boolean[] m, int w, int h, boolean horizontal, float ratio) {
        List<int[]> out = new ArrayList<int[]>();
        int[] lab = new int[w * h];
        Arrays.fill(lab, -1);
        int[] stack = new int[w * h];
        for (int i = 0; i < w * h; i++) {
            if (!m[i] || lab[i] >= 0) continue;
            int sp = 0;
            stack[sp++] = i;
            lab[i] = 1;
            int minX = w, maxX = 0, minY = h, maxY = 0;
            while (sp > 0) {
                int p = stack[--sp];
                int x = p % w, y = p / w;
                if (x < minX) minX = x;
                if (x > maxX) maxX = x;
                if (y < minY) minY = y;
                if (y > maxY) maxY = y;
                int[] nb = {p - 1, p + 1, p - w, p + w};
                for (int q : nb) {
                    if (q < 0 || q >= w * h) continue;
                    if (Math.abs((q % w) - x) > 1) continue;
                    if (m[q] && lab[q] < 0) {
                        lab[q] = 1;
                        stack[sp++] = q;
                    }
                }
            }
            int bw = maxX - minX + 1, bh = maxY - minY + 1;
            if (horizontal) {
                if (bw > w * ratio && bh < Math.max(60, h * 0.05f))
                    out.add(new int[]{(minX + maxX) / 2, minY, maxY, bh});
            } else {
                if (bh > h * ratio && bw < Math.max(60, w * 0.05f))
                    out.add(new int[]{(minX + maxX) / 2, minY, maxY, bw});
            }
        }
        return out;
    }

    static List<int[]> clusterSeg(List<int[]> segs, int tol) {
        List<int[]> s = new ArrayList<int[]>(segs);
        java.util.Collections.sort(s, new java.util.Comparator<int[]>() {
            public int compare(int[] a, int[] b) { return a[0] - b[0]; }
        });
        List<int[]> out = new ArrayList<int[]>();
        int sum = 0, n = 0, last = Integer.MIN_VALUE, y1 = 0, y2 = 0, tsum = 0;
        for (int[] q : s) {
            if (n > 0 && q[0] - last > tol) {
                out.add(new int[]{sum / n, y1, y2, Math.max(1, tsum / n)});
                sum = 0; n = 0; y1 = 0; y2 = 0; tsum = 0;
            }
            if (n == 0) { y1 = q[1]; y2 = q[2]; }
            else { y1 = Math.min(y1, q[1]); y2 = Math.max(y2, q[2]); }
            sum += q[0]; tsum += q[3]; n++;
            last = q[0];
        }
        if (n > 0) out.add(new int[]{sum / n, y1, y2, Math.max(1, tsum / n)});
        return out;
    }

    static final int X_SNAP = 36;

    /**
     * 取某条列边界在 y 这一行的真实位置 {x, 线宽}。
     * 只有这条边界确实上下漂移（同一条物理线在照片上下半差很多）时才用行内位置；
     * 线的各段 x 范围 ≤ 10px 就是直的，直接返回全局位置（thick=0），行为与老逻辑完全一致。
     */
    static int[] xAt(List<int[]> segs, int bx, int y, int w) {
        int lo = Integer.MAX_VALUE, hi = 0, near = 0;
        for (int[] q : segs) {
            if (Math.abs(q[0] - bx) > X_SNAP) continue;
            near++;
            if (q[0] < lo) lo = q[0];
            if (q[0] > hi) hi = q[0];
        }
        if (near == 0 || hi - lo <= 10) return new int[]{bx, 0};
        int sum = 0, n = 0, thick = 0;
        for (int[] q : segs) {
            if (Math.abs(q[0] - bx) > X_SNAP) continue;
            if (y < q[1] - 6 || y > q[2] + 6) continue;
            sum += q[0]; n++;
            if (q[3] > thick) thick = q[3];
        }
        if (n > 0) return new int[]{sum / n, thick};
        return new int[]{bx, 0};
    }

    static List<Integer> cluster(List<Integer> vals, int tol) {
        List<Integer> s = new ArrayList<Integer>(vals);
        java.util.Collections.sort(s);
        List<Integer> out = new ArrayList<Integer>();
        int sum = 0, n = 0, last = Integer.MIN_VALUE;
        for (int v : s) {
            if (n > 0 && v - last > tol) {
                out.add(sum / n);
                sum = 0;
                n = 0;
            }
            sum += v;
            n++;
            last = v;
        }
        if (n > 0) out.add(sum / n);
        return out;
    }

    /* ===================== 栅格 ===================== */

    static int[] rowLattice(List<Integer> hl, int w, int h, long[] integ) {
        // 贴着图像上下边缘的线是纸边/标题框，不是表格线，先剔掉
        int edge = Math.max(2, Math.round(h * 0.02f));
        List<Integer> d = new ArrayList<Integer>();
        for (int y : hl) {
            if (y <= edge || y >= h - edge) continue;
            if (!d.isEmpty() && y - d.get(d.size() - 1) <= 30) continue;
            d.add(y);
        }
        if (d.size() < 3) return new int[0];
        float pitch = medianDiff(toArray(d));
        if (pitch < 40) return new int[0];

        // 实测线优先。真实课表的行高本来就不均匀：表头带约 2 倍行高、午休空带约半行高，
        // 按中位行距整表等距重排，会从第一处不均匀开始让后文全部错位（实测会把 7 行切错成 9 行）。
        // 只在相邻两条线间距明显大于一个行距（真缺线）时插值补齐。
        List<Integer> b = new ArrayList<Integer>();
        b.add(d.get(0));
        for (int i = 1; i < d.size(); i++) {
            int prev = b.get(b.size() - 1), cur = d.get(i), gap = cur - prev;
            if (gap > pitch * 1.6f) {
                int n = Math.max(2, Math.round(gap / pitch));
                for (int k = 1; k < n; k++) {
                    int y = prev + Math.round(gap * (float) k / n);
                    if (y > edge && y < h - edge) b.add(y);
                }
            }
            b.add(cur);
        }
        // 向上补表头带
        for (int t = 0; t < 2 && b.size() >= 2; t++) {
            int a = Math.round(b.get(0) - pitch);
            if (a > edge && rectInk(integ, w, h, 0, a, w, b.get(0)) > BAND_INK) {
                b.add(0, a);
            } else break;
        }
        // 去掉底部空带
        while (b.size() >= 3) {
            int last = b.get(b.size() - 1);
            int nx = Math.min(h, Math.round(last + pitch));
            if (nx - last > pitch * 0.3f
                    && rectInk(integ, w, h, 0, last, w, nx) < BAND_EMPTY) {
                b.remove(b.size() - 1);
            } else break;
        }
        return toArray(b);
    }

    static int[] columnBounds(List<Integer> vl, int w, int h) {
        List<Integer> d = new ArrayList<Integer>();
        for (int x : vl) {
            if (!d.isEmpty() && x - d.get(d.size() - 1) <= 30) continue;
            d.add(x);
        }
        if (d.size() < 3) return new int[0];
        float med = medianDiff(toArray(d));
        List<Integer> out = new ArrayList<Integer>();
        for (int i = 0; i < d.size(); i++) {
            if (i == 0 || i == d.size() - 1 || (d.get(i) - d.get(i - 1)) > med * 0.15f) {
                out.add(d.get(i));
            }
        }
        return toArray(out);
    }

    static float medianDiff(int[] a) {
        if (a.length < 2) return 0f;
        int[] df = new int[a.length - 1];
        for (int i = 0; i + 1 < a.length; i++) df[i] = a[i + 1] - a[i];
        Arrays.sort(df);
        return df[df.length / 2];
    }

    static int[] toArray(List<Integer> l) {
        int[] a = new int[l.size()];
        for (int i = 0; i < a.length; i++) a[i] = l.get(i);
        return a;
    }

    /* ===================== 裁格 ===================== */

    /** 双线性缩放到 CELL_W×CELL_H，白底黑字 */
    static Bitmap cropResize(int[] g, int w, int h, int x1, int y1, int x2, int y2) {
        int cw = CELL_W, ch = CELL_H;
        int[] out = new int[cw * ch];
        float sx = (float) (x2 - x1) / cw, sy = (float) (y2 - y1) / ch;
        for (int y = 0; y < ch; y++) {
            float fy = y1 + y * sy;
            for (int x = 0; x < cw; x++) {
                int v = bilinear(g, w, h, x1 + x * sx, fy);
                out[y * cw + x] = Color.rgb(v, v, v);
            }
        }
        Bitmap bmp = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888);
        bmp.setPixels(out, 0, cw, 0, 0, cw, ch);
        return bmp;
    }
}
