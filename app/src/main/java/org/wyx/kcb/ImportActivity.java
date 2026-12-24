package org.wyx.kcb;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;

/**
 * 切格识别页：选照片（或生成示例）→ 切格 → 逐格识别 → 逐格核对 → 填入课表。
 * 离线，无网络权限。模型缺失时自动退到 ML Kit 单格识别（标注为"待核"）。
 */
public class ImportActivity extends Activity {

    static final int REQ_PICK = 2001;
    static boolean DIRTY = false;

    static final int C_BG = 0xFFF3F4F6, C_CARD = 0xFFFFFFFF, C_ACCENT = 0xFF4A7CF7,
            C_TEXT = 0xFF22262C, C_SUB = 0xFF8A9099, C_LINE = 0xFFE7E9ED,
            C_OK = 0xFFE8F6EC, C_WARN = 0xFFFDF3E0, C_BAD = 0xFFFCE9E9;

    Store store;
    GridCut.Grid grid;
    Bitmap photo;

    LinearLayout listArea;
    TextView statusView, engineView;
    ScrollView scroll;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        store = Store.load(this);
        // 模型加载放到后台：主线程同步跑 Interpreter 初始化会拖慢首屏，
        // 降级到 ML Kit 时更明显。识别前 recognize() 会自己保证引擎就绪。
        new Thread(() -> CellOcr.init(getApplicationContext()), "kcb-ocr-warmup").start();
        setContentView(buildRoot());
        if (getIntent() != null && getIntent().getBooleanExtra("demo", false)) {
            makeDemo();
        }
    }

    /* ================= 基础 ================= */

    int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    GradientDrawable box(int color, float r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(r));
        return g;
    }

    TextView tv(String s, float size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    LinearLayout rowL() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    LinearLayout colL() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    View buildRoot() {
        LinearLayout root = colL();
        root.setBackgroundColor(C_BG);

        // 标题栏
        LinearLayout bar = rowL();
        bar.setBackgroundColor(C_CARD);
        bar.setPadding(dp(12), dp(12), dp(12), dp(12));
        TextView back = tv("←", 20, C_TEXT, false);
        back.setPadding(dp(4), 0, dp(12), 0);
        back.setOnClickListener(v -> finish());
        bar.addView(back);
        bar.addView(tv("切格识别", 17, C_TEXT, true), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView pick = tv("选照片", 14, C_ACCENT, true);
        pick.setPadding(dp(8), dp(2), dp(4), dp(2));
        pick.setOnClickListener(v -> pickPhoto());
        bar.addView(pick);
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        // 状态区
        LinearLayout info = colL();
        info.setBackgroundColor(C_CARD);
        info.setPadding(dp(14), dp(8), dp(14), dp(10));
        statusView = tv("选一张课表照片，或点下方「示例课表」自检链路", 13, C_SUB, false);
        engineView = tv("识别引擎：" + CellOcr.engineName()
                + (CellOcr.loadError().isEmpty() ? "" : "（" + CellOcr.loadError() + "）"), 11, C_SUB, false);
        info.addView(statusView);
        info.addView(engineView);
        // 长按状态文字：把当前图转 90° 重切（方向反了/EXIF 丢了时的兜底）
        statusView.setOnLongClickListener(v -> {
            if (photo == null) {
                toast("先选一张照片");
                return true;
            }
            photo = rotate90(photo);
            statusView.setText("已转 90°，重新切…");
            runPipeline(photo);
            return true;
        });
        root.addView(info);

        // 列表
        scroll = new ScrollView(this);
        listArea = colL();
        listArea.setPadding(dp(8), dp(8), dp(8), dp(8));
        scroll.addView(listArea);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // 底部按钮
        LinearLayout bottom = rowL();
        bottom.setBackgroundColor(C_CARD);
        bottom.setPadding(dp(10), dp(8), dp(10), dp(10));
        TextView demo = tv("示例课表", 13, C_TEXT, false);
        demo.setGravity(Gravity.CENTER);
        demo.setPadding(0, dp(11), 0, dp(11));
        demo.setBackground(box(0xFFF0F2F5, 10));
        demo.setOnClickListener(v -> makeDemo());
        // 长按：读外部目录里的测试图（自检用，正式用户不会触发）
        demo.setOnLongClickListener(v -> {
            loadTestImage();
            return true;
        });
        TextView save = tv("填入课表", 14, Color.WHITE, true);
        save.setGravity(Gravity.CENTER);
        save.setPadding(0, dp(11), 0, dp(11));
        save.setBackground(box(C_ACCENT, 10));
        save.setOnClickListener(v -> confirmSave());
        bottom.addView(demo, new LinearLayout.LayoutParams(dp(96),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(8),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        bottom.addView(new View(this), sp);
        bottom.addView(save, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        root.addView(bottom);
        return root;
    }

    /* ================= 取图 ================= */

    void pickPhoto() {
        Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        it.addCategory(Intent.CATEGORY_OPENABLE);
        it.setType("image/*");
        try {
            startActivityForResult(it, REQ_PICK);
        } catch (Exception e) {
            toast("这台设备没有图片选择器");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_PICK && res == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            Bitmap bmp = decode(uri);
            if (bmp == null) {
                toast("图片打不开");
                return;
            }
            runPipeline(bmp);
        }
    }

    /** 读 EXIF 方向；API<24 没有 android.media.ExifInterface，用反射 + 兜底返回 1 */
    int exifOrientation(Uri uri) {
        java.io.InputStream in = null;
        try {
            in = getContentResolver().openInputStream(uri);
            if (in == null) return 1;
            Class<?> c = Class.forName("android.media.ExifInterface");
            Object ex = c.getConstructor(java.io.InputStream.class).newInstance(in);
            java.lang.reflect.Method m = c.getMethod("getAttributeInt", String.class, int.class);
            return (Integer) m.invoke(ex, "Orientation", 1);
        } catch (Throwable t) {
            return 1;
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) {}
        }
    }

    static Bitmap applyExif(Bitmap b, int o) {
        android.graphics.Matrix m = new android.graphics.Matrix();
        if (o == 3) m.postRotate(180);
        else if (o == 6) m.postRotate(90);
        else if (o == 8) m.postRotate(270);
        else if (o == 2) m.postScale(-1, 1);
        else return b;
        try {
            return Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
        } catch (Throwable t) {
            return b;
        }
    }

    String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    static Bitmap rotate90(Bitmap b) {
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.postRotate(90);
        return Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
    }

    Bitmap decode(Uri uri) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            InputStream in = getContentResolver().openInputStream(uri);
            BitmapFactory.decodeStream(in, null, o);
            if (in != null) in.close();
            int sample = 1;
            int maxSide = Math.max(o.outWidth, o.outHeight);
            while (maxSide / sample > 2600) sample *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            in = getContentResolver().openInputStream(uri);
            Bitmap bmp = BitmapFactory.decodeStream(in, null, o2);
            if (in != null) in.close();
            if (bmp == null) return null;
            // BitmapFactory 不认 EXIF 方向，竖拍的照片会躺着进来 → 检测时横线竖线全错位
            return applyExif(bmp, exifOrientation(uri));
        } catch (Exception e) {
            return null;
        }
    }

    /* ================= 示例课表（自检用，不打包真实照片） ================= */

    void makeDemo() {
        int W = 1400, H = 980;
        Bitmap bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(Color.WHITE);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFF151515);
        p.setStrokeWidth(3);
        p.setTextSize(34);
        p.setTypeface(Typeface.create(Typeface.SERIF, Typeface.NORMAL));

        int left = 40, top = 80;
        int colW = (W - left - 40) / 6;      // 第 1 列是节次
        int rowH = (H - top - 40) / 8;       // 第 1 行是表头
        for (int i = 0; i <= 6; i++) {
            c.drawLine(left + i * colW, top, left + i * colW, top + 8 * rowH, p);
        }
        for (int j = 0; j <= 8; j++) {
            c.drawLine(left, top + j * rowH, left + 6 * colW, top + j * rowH, p);
        }
        String[] days = {"星期一", "星期二", "星期三", "星期四", "星期五"};
        Paint tp = new Paint(p);
        tp.setTextSize(30);
        tp.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
        for (int i = 0; i < 5; i++) {
            c.drawText(days[i], left + (i + 1) * colW + colW / 6f, top + rowH * 0.68f, tp);
        }
        String[] per = {"一", "二", "三", "四", "五", "六", "七"};
        for (int j = 0; j < 7; j++) {
            c.drawText(per[j], left + colW * 0.3f, top + (j + 1) * rowH + rowH * 0.62f, tp);
        }
        String[][] data = {
                {"数学", "数学", "物理", "外语", "外语"},
                {"语文", "语文", "数学", "地理", "历史"},
                {"外语", "物理", "劳动", "心理", "生物学"},
                {"地方文化常识", "音乐", "道德与法治", "语文", "数学"},
                {"体育与健康", "体育与健康", "语文", "道德与法治", "信息科技"},
                {"地理", "历史", "综合实践活动", "体育与健康", "语文"},
                {"校本", "美术", "生物学", "数学", "班团队活动"},
        };
        for (int j = 0; j < 7; j++) {
            for (int i = 0; i < 5; i++) {
                String s = data[j][i];
                float x = left + (i + 1) * colW + colW * 0.08f;
                float y = top + (j + 1) * rowH + rowH * 0.62f;
                if (s.length() >= 6) tp.setTextSize(21);
                else if (s.length() >= 5) tp.setTextSize(24);
                else tp.setTextSize(30);
                c.drawText(s, x, y, tp);
            }
        }
        runPipeline(bmp);
    }

    /** 自检：读 <外部目录>/test.png|jpg，供 adb push 进来验真实照片 */
    void loadTestImage() {
        // 若外部目录里有 cells/ 子目录，则批量识别里面的单格图（调试用：量兜底引擎单格准确率）
        java.io.File cdir = new java.io.File(getExternalFilesDir(null), "cells");
        if (cdir.isDirectory()) {
            java.io.File[] fs = cdir.listFiles();
            if (fs != null && fs.length > 0) {
                java.util.Arrays.sort(fs, (a, b) -> a.getName().compareTo(b.getName()));
                StringBuilder sb = new StringBuilder();
                long t0 = System.currentTimeMillis();
                for (java.io.File f : fs) {
                    android.graphics.Bitmap bm = BitmapFactory.decodeFile(f.getAbsolutePath());
                    if (bm == null) continue;
                    CellOcr.Result r = CellOcr.recognize(bm);
                    sb.append(f.getName().replace(".png", "")).append('=')
                      .append(r == null || r.text.isEmpty() ? "-" : r.text).append('@')
                      .append(r == null ? 0 : Math.round(r.conf * 100)).append(' ');
                }
                Log.i("KCBGRID", "cells " + fs.length + " in " + (System.currentTimeMillis() - t0)
                        + "ms engine=" + CellOcr.engineName());
                // 只打数量，不落具体文字：logcat 里不该出现用户课表内容
                Log.i("KCBGRID", "CELLS n=" + fs.length);
                toast("批量识别完成，看 logcat");
                return;
            }
        }
        try {
            java.io.File dir = getExternalFilesDir(null);
            java.io.File f = new java.io.File(dir, "test.png");
            if (!f.exists()) f = new java.io.File(dir, "test.jpg");
            if (!f.exists()) {
                toast("没找到 " + dir + "/test.png");
                return;
            }
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            int sample = 1;
            while (Math.max(o.outWidth, o.outHeight) / sample > 2600) sample *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath(), o2);
            if (bmp == null) {
                toast("图片打不开");
                return;
            }
            runPipeline(bmp);
        } catch (Throwable t) {
            toast("读取失败：" + t.getMessage());
        }
    }

    /* ================= 主流程 ================= */

    /** 用户点了取消：切格/逐格识别循环里检查 */
    volatile boolean pipelineCancelled;

    void runPipeline(final Bitmap bmp) {
        photo = bmp;
        final ProgressDialog pd = new ProgressDialog(this);
        pd.setMessage("切格…");
        pd.setCancelable(true);
        pd.setOnCancelListener(d -> pipelineCancelled = true);
        pipelineCancelled = false;   // 复位：否则取消过一次，本次 Activity 内再选图会直接判"已取消"
        pd.show();
        new Thread(() -> {
            GridCut.Grid g = null;
            String err = null;
            try {
                Bitmap useBmp = bmp;
                g = GridCut.cut(useBmp);
                // 横线几乎抽不出、竖线却一堆：这张图是竖着进来的（EXIF 没旋正或拍的竖版），
                // 转 90° 再切一次，成了就用转到正的那张
                if (g.hLines < 3 && g.vLines >= 3) {
                    Bitmap r = rotate90(bmp);
                    GridCut.Grid g2 = GridCut.cut(r);
                    Log.i("KCBGRID", "retry rot90 h=" + g2.hLines + " v=" + g2.vLines);
                    if (g2.hLines >= 3) { useBmp = r; g = g2; photo = r; }
                    else r.recycle();
                }
                Log.i("KCBGRID", "cut status=" + g.status + " h=" + g.hLines + " v=" + g.vLines
                        + " rows=" + g.rows + " cols=" + g.cols
                        + " cells=" + g.cells.size() + " ms=" + g.ms + " skew=" + g.skew
                        + " warn=" + g.warnings);
                int total = g.cells.size();
                final int[] done = {0};
                for (GridCut.Cell cell : g.cells) {
                    if (pipelineCancelled) break;
                    // 空白分隔带（午休/课间那种窄带）不送去识别，免得把相邻行的半截字写进课表
                    if (g.skipRow != null && cell.r >= 1 && cell.r <= g.rows && g.skipRow[cell.r]) {
                        cell.text = "";
                        done[0]++;
                        continue;
                    }
                    CellOcr.Result r = CellOcr.recognize(cell.img);
                    cell.text = r.text;
                    cell.conf = r.conf;
                    cell.engine = r.engine;
                    done[0]++;
                    final int d = done[0];
                    if (d % 6 == 0 || d == total) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            try {
                                pd.setMessage("识别 " + d + "/" + total);
                            } catch (Throwable ignored) {
                            }
                        });
                    }
                }
            } catch (Throwable t) {
                err = t.getClass().getSimpleName() + ": " + t.getMessage();
            }
            if (g != null) {
                int filled = 0, cells = 0;
                for (GridCut.Cell c : g.cells) {
                    if (c.r == 1 || c.c == 1) continue;
                    cells++;
                    if (c.text != null && !c.text.trim().isEmpty()) filled++;
                }
                // 只统计引擎与识别率，不打具体文字：课表内容不该进 logcat
                Log.i("KCBGRID", "ocr engine=" + CellOcr.engineName()
                        + " filled=" + filled + "/" + cells);
            }
            final GridCut.Grid fg = g;
            final String fe = err;
            runOnUiThread(() -> {
                try {
                    pd.dismiss();
                } catch (Exception ignored) {
                }
                if (isFinishing() || isDestroyed()) return;
                if (pipelineCancelled) {
                    statusView.setText("已取消");
                    return;
                }
                if (fe != null || fg == null) {
                    statusView.setText("切格失败：" + fe);
                    return;
                }
                if ("need_retake".equals(fg.status)) {
                    grid = null;
                    listArea.removeAllViews();
                    String diag = "\n（图 " + photo.getWidth() + "×" + photo.getHeight()
                            + " · 横 " + fg.hLines + " 竖 " + fg.vLines + " · v" + versionName() + "）"
                            + "\n长按这段文字可以把图转 90° 再切一次。";
                    if (fg.hLines < 3 && fg.vLines < 3) {
                        statusView.setText("这张切不出来：看着像课表，但表格线被纸弯/透视/反光打断了。"
                                + "把纸压平、正对着重拍一张，或换一张清晰的扫描件。" + diag);
                    } else {
                        statusView.setText("这张切不出来：找到 " + fg.hLines + " 条横线 / " + fg.vLines
                                + " 条竖线，但行列对不上（纸弯、透视、缺线）。把纸压平、正对着重拍一张。" + diag);
                    }
                    return;
                }
                if ("error".equals(fg.status)) {
                    grid = null;
                    listArea.removeAllViews();
                    statusView.setText("没找到课表：这张图里抽不出表格线（太糊、太暗，或不是课表照片）。");
                    return;
                }
                grid = fg;
                renderGrid();
            });
        }).start();
    }

    void renderGrid() {
        listArea.removeAllViews();
        GridCut.Grid g = grid;
        String s = "网格 " + g.rows + "×" + g.cols + "（含表头行/节次列）· " + g.cells.size()
                + " 格 · 倾斜 " + String.format(java.util.Locale.US, "%.2f", g.skew) + "° · "
                + g.ms + " ms · 引擎 " + CellOcr.engineName();
        if (!g.warnings.isEmpty()) s += "\n提示：" + g.warnings.toString();
        statusView.setText(s);
        engineView.setText("模型：" + (CellOcr.engineName().equals("tflite")
                ? "已加载自训模型" : "未加载（退到 ML Kit 单格，结果统一标「待核」）"));

        // 表头
        if (g.rows >= 1) {
            LinearLayout head = rowL();
            head.setPadding(0, 0, 0, dp(6));
            head.addView(tv("", 12, C_SUB, false), new LinearLayout.LayoutParams(dp(28), dp(1)));
            for (int c = 2; c <= g.cols; c++) {
                TextView t = tv(Store.DAY_NAMES[c - 2], 12, C_SUB, true);
                t.setGravity(Gravity.CENTER);
                head.addView(t, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            }
            listArea.addView(head);
        }

        // 正文行（跳过表头行 r=1、空白分隔带、节次列 c=1）
        int di = 0;
        for (int r = 2; r <= g.rows; r++) {
            if (g.skipRow != null && g.skipRow[r]) continue;
            LinearLayout row = rowL();
            row.setPadding(0, 0, 0, dp(6));
            TextView label = tv(periodLabel(di), 12, C_SUB, true);
            label.setGravity(Gravity.CENTER);
            row.addView(label, new LinearLayout.LayoutParams(dp(28),
                    ViewGroup.LayoutParams.MATCH_PARENT));
            for (int c = 2; c <= g.cols; c++) {
                final GridCut.Cell cell = cell(r, c);
                if (cell == null) continue;
                row.addView(cellView(cell), new LinearLayout.LayoutParams(0, dp(52), 1));
            }
            listArea.addView(row);
            di++;
        }

        TextView tip = tv("点格子可改字，长按看切出来的原图。空格子表示没课，不会覆盖已有内容。",
                11, C_SUB, false);
        tip.setPadding(dp(4), dp(10), dp(4), dp(10));
        listArea.addView(tip);
    }

    String periodLabel(int idx) {
        JSONArray ps = store.periods();
        if (idx < ps.length()) {
            JSONObject p = ps.optJSONObject(idx);
            if (p != null) return p.optString("name", String.valueOf(idx + 1));
        }
        return String.valueOf(idx + 1);
    }

    GridCut.Cell cell(int r, int c) {
        for (GridCut.Cell x : grid.cells) if (x.r == r && x.c == c) return x;
        return null;
    }

    View cellView(final GridCut.Cell cell) {
        LinearLayout v = colL();
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(3), dp(3), dp(3), dp(3));
        int bg = cell.text.isEmpty() ? 0xFFFFFFFF
                : (cell.conf >= 0.90f ? C_OK : (cell.conf >= 0.60f ? C_WARN : C_BAD));
        v.setBackground(box(bg, 8));
        TextView t = tv(cell.text.isEmpty() ? "·" : cell.text, 12,
                cell.text.isEmpty() ? 0xFFBFC5CE : C_TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setMaxLines(2);
        v.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        TextView cf = tv(cell.text.isEmpty() ? "" :
                String.format(java.util.Locale.US, "%.2f", cell.conf), 9, C_SUB, false);
        cf.setGravity(Gravity.CENTER);
        v.addView(cf, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        v.setOnClickListener(x -> editCell(cell));
        v.setOnLongClickListener(x -> {
            showCellImage(cell);
            return true;
        });
        return v;
    }

    void editCell(final GridCut.Cell cell) {
        EditText e = new EditText(this);
        e.setText(cell.text);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        e.setSelectAllOnFocus(true);
        new AlertDialog.Builder(this)
                .setTitle("第 " + (cell.r - 1) + " 节 · " + Store.DAY_NAMES[cell.c - 2])
                .setView(e)
                .setPositiveButton("确定", (d, w) -> {
                    cell.text = e.getText().toString().trim();
                    cell.conf = 1.0f;
                    renderGrid();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    void showCellImage(final GridCut.Cell cell) {
        ImageView iv = new ImageView(this);
        iv.setAdjustViewBounds(true);
        iv.setImageBitmap(cell.img);
        int pad = dp(10);
        iv.setPadding(pad, pad, pad, pad);
        new AlertDialog.Builder(this)
                .setTitle("第 " + (cell.r - 1) + " 节 · " + Store.DAY_NAMES[cell.c - 2]
                        + " · " + String.format(java.util.Locale.US, "%.2f", cell.conf)
                        + " · " + cell.engine)
                .setView(iv)
                .setPositiveButton("改字", (d, w) -> editCell(cell))
                .setNegativeButton("关闭", null)
                .show();
    }

    /* ================= 落库 ================= */

    void confirmSave() {
        if (grid == null) {
            toast("先选一张照片");
            return;
        }
        int filled = 0;
        for (GridCut.Cell c : grid.cells) {
            if (c.r >= 2 && c.c >= 2 && !c.text.isEmpty()) filled++;
        }
        new AlertDialog.Builder(this)
                .setTitle("填入课表")
                .setMessage("识别到 " + filled + " 格有课，写入所有循环周。空格子保持原样不动。")
                .setPositiveButton("写入", (d, w) -> apply())
                .setNegativeButton("取消", null)
                .show();
    }

    /** 像科目的关键词：用来把表头/标题行（星期一、校名、课表名）筛掉 */
    static final String[] SUBJECT_HINTS = {
            "数学", "语文", "外语", "英语", "物理", "化学", "生物", "历史", "地理",
            "政治", "思想", "道德", "法治", "心理", "音乐", "美术", "体育", "信息",
            "技术", "劳动", "综合", "实践", "校本", "班团", "班会", "自习", "科学",
            "健康", "地方", "通用", "阅读", "书法", "社团", "生涯", "实验"
    };

    static boolean looksLikeSubject(String s) {
        if (s == null || s.isEmpty()) return false;
        for (String h : SUBJECT_HINTS) if (s.contains(h)) return true;
        return false;
    }

    void apply() {
        try {
            JSONArray periods = store.sch.periods();
            // 只按「真实节次」对齐网格行；大课间/午休这些 break 行不占节次位置，否则整表错位
            java.util.ArrayList<JSONObject> lessons = new java.util.ArrayList<>();
            for (int i = 0; i < periods.length(); i++) {
                JSONObject p = periods.optJSONObject(i);
                if (p == null) continue;
                if ("break".equals(p.optString("kind"))) continue;
                lessons.add(p);
            }
            int need = grid.dataRows();
            for (int i = lessons.size(); i < need; i++) {
                JSONObject o = new JSONObject();
                o.put("id", Store.uidUniq(store.state));
                String[] ref = (i < Store.REF_PERIODS.length) ? Store.REF_PERIODS[i] : null;
                o.put("name", ref != null && ref.length > 0 ? ref[0] : ("第" + (i + 1) + "节"));
                o.put("start", ref != null && ref.length > 1 ? ref[1] : "");
                o.put("end", ref != null && ref.length > 2 ? ref[2] : "");
                o.put("kind", "lesson");
                periods.put(o);
                lessons.add(o);
            }
            int lead = store.state.optJSONObject("remind") == null ? 5
                    : store.state.optJSONObject("remind").optInt("lead", 5);
            // 表头/标题行数量不固定（有的图 1 行"星期一…"，有的图上面还有一行校名+课表名），
            // 不能按固定行号跳：整行没有一个格子像科目名就当表头，跳过且不占节次
            int[] order = new int[grid.dataRows()];
            int kk = 0;
            for (int k = 0; k < grid.dataRows(); k++) {
                int r = grid.dataRowAt(k);
                boolean any = false;
                for (int c = 2; c <= grid.cols && !any; c++) {
                    GridCut.Cell cell = cell(r, c);
                    if (cell != null && looksLikeSubject(cell.text)) any = true;
                }
                if (!any) continue;
                order[kk++] = r;
            }
            int written = 0;
            for (int w = 1; w <= store.sch.cycle(); w++) {
                for (int k = 0; k < kk; k++) {
                    int r = order[k];
                    for (int c = 2; c <= grid.cols; c++) {
                        GridCut.Cell cell = cell(r, c);
                        if (cell == null || cell.text.isEmpty()) continue;
                        int day = c - 2;
                        if (day > 6) continue;
                        JSONObject per = (k < lessons.size()) ? lessons.get(k) : null;
                        if (per == null) continue;
                        String sid = ensureSubject(cell.text);
                        store.sch.setCell(w, day, per.optString("id"), sid,
                                per.optString("start"), per.optString("end"), true, lead, "");
                        written++;
                    }
                }
            }
            store.save(this);
            DIRTY = true;
            toast("已写入 " + written + " 格（含循环周）");
            setResult(RESULT_OK);
            finish();
        } catch (Exception e) {
            toast("写入失败：" + e.getMessage());
        }
    }

    String ensureSubject(String name) {
        String std = Store.normalizeSubject(name);
        if (std.isEmpty()) return "";   // 识别词对不上标准科目：不进候选列表，格子留空待手动选
        JSONObject s = store.subjectByName(std);
        if (s != null) return s.optString("id");
        try {
            JSONObject o = new JSONObject();
            String id = Store.uid();
            o.put("id", id);
            o.put("name", std);
            o.put("color", Store.PALETTE[store.subjects().length() % Store.PALETTE.length]);
            store.state.getJSONArray("subjects").put(o);
            return id;
        } catch (Exception e) {
            return "";
        }
    }

    void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
