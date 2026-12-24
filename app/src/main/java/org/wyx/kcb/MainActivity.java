package org.wyx.kcb;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.ProgressDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TableLayout;
import android.widget.TableRow;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 全 Java 原生界面：没有 WebView，没有 html。 */
public class MainActivity extends Activity {

    static final int REQ_OCR = 1004, REQ_EXPORT = 1005, REQ_IMPORT = 1006;

    static final int C_BG = 0xFFF3F4F6, C_CARD = 0xFFFFFFFF, C_ACCENT = 0xFF4A7CF7,
            C_TEXT = 0xFF22262C, C_SUB = 0xFF8A9099, C_LINE = 0xFFE7E9ED, C_SOFT = 0xFFF0F2F5;

    Store store;
    int selDay = 0;
    boolean weekMode = false;
    boolean settingsMode = false;

    FrameLayout body;
    LinearLayout tabsBar, chipsBar;
    TextView titleView, subView;
    TextView settingsBtn;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        store = Store.load(this);
        Reminders.createChannel(this);
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 77);
            } catch (Exception ignored) {
            }
        }
        Calendar c = Calendar.getInstance();
        int dow = c.get(Calendar.DAY_OF_WEEK);
        selDay = (dow == Calendar.SUNDAY) ? 6 : dow - 2;
        setContentView(buildRoot());
        render();
        if (store.brokenBackup != null) {
            new AlertDialog.Builder(this)
                    .setTitle("数据损坏，已备份")
                    .setMessage("上次保存的课表读不出来，已把原文另存为「" + store.brokenBackup
                            + "」，并重建了一份空课表。\n\n"
                            + "如果里面还有重要内容，可以用 .kcb 导入或用文字导入重新整理。")
                    .setPositiveButton("知道了", null)
                    .show();
        }
    }

    /* ================= 基础组件 ================= */

    int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    GradientDrawable box(int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        return g;
    }

    GradientDrawable boxStroke(int color, float radius, int stroke, int strokeColor) {
        GradientDrawable g = box(color, radius);
        g.setStroke(dp(stroke), strokeColor);
        return g;
    }

    TextView tv(String text, float size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    TextView chip(String text, boolean active) {
        TextView t = tv(text, 13, active ? Color.WHITE : C_TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(12), dp(7), dp(12), dp(7));
        t.setBackground(box(active ? C_ACCENT : C_CARD, 16));
        if (!active) t.setBackground(boxStroke(C_CARD, 16, 1, C_LINE));
        return t;
    }

    LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    LinearLayout col() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w < 0 ? ViewGroup.LayoutParams.MATCH_PARENT : (w == 0 ? 0 : dp(w)),
                h < 0 ? ViewGroup.LayoutParams.WRAP_CONTENT : dp(h));
    }

    void addSpace(LinearLayout parent, int h) {
        View v = new View(this);
        parent.addView(v, lp(-1, h));
    }

    LinearLayout card() {
        LinearLayout c = col();
        c.setBackground(boxStroke(C_CARD, 14, 1, C_LINE));
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        return c;
    }

    /* ================= 根布局 ================= */

    View buildRoot() {
        LinearLayout root = col();
        root.setBackgroundColor(C_BG);

        LinearLayout head = row();
        head.setPadding(dp(16), dp(14), dp(12), dp(6));
        titleView = tv("课程表", 21, C_TEXT, true);
        head.addView(titleView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        settingsBtn = tv("设置", 14, C_ACCENT, false);
        settingsBtn.setPadding(dp(10), dp(8), dp(6), dp(8));
        settingsBtn.setOnClickListener(v -> {
            settingsMode = !settingsMode;
            render();
        });
        head.addView(settingsBtn);
        root.addView(head);

        subView = tv("", 12, C_SUB, false);
        subView.setPadding(dp(16), 0, dp(16), dp(8));
        root.addView(subView);

        chipsBar = row();
        chipsBar.setPadding(dp(12), 0, dp(12), dp(6));
        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.addView(chipsBar);
        root.addView(chipScroll, lp(-1, 44));

        tabsBar = row();
        tabsBar.setPadding(dp(8), 0, dp(8), dp(4));
        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabScroll.addView(tabsBar);
        root.addView(tabScroll, lp(-1, 44));

        body = new FrameLayout(this);
        root.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return root;
    }

    /** 正在跑的识别任务，取消时用 */
    Ocr.Token ocrToken;

    /** 最近一次渲染时的日期；跨天后要清掉 dateFor 缓存 */
    static String lastRenderIso = "";

    void render() {
        try {
            String todayIso = Schedule.todayISO();
            if (!todayIso.equals(lastRenderIso)) {
                lastRenderIso = todayIso;
                if (store != null && store.sch != null) store.sch.clearDateCache();
            }
            renderInner();
        } catch (Throwable t) {
            StringBuilder sb = new StringBuilder();
            sb.append(t.toString()).append('\n');
            StackTraceElement[] st = t.getStackTrace();
            for (int i = 0; i < st.length && i < 6; i++) sb.append("  ").append(st[i]).append('\n');
            body.removeAllViews();
            ScrollView sv = new ScrollView(this);
            TextView e = tv("界面出错，把下面这段发我：\n\n" + sb, 12, C_TEXT, false);
            e.setTextIsSelectable(true);
            e.setPadding(dp(16), dp(16), dp(16), dp(16));
            sv.addView(e);
            body.addView(sv);
        }
    }

    void renderInner() {
        if (settingsMode) {
            titleView.setText("设置");
            settingsBtn.setText("返回");
            chipsBar.setVisibility(View.GONE);
            tabsBar.setVisibility(View.GONE);
            subView.setText("改完自动保存");
            body.removeAllViews();
            body.addView(buildSettings());
            return;
        }
        titleView.setText("课程表");
        settingsBtn.setText("设置");
        chipsBar.setVisibility(View.VISIBLE);
        tabsBar.setVisibility(View.VISIBLE);
        int tw = store.targetWeek();
        subView.setText(store.state.optString("title", "我的课表")
                + " · 学期第" + weekNo() + "周 · 循环第" + tw + "/" + store.sch.cycle() + "周"
                + (store.selWeek == 0 ? "" : "（正在编辑第" + store.selWeek + "周）"));
        buildChips();
        buildTabs();
        body.removeAllViews();
        body.addView(weekMode ? buildWeekGrid() : buildDayView());
    }

    int weekNo() {
        try {
            int w = store.sch.termWeekFor(Schedule.todayISO());
            return w < 1 ? 1 : w;
        } catch (Exception e) {
            return 1;
        }
    }

    void buildChips() {
        chipsBar.removeAllViews();
        int cur = store.targetWeek();
        TextView wk = chip(store.selWeek == 0 ? ("第" + cur + "/" + store.sch.cycle() + "周") : ("第" + cur + "周 ·改"), store.selWeek != 0);
        wk.setOnClickListener(v -> pickWeek());
        chipsBar.addView(wk);

        View gap = new View(this);
        chipsBar.addView(gap, lp(8, 1));

        TextView today = chip("今天", false);
        today.setOnClickListener(v -> {
            store.selWeek = 0;
            selDay = Schedule.dowIndex(new Date());
            render();
        });
        chipsBar.addView(today);

        View gap2 = new View(this);
        chipsBar.addView(gap2, lp(8, 1));

        TextView mode = chip(weekMode ? "全周" : "单日", weekMode);
        mode.setOnClickListener(v -> {
            weekMode = !weekMode;
            render();
        });
        chipsBar.addView(mode);

        View gap3 = new View(this);
        chipsBar.addView(gap3, lp(8, 1));

        TextView ocr = chip("识别课表", true);
        ocr.setOnClickListener(v -> openGridImport());
        chipsBar.addView(ocr);
    }

    void buildTabs() {
        tabsBar.removeAllViews();
        for (int i = 0; i < 7; i++) {
            TextView t = chip(Store.DAY_NAMES[i], i == selDay && !weekMode);
            final int d = i;
            t.setOnClickListener(v -> {
                selDay = d;
                weekMode = false;
                render();
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
            p.rightMargin = dp(6);
            tabsBar.addView(t, p);
        }
    }

    /* ================= 单日视图 ================= */

    View buildDayView() {
        ScrollView sv = new ScrollView(this);
        LinearLayout list = col();
        list.setPadding(dp(12), dp(6), dp(12), dp(24));

        JSONArray periods = store.periods();
        if (periods.length() == 0) {
            list.addView(emptyHint("还没有节次，去设置里加一节"));
        }
        final String slotIso = store.sch.dateFor(store.targetWeek(), selDay);
        for (int i = 0; i < periods.length(); i++) {
            JSONObject p = periods.optJSONObject(i);
            if (p == null) continue;
            String pid = p.optString("id");
            boolean isBreak = "break".equals(p.optString("kind"));
            JSONObject cobj = store.cellOn(slotIso, pid);
            String sid = cobj == null ? "" : cobj.optString("s", "");
            JSONObject sub = store.subjectById(sid);
            String st = cobj == null ? "" : cobj.optString("start", "");
            String en = cobj == null ? "" : cobj.optString("end", "");
            if (st.isEmpty()) st = p.optString("start");
            if (en.isEmpty()) en = p.optString("end");
            String note = cobj == null ? "" : cobj.optString("note", "");
            final boolean ov = cobj != null && cobj.optBoolean("ov", false);

            LinearLayout line = row();
            line.setPadding(0, dp(3), 0, dp(3));

            LinearLayout timeCol = col();
            timeCol.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(dp(60), ViewGroup.LayoutParams.MATCH_PARENT);
            TextView nm = tv(p.optString("name"), 12, C_SUB, false);
            nm.setGravity(Gravity.CENTER);
            TextView tm = tv(st + "\n" + en, 10, C_SUB, false);
            tm.setGravity(Gravity.CENTER);
            timeCol.addView(nm);
            timeCol.addView(tm);
            line.addView(timeCol, tlp);

            LinearLayout cellCard = col();
            cellCard.setGravity(Gravity.CENTER_VERTICAL);
            cellCard.setPadding(dp(12), dp(10), dp(12), dp(10));
            if (isBreak) {
                cellCard.setBackground(box(C_SOFT, 12));
                TextView t = tv(p.optString("name"), 13, C_SUB, false);
                cellCard.addView(t);
            } else if (sub != null) {
                cellCard.setBackground(box(C_CARD, 12));
                View bar = new View(this);
                bar.setBackground(box(parseColor(sub.optString("color", "#4A7CF7")), 6));
                ViewGroup.MarginLayoutParams blp = new ViewGroup.MarginLayoutParams(dp(4), dp(20));
                blp.rightMargin = dp(10);
                LinearLayout inner = row();
                inner.addView(bar, blp);
                inner.addView(tv(sub.optString("name") + (ov ? " · 临时" : ""), 16, C_TEXT, true));
                cellCard.addView(inner);
                if (!note.isEmpty()) cellCard.addView(tv(note, 11, C_SUB, false));
            } else {
                cellCard.setBackground(boxStroke(C_CARD, 12, 1, C_LINE));
                cellCard.addView(tv("空", 14, C_SUB, false));
                if (!note.isEmpty()) {
                    TextView nt = tv(note, 11, C_SUB, false);
                    cellCard.addView(nt);
                }
            }
            if (!isBreak) {
                final String fpid = pid;
                cellCard.setOnClickListener(v -> editCell(selDay, fpid, null));
                cellCard.setOnLongClickListener(v -> {
                    editCell(selDay, fpid, slotIso);
                    return true;
                });
            }
            line.addView(cellCard, new LinearLayout.LayoutParams(0, dp(isBreak ? 42 : 62), 1f));
            list.addView(line);
        }
        sv.addView(list);
        return sv;
    }

    TextView emptyHint(String s) {
        TextView t = tv(s, 13, C_SUB, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(30), 0, dp(30));
        return t;
    }

    /* ================= 全周视图 ================= */

    View buildWeekGrid() {
        ScrollView vs = new ScrollView(this);
        HorizontalScrollView hs = new HorizontalScrollView(this);
        TableLayout table = new TableLayout(this);
        table.setPadding(dp(8), dp(6), dp(8), dp(20));

        TableRow head = new TableRow(this);
        head.addView(gridCell("", 44, true, 0, false));
        for (int d = 0; d < 7; d++) {
            head.addView(gridCell(Store.DAY_NAMES[d].replace("周", ""), 72, true, 0, false));
        }
        table.addView(head);

        JSONArray periods = store.periods();
        String[] dayIso = new String[7];
        for (int d = 0; d < 7; d++) dayIso[d] = store.sch.dateFor(store.targetWeek(), d);
        for (int i = 0; i < periods.length(); i++) {
            JSONObject p = periods.optJSONObject(i);
            if (p == null) continue;
            TableRow tr = new TableRow(this);
            tr.addView(gridCell(p.optString("name"), 44, true, 0, false));
            for (int d = 0; d < 7; d++) {
                String pid0 = p.optString("id");
                JSONObject cobj = store.cellOn(dayIso[d], pid0);
                String sid = cobj == null ? "" : cobj.optString("s", "");
                JSONObject sub = store.subjectById(sid);
                String note = cobj == null ? "" : cobj.optString("note", "");
                boolean ovd = cobj != null && cobj.optBoolean("ov", false);
                String label = sub == null ? "" : sub.optString("name")
                        + (note.isEmpty() ? "" : "*") + (ovd ? "·临" : "");
                TextView cell = gridCell(label, 72, false,
                        sub == null ? C_CARD : parseColor(sub.optString("color", "#4A7CF7")), sub != null);
                final int day = d;
                final String pid = pid0;
                final boolean isBreak = "break".equals(p.optString("kind"));
                if (!isBreak) {
                    cell.setOnClickListener(v -> editCell(day, pid, null));
                    cell.setOnLongClickListener(v -> {
                        editCell(day, pid, store.sch.dateFor(store.targetWeek(), day));
                        return true;
                    });
                }
                tr.addView(cell);
            }
            table.addView(tr);
        }
        hs.addView(table);
        vs.addView(hs);
        return vs;
    }

    TextView gridCell(String text, int w, boolean headStyle, int color, boolean colored) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(headStyle ? 12 : 12);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(3), dp(10), dp(3), dp(10));
        if (headStyle) {
            t.setTextColor(C_SUB);
            t.setBackground(box(C_BG, 8));
        } else if (colored) {
            t.setTextColor(Color.WHITE);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setBackground(box(color, 8));
        } else {
            t.setTextColor(C_SUB);
            t.setBackground(boxStroke(C_CARD, 8, 1, C_LINE));
        }
        TableRow.LayoutParams p = new TableRow.LayoutParams(dp(w), ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(dp(2), dp(2), dp(2), dp(2));
        t.setLayoutParams(p);
        return t;
    }

    int parseColor(String s) {
        try {
            return Color.parseColor(s);
        } catch (Exception e) {
            return C_ACCENT;
        }
    }

    /* ================= 选科目 ================= */

    void pickWeek() {
        final int cyc = store.sch.cycle();
        List<String> names = new ArrayList<String>();
        names.add("跟随今天（自动）");
        for (int i = 1; i <= cyc; i++) names.add("编辑第 " + i + " 周");
        names.add("改循环周数…");
        names.add("课表标题…");
        new AlertDialog.Builder(this)
                .setTitle("循环 " + cyc + " 周 · 今天在第 " + store.sch.cycleWeekFor(Schedule.todayISO()) + " 周")
                .setItems(names.toArray(new String[0]), (d, which) -> {
                    if (which == 0) {
                        store.selWeek = 0;
                        render();
                    } else if (which <= cyc) {
                        store.selWeek = which;
                        render();
                    } else if (which == cyc + 1) {
                        editCycle();
                    } else {
                        editTitle();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    void editCycle() {
        final String[] items = {"2 周（单双周）", "3 周", "4 周", "5 周", "6 周", "8 周"};
        final int[] vals = {2, 3, 4, 5, 6, 8};
        new AlertDialog.Builder(this)
                .setTitle("循环几周一换")
                .setItems(items, (d, which) -> {
                    try {
                        store.state.put("cycle", vals[which]);
                        for (int i = 1; i <= vals[which]; i++) store.sch.week(i);
                    } catch (Exception ignored) {
                    }
                    if (store.selWeek > vals[which]) store.selWeek = 0;
                    afterEdit();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    void editTitle() {
        prompt("课表标题", store.state.optString("title", ""), name -> {
            try {
                store.state.put("title", name);
            } catch (Exception ignored) {
            }
            afterEdit();
        });
    }

    /** 一格完整编辑：科目 / 起止时间 / 提醒 / 提前分钟 / 备注。iso 非空表示改的是“那一节的临时更改”。 */
    void editCell(final int day, final String pid, final String iso) {
        final boolean isOv = iso != null;
        JSONObject p = store.sch.period(pid);
        JSONObject c = isOv ? store.overrideAt(iso, pid) : store.cellObj(day, pid);
        final String[] sid = {c == null ? "" : c.optString("s", "")};
        String st = c == null ? "" : c.optString("start", "");
        String en = c == null ? "" : c.optString("end", "");
        if (st.isEmpty()) st = p == null ? "" : p.optString("start", "");
        if (en.isEmpty()) en = p == null ? "" : p.optString("end", "");
        final boolean[] on = {c == null || c.optBoolean("on", true)};
        int lead = c == null ? 5 : c.optInt("lead", 5);
        String note = c == null ? "" : c.optString("note", "");

        LinearLayout box = col();
        box.setPadding(dp(18), dp(8), dp(18), dp(4));

        final TextView subLabel = tv(currSubjectName(sid[0]), 15, C_ACCENT, true);
        subLabel.setPadding(0, dp(10), 0, dp(10));
        subLabel.setOnClickListener(v -> pickSubjectFor(sid, subLabel));
        box.addView(fieldRow("科目", subLabel));

        final EditText eStart = numField(st);
        final EditText eEnd = numField(en);
        LinearLayout timeRow = row();
        timeRow.addView(eStart, new LinearLayout.LayoutParams(dp(88), ViewGroup.LayoutParams.WRAP_CONTENT));
        timeRow.addView(tv(" 至 ", 13, C_SUB, false));
        timeRow.addView(eEnd, new LinearLayout.LayoutParams(dp(88), ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(fieldRow("时间", timeRow));

        final TextView onLabel = tv(on[0] ? "开" : "关", 15, on[0] ? C_ACCENT : C_SUB, true);
        onLabel.setPadding(0, dp(10), dp(18), dp(10));
        onLabel.setOnClickListener(v -> {
            on[0] = !on[0];
            onLabel.setText(on[0] ? "开" : "关");
            onLabel.setTextColor(on[0] ? C_ACCENT : C_SUB);
        });
        final EditText eLead = numField(String.valueOf(lead));
        LinearLayout rmRow = row();
        rmRow.setGravity(Gravity.CENTER_VERTICAL);
        rmRow.addView(onLabel);
        rmRow.addView(tv("提前 ", 13, C_SUB, false));
        rmRow.addView(eLead, new LinearLayout.LayoutParams(dp(56), ViewGroup.LayoutParams.WRAP_CONTENT));
        rmRow.addView(tv(" 分钟", 13, C_SUB, false));
        box.addView(fieldRow("提醒", rmRow));

        final EditText eNote = new EditText(this);
        eNote.setText(note);
        eNote.setHint("比如：带练习册 / 换到实验室");
        eNote.setTextSize(14);
        eNote.setSingleLine(true);
        box.addView(fieldRow("备注", eNote));

        String title = (isOv ? iso : "第" + store.targetWeek() + "周") + " · " + Store.DAY_NAMES[day]
                + " · " + periodName(pid) + (isOv ? " · 临时更改" : "");

        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(box)
                .setPositiveButton("保存", null)
                .setNegativeButton("取消", null);
        if (isOv) {
            b.setNeutralButton("撤销临时更改", (d, w) -> {
                store.removeOverride(iso, pid);
                afterEdit();
            });
        } else {
            b.setNeutralButton("清空", (d, w) -> {
                store.sch.clearCell(store.targetWeek(), day, pid);
                afterEdit();
            });
        }
        AlertDialog dlg = b.create();
        dlg.setOnShowListener(sv -> dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            boolean ok = saveCell(day, pid, iso, sid[0],
                    eStart.getText().toString().trim(), eEnd.getText().toString().trim(),
                    on[0], parseInt(eLead.getText().toString(), 5), eNote.getText().toString().trim());
            if (ok) dlg.dismiss();
        }));
        dlg.show();
    }

    boolean saveCell(int day, String pid, String iso, String sid, String st, String en,
                     boolean on, int lead, String note) {
        if (!validHm(st) || !validHm(en)) {
            toast("时间要写成 08:10 这种");
            return false;
        }
        if (iso != null) {
            if (sid.isEmpty()) {
                toast("临时更改还没选科目");
                return false;
            }
            store.putOverride(iso, pid, sid, st, en, on, lead, note);
        } else {
            if (sid.isEmpty()) store.sch.clearCell(store.targetWeek(), day, pid);
            else store.sch.setCell(store.targetWeek(), day, pid, sid, st, en, on, lead, note);
        }
        afterEdit();
        return true;
    }

    boolean validHm(String s) {
        return s.matches("^([01]?\\d|2[0-3]):[0-5]\\d$");
    }

    int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return def;
        }
    }

    EditText numField(String val) {
        EditText e = new EditText(this);
        e.setText(val);
        e.setTextSize(14);
        e.setSingleLine(true);
        e.setGravity(Gravity.CENTER);
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        return e;
    }

    LinearLayout fieldRow(String label, View v) {
        LinearLayout r = row();
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(4), 0, dp(4));
        TextView l = tv(label, 13, C_SUB, false);
        l.setWidth(dp(44));
        r.addView(l);
        r.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return r;
    }

    String currSubjectName(String sid) {
        JSONObject s = store.subjectById(sid);
        return s == null ? "点这里选科目" : s.optString("name") + "（换）";
    }

    /** 选科目，写回 sid[0] 并刷新文字。 */
    void pickSubjectFor(final String[] sid, final TextView label) {
        JSONArray subs = store.subjects();
        final List<String> names = new ArrayList<String>();
        final List<String> ids = new ArrayList<String>();
        names.add("新建科目…");
        ids.add("");
        for (int i = 0; i < subs.length(); i++) {
            JSONObject s = subs.optJSONObject(i);
            if (s == null) continue;
            names.add(s.optString("name"));
            ids.add(s.optString("id"));
        }
        new AlertDialog.Builder(this)
                .setTitle("选科目")
                .setItems(names.toArray(new String[0]), (d, which) -> {
                    String id = ids.get(which);
                    if ("".equals(id)) {
                        prompt("新科目名称", "", name -> {
                            JSONObject s = new JSONObject();
                            try {
                                String nid = Store.uid();
                                s.put("id", nid);
                                s.put("name", name);
                                s.put("color", Store.PALETTE[store.subjects().length() % Store.PALETTE.length]);
                                store.state.getJSONArray("subjects").put(s);
                                sid[0] = nid;
                                label.setText(currSubjectName(nid));
                            } catch (Exception ignored) {
                            }
                        });
                    } else {
                        sid[0] = id;
                        label.setText(currSubjectName(id));
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    String periodName(String pid) {
        JSONArray ps = store.periods();
        for (int i = 0; i < ps.length(); i++) {
            JSONObject p = ps.optJSONObject(i);
            if (p != null && p.optString("id").equals(pid)) return p.optString("name");
        }
        return "";
    }

    void addSubject(String name, Integer day, String periodId) {
        try {
            JSONObject s = new JSONObject();
            String id = Store.uid();
            s.put("id", id);
            s.put("name", name);
            s.put("color", Store.PALETTE[store.subjects().length() % Store.PALETTE.length]);
            store.state.getJSONArray("subjects").put(s);
            if (periodId != null && day != null) store.setCell(day, periodId, id, this);
            else store.save(this);
            afterEdit();
        } catch (Exception e) {
            toast("保存失败");
        }
    }

    void afterEdit() {
        store.save(this);
        scheduleReminders();
        if (store != null && store.sch != null) store.sch.clearDateCache();
        render();
    }

    /* ================= 设置 ================= */

    View buildSettings() {
        ScrollView sv = new ScrollView(this);
        LinearLayout list = col();
        list.setPadding(dp(14), dp(8), dp(14), dp(30));

        // 识别
        LinearLayout idCard = card();
        idCard.addView(sectionTitle("照片识别"));
        idCard.addView(subNote("拍课表照片 → 自动认成表格。离线完成，不联网；认不出会显示原始文字。"));
        LinearLayout btns = row();
        TextView b1 = actionBtn("切格识别（新）", true);
        b1.setOnClickListener(v -> openGridImport());
        TextView b2 = actionBtn("粘贴文字导入", false);
        b2.setOnClickListener(v -> pastePanel());
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, dp(42));
        bp.weight = 1;
        btns.addView(b1, bp);
        LinearLayout.LayoutParams bp2 = new LinearLayout.LayoutParams(0, dp(42));
        bp2.weight = 1;
        bp2.leftMargin = dp(8);
        btns.addView(b2, bp2);
        idCard.addView(btns);
        list.addView(idCard);
        addSpace(list, 10);

        // 识别引擎自检：这里的指纹能直接对上仓库 SHA256SUMS 的前 4 字节
        LinearLayout engCard = card();
        engCard.addView(sectionTitle("识别引擎"));
        final TextView engNote = subNote("检测中…");
        engCard.addView(engNote);
        list.addView(engCard);
        addSpace(list, 10);

        // 上课提醒：Android 12+ 精确闹钟要用户单独授权，没授权系统会把提醒往后挪
        LinearLayout remCard = card();
        remCard.addView(sectionTitle("上课提醒"));
        final TextView remNote = subNote("检测中…");
        remCard.addView(remNote);
        final TextView remBtn = actionBtn("去授权精确提醒", false);
        remBtn.setVisibility(View.GONE);
        remCard.addView(remBtn);
        list.addView(remCard);
        addSpace(list, 10);
        Runnable refreshRem = new Runnable() {
            @Override
            public void run() {
                if (Build.VERSION.SDK_INT < 31) {
                    remNote.setText("精确提醒：当前系统无需单独授权，到点即响。");
                    remBtn.setVisibility(View.GONE);
                    return;
                }
                boolean ok = true;
                try {
                    AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
                    ok = am != null && am.canScheduleExactAlarms();
                } catch (Throwable ignored) {
                }
                if (ok) {
                    remNote.setText("精确提醒：已授权，到点准时响。");
                    remBtn.setVisibility(View.GONE);
                } else {
                    remNote.setText("精确提醒：未授权。系统会把提醒往后挪几分钟到几十分钟，不授权就是不准点。");
                    remBtn.setVisibility(View.VISIBLE);
                }
            }
        };
        refreshRem.run();
        remBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.parse("package:" + getPackageName())));
                } catch (Throwable t) {
                    toast("这个系统没有该入口，去系统设置里找「闹钟和提醒」");
                }
            }
        });

        Thread engT = new Thread(new Runnable() {
            @Override
            public void run() {
                String txt;
                try {
                    CellOcr.init(getApplicationContext());
                    if ("tflite".equals(CellOcr.engineName())) {
                        txt = "单格识别：自训模型（" + CellOcr.modelTag() + "）\n"
                                + "整表识别：ML Kit 中文（内置，不联网）";
                    } else {
                        txt = "单格识别：ML Kit 兜底（" + CellOcr.engineName() + "）\n"
                                + "模型：" + CellOcr.modelTag()
                                + (CellOcr.loadError().isEmpty() ? "" : "\n降级原因：" + CellOcr.loadError());
                    }
                } catch (Throwable t) {
                    txt = "检测失败：" + t.getClass().getSimpleName() + ": " + t.getMessage();
                }
                final String out = txt;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        // Activity 已经销毁时别再碰 View，否则整条链把 Activity 拖住不释放
                        if (isFinishing() || isDestroyed()) return;
                        engNote.setText(out);
                    }
                });
            }
        }, "kcb-engine-check");
        engT.setDaemon(true);
        engT.start();

        // 作息表
        LinearLayout pfCard = card();
        pfCard.addView(sectionTitle("作息表"));
        JSONObject p = store.activeProfile();
        pfCard.addView(subNote("当前：" + (p == null ? "无" : p.optString("name")) + " · 共 " + store.periods().length() + " 节"));
        LinearLayout pfRow = row();
        TextView sw = actionBtn("切换 / 新建", false);
        sw.setOnClickListener(v -> switchProfile());
        TextView rn = actionBtn("重命名", false);
        rn.setOnClickListener(v -> {
            JSONObject cp = store.activeProfile();
            if (cp == null) return;
            prompt("作息表名称", cp.optString("name"), name -> {
                try {
                    cp.put("name", name);
                } catch (Exception ignored) {
                }
                afterEdit();
            });
        });
        LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0, dp(42));
        p1.weight = 1;
        pfRow.addView(sw, p1);
        LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(0, dp(42));
        p2.weight = 1;
        p2.leftMargin = dp(8);
        pfRow.addView(rn, p2);
        pfCard.addView(pfRow);
        list.addView(pfCard);
        addSpace(list, 10);

        // 节次
        LinearLayout perCard = card();
        perCard.addView(sectionTitle("节次"));
        JSONArray ps = store.periods();
        for (int i = 0; i < ps.length(); i++) {
            final JSONObject po = ps.optJSONObject(i);
            if (po == null) continue;
            LinearLayout r = row();
            r.setPadding(0, dp(6), 0, dp(6));
            LinearLayout texts = col();
            texts.addView(tv(po.optString("name"), 14, C_TEXT, false));
            texts.addView(tv(po.optString("start") + " - " + po.optString("end")
                    + ("break".equals(po.optString("kind")) ? " · 休息" : ""), 11, C_SUB, false));
            r.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView edit = tv("改", 13, C_ACCENT, false);
            edit.setPadding(dp(10), dp(6), dp(10), dp(6));
            edit.setOnClickListener(v -> editPeriod(po));
            r.addView(edit);
            TextView del = tv("删", 13, 0xFFE0654F, false);
            del.setPadding(dp(10), dp(6), dp(4), dp(6));
            del.setOnClickListener(v -> confirm("删除节次「" + po.optString("name") + "」？", () -> {
                JSONArray arr = store.activeProfile().optJSONArray("periods");
                JSONArray out = new JSONArray();
                for (int k = 0; k < arr.length(); k++) {
                    JSONObject o = arr.optJSONObject(k);
                    if (o != null && !o.optString("id").equals(po.optString("id"))) out.put(o);
                }
                try {
                    store.activeProfile().put("periods", out);
                } catch (Exception ignored) {
                }
                afterEdit();
            }));
            r.addView(del);
            perCard.addView(r);
            if (i < ps.length() - 1) {
                View ln = new View(this);
                ln.setBackgroundColor(C_LINE);
                perCard.addView(ln, lp(-1, 1));
            }
        }
        TextView addP = actionBtn("＋ 添加节次", false);
        addP.setOnClickListener(v -> editPeriod(null));
        perCard.addView(addP);
        list.addView(perCard);
        addSpace(list, 10);

        // 科目
        LinearLayout subCard = card();
        subCard.addView(sectionTitle("科目"));
        JSONArray subs = store.subjects();
        for (int i = 0; i < subs.length(); i++) {
            final JSONObject s = subs.optJSONObject(i);
            if (s == null) continue;
            LinearLayout r = row();
            r.setPadding(0, dp(6), 0, dp(6));
            View dot = new View(this);
            dot.setBackground(box(parseColor(s.optString("color", "#4A7CF7")), 5));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(10), dp(10));
            dlp.rightMargin = dp(8);
            r.addView(dot, dlp);
            r.addView(tv(s.optString("name"), 14, C_TEXT, false),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView edit = tv("改", 13, C_ACCENT, false);
            edit.setPadding(dp(10), dp(6), dp(10), dp(6));
            edit.setOnClickListener(v -> editSubject(s));
            r.addView(edit);
            TextView del = tv("删", 13, 0xFFE0654F, false);
            del.setPadding(dp(10), dp(6), dp(4), dp(6));
            del.setOnClickListener(v -> confirm("删除科目「" + s.optString("name") + "」？已排的课会清空。", () -> {
                try {
                    JSONArray arr = store.state.getJSONArray("subjects");
                    JSONArray out = new JSONArray();
                    for (int k = 0; k < arr.length(); k++) {
                        JSONObject o = arr.optJSONObject(k);
                        if (o != null && !o.optString("id").equals(s.optString("id"))) out.put(o);
                    }
                    store.state.put("subjects", out);
                    cleanLessons(s.optString("id"));
                } catch (Exception ignored) {
                }
                afterEdit();
            }));
            r.addView(del);
            subCard.addView(r);
        }
        LinearLayout bulkRow = row();
        TextView bulk = actionBtn("批量删除科目", false);
        bulk.setOnClickListener(v -> manageSubjects());
        bulkRow.addView(bulk, lp(-1, 42));
        subCard.addView(bulkRow);
        TextView addS = actionBtn("＋ 添加科目", false);
        addS.setOnClickListener(v -> prompt("科目名称", "", name -> addSubject(name, null, null)));
        subCard.addView(addS);
        list.addView(subCard);
        addSpace(list, 10);

        // 周次
        LinearLayout wkCard = card();
        wkCard.addView(sectionTitle("周次"));
        LinearLayout wr = row();
        wr.setPadding(0, dp(6), 0, dp(6));
        LinearLayout wt = col();
        wt.addView(tv("开学日（第1周周一）", 14, C_TEXT, false));
        wt.addView(tv(store.state.optString("termStart", ""), 11, C_SUB, false));
        wr.addView(wt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView we = tv("改", 13, C_ACCENT, false);
        we.setPadding(dp(10), dp(6), dp(6), dp(6));
        we.setOnClickListener(v -> pickTermStart());
        wr.addView(we);
        wkCard.addView(wr);

        LinearLayout cr = row();
        cr.setPadding(0, dp(6), 0, dp(6));
        cr.addView(tv("循环周数（几周一换）", 14, C_TEXT, false),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        cr.addView(tv(store.sch.cycle() + " 周", 13, C_ACCENT, false));
        cr.setOnClickListener(v -> editCycle());
        wkCard.addView(cr);

        LinearLayout mr = row();
        mr.setPadding(0, dp(6), 0, dp(6));
        mr.addView(tv("分周方式", 14, C_TEXT, false),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        mr.addView(tv(weekModeLabel(), 13, C_ACCENT, false));
        mr.setOnClickListener(v -> {
            String m = store.state.optString("weekMode", "auto");
            if ("auto".equals(m)) setString("weekMode", "1");
            else if ("1".equals(m)) setString("weekMode", "2");
            else setString("weekMode", "auto");
            render();
        });
        wkCard.addView(mr);
        list.addView(wkCard);
        addSpace(list, 10);

        // 提醒
        LinearLayout rmCard = card();
        rmCard.addView(sectionTitle("上课提醒"));
        JSONObject rj = store.state.optJSONObject("remind");
        boolean rOn = rj == null || rj.optBoolean("enabled", true);
        int lead = rj == null ? 5 : rj.optInt("lead", 5);
        LinearLayout rr = row();
        rr.setPadding(0, dp(6), 0, dp(6));
        rr.addView(tv("提前提醒", 14, C_TEXT, false),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        rr.addView(tv((rOn ? "开" : "关") + " · 提前 " + lead + " 分钟", 13, rOn ? C_ACCENT : C_SUB, false));
        rr.setOnClickListener(v -> reminderDialog());
        rmCard.addView(rr);
        list.addView(rmCard);
        addSpace(list, 10);

        // 数据
        LinearLayout dc = card();
        dc.addView(sectionTitle("数据"));
        LinearLayout dr = row();
        TextView ex = actionBtn("导出 .kcb", false);
        ex.setOnClickListener(v -> exportKcb());
        TextView im = actionBtn("导入 .kcb", false);
        im.setOnClickListener(v -> importKcb());
        LinearLayout.LayoutParams d1 = new LinearLayout.LayoutParams(0, dp(42));
        d1.weight = 1;
        dr.addView(ex, d1);
        LinearLayout.LayoutParams d2 = new LinearLayout.LayoutParams(0, dp(42));
        d2.weight = 1;
        d2.leftMargin = dp(8);
        dr.addView(im, d2);
        dc.addView(dr);
        TextView clr = actionBtn("清空全部课程", false);
        clr.setOnClickListener(v -> confirm("清空所有周的课程和临时更改？科目和节次保留。", () -> {
            try {
                JSONArray ws = store.state.getJSONArray("weeks");
                for (int i = 0; i < ws.length(); i++) {
                    JSONObject w = ws.optJSONObject(i);
                    if (w != null) w.put("days", new JSONObject());
                }
                store.state.put("overrides", new JSONArray());
            } catch (Exception ignored) {
            }
            afterEdit();
        }));
        dc.addView(clr);
        TextView clrOv = actionBtn("清空临时更改", false);
        clrOv.setOnClickListener(v -> confirm("删掉所有临时更改？（循环模板不受影响）", () -> {
            try {
                store.state.put("overrides", new JSONArray());
            } catch (Exception ignored) {
            }
            afterEdit();
        }));
        dc.addView(clrOv);
        list.addView(dc);

        sv.addView(list);
        return sv;
    }

    String weekModeLabel() {
        String m = store.state.optString("weekMode", "auto");
        if ("1".equals(m)) return "固定第1周";
        if ("2".equals(m)) return "固定第2周";
        return "跟随开学日";
    }

    void setString(String key, String v) {
        try {
            store.state.put(key, v);
        } catch (Exception ignored) {
        }
        afterEdit();
    }

    TextView sectionTitle(String s) {
        TextView t = tv(s, 15, C_TEXT, true);
        t.setPadding(0, 0, 0, dp(6));
        return t;
    }

    TextView subNote(String s) {
        TextView t = tv(s, 12, C_SUB, false);
        t.setPadding(0, 0, 0, dp(8));
        t.setLineSpacing(dp(3), 1f);
        return t;
    }

    TextView actionBtn(String text, boolean primary) {
        TextView t = tv(text, 14, primary ? Color.WHITE : C_TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setBackground(box(primary ? C_ACCENT : C_SOFT, 10));
        t.setPadding(dp(10), dp(10), dp(10), dp(10));
        return t;
    }

    void cleanLessons(String subjectId) {
        try {
            for (int w = 1; w <= store.sch.cycle(); w++) {
                JSONObject week = store.sch.week(w);
                JSONObject days = week.optJSONObject("days");
                if (days == null) continue;
                java.util.Iterator<String> dit = days.keys();
                List<String> dayKeys = new ArrayList<String>();
                while (dit.hasNext()) dayKeys.add(dit.next());
                for (String dk : dayKeys) {
                    JSONObject row = days.optJSONObject(dk);
                    if (row == null) continue;
                    java.util.Iterator<String> kit = row.keys();
                    List<String> rm = new ArrayList<String>();
                    while (kit.hasNext()) {
                        String k = kit.next();
                        JSONObject c = row.optJSONObject(k);
                        if (c != null && subjectId.equals(c.optString("s"))) rm.add(k);
                    }
                    for (String k : rm) row.remove(k);
                }
            }
            JSONArray ov = store.sch.overrides();
            for (int i = ov.length() - 1; i >= 0; i--) {
                JSONObject o = ov.optJSONObject(i);
                if (o != null && subjectId.equals(o.optString("s"))) ov.remove(i);
            }
        } catch (Exception ignored) {
        }
    }

    /** 某科目被多少节课引用（模板周 + 临时更改）。 */
    int countUsed(String sid) {
        int n = 0;
        try {
            for (int w = 1; w <= store.sch.cycle(); w++) {
                JSONObject week = store.sch.week(w);
                JSONObject days = week.optJSONObject("days");
                if (days == null) continue;
                java.util.Iterator<String> dit = days.keys();
                List<String> dayKeys = new ArrayList<String>();
                while (dit.hasNext()) dayKeys.add(dit.next());
                for (String dk : dayKeys) {
                    JSONObject row = days.optJSONObject(dk);
                    if (row == null) continue;
                    java.util.Iterator<String> kit = row.keys();
                    List<String> pids = new ArrayList<String>();
                    while (kit.hasNext()) pids.add(kit.next());
                    for (String pid : pids) {
                        JSONObject c = row.optJSONObject(pid);
                        if (c != null && sid.equals(c.optString("s", ""))) n++;
                    }
                }
            }
            JSONArray ov = store.sch.overrides();
            for (int i = 0; i < ov.length(); i++) {
                JSONObject o = ov.optJSONObject(i);
                if (o != null && sid.equals(o.optString("s", ""))) n++;
            }
        } catch (Exception ignored) {
        }
        return n;
    }

    boolean isDefaultSubject(String name) {
        for (String d : Store.DEFAULT_SUBJECTS) if (d.equals(name)) return true;
        return false;
    }

    /** 多选批量删除非标准科目；标准科目不进列表，已排课的格子随科目清空。 */
    void manageSubjects() {
        JSONArray subs = store.subjects();
        List<String> sidList = new ArrayList<String>();
        List<String> labels = new ArrayList<String>();
        for (int i = 0; i < subs.length(); i++) {
            JSONObject s = subs.optJSONObject(i);
            if (s == null) continue;
            String name = s.optString("name", "");
            if (isDefaultSubject(name)) continue;
            sidList.add(s.optString("id"));
            int n = countUsed(s.optString("id"));
            labels.add(name + (n > 0 ? "（已排 " + n + " 节）" : "（未排课）"));
        }
        if (sidList.isEmpty()) {
            toast("没有可批量删除的科目");
            return;
        }
        final boolean[] checked = new boolean[sidList.size()];
        new AlertDialog.Builder(this)
                .setTitle("批量删除科目（标准科目不可删）")
                .setMultiChoiceItems(labels.toArray(new String[0]), checked,
                        (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("删除勾选", (d, w) -> {
                    List<String> rm = new ArrayList<String>();
                    for (int i = 0; i < sidList.size(); i++) if (checked[i]) rm.add(sidList.get(i));
                    if (rm.isEmpty()) { toast("没勾选任何科目"); return; }
                    confirm("删除 " + rm.size() + " 个科目？已排的课会一并清空。", () -> {
                        try {
                            JSONArray arr = store.state.getJSONArray("subjects");
                            JSONArray out = new JSONArray();
                            for (int k = 0; k < arr.length(); k++) {
                                JSONObject o = arr.optJSONObject(k);
                                if (o == null) continue;
                                if (rm.contains(o.optString("id"))) cleanLessons(o.optString("id"));
                                else out.put(o);
                            }
                            store.state.put("subjects", out);
                        } catch (Exception ignored) {
                        }
                        afterEdit();
                        toast("已删除 " + rm.size() + " 个科目");
                    });
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /* ================= 弹窗工具 ================= */

    interface OnText {
        void on(String s);
    }

    interface OnOk {
        void run();
    }

    void prompt(String title, String value, OnText cb) {
        EditText e = new EditText(this);
        e.setText(value);
        e.setSelection(e.getText().length());
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(e);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(wrap)
                .setPositiveButton("确定", (d, w) -> {
                    String s = e.getText().toString().trim();
                    if (!s.isEmpty()) cb.on(s);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    void confirm(String msg, OnOk cb) {
        new AlertDialog.Builder(this)
                .setMessage(msg)
                .setPositiveButton("确定", (d, w) -> cb.run())
                .setNegativeButton("取消", null)
                .show();
    }

    void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    void editPeriod(final JSONObject period) {
        LinearLayout form = col();
        form.setPadding(dp(20), dp(10), dp(20), 0);
        EditText name = new EditText(this);
        name.setHint("名称，如 第1节");
        EditText start = new EditText(this);
        start.setHint("开始 08:10");
        EditText end = new EditText(this);
        end.setHint("结束 08:55");
        EditText kind = new EditText(this);
        kind.setHint("类型：课 / 休息");
        if (period != null) {
            name.setText(period.optString("name"));
            start.setText(period.optString("start"));
            end.setText(period.optString("end"));
            kind.setText("break".equals(period.optString("kind")) ? "休息" : "课");
        } else {
            kind.setText("课");
            JSONArray ps = store.periods();
            if (ps.length() > 0) {
                JSONObject last = ps.optJSONObject(ps.length() - 1);
                if (last != null) {
                    String e2 = last.optString("end");
                    int m = Store.toMin(e2) + 10;
                    start.setText(String.format(Locale.US, "%02d:%02d", (m / 60) % 24, m % 60));
                    end.setText(String.format(Locale.US, "%02d:%02d", ((m + 45) / 60) % 24, (m + 45) % 60));
                }
            }
        }
        form.addView(name);
        form.addView(start);
        form.addView(end);
        form.addView(kind);
        new AlertDialog.Builder(this)
                .setTitle(period == null ? "添加节次" : "修改节次")
                .setView(form)
                .setPositiveButton("保存", (d, w) -> {
                    String n = name.getText().toString().trim();
                    String s = start.getText().toString().trim();
                    String e3 = end.getText().toString().trim();
                    if (n.isEmpty() || s.isEmpty() || e3.isEmpty()) {
                        toast("名称和时间都要填");
                        return;
                    }
                    try {
                        JSONObject o = period;
                        if (o == null) {
                            o = new JSONObject();
                            o.put("id", Store.uid());
                            o.put("remind", true);
                            store.activeProfile().getJSONArray("periods").put(o);
                        }
                        o.put("name", n);
                        o.put("start", s);
                        o.put("end", e3);
                        o.put("kind", kind.getText().toString().contains("休息") ? "break" : "lesson");
                    } catch (Exception ex) {
                        toast("保存失败");
                    }
                    afterEdit();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    void editSubject(final JSONObject sub) {
        LinearLayout form = col();
        form.setPadding(dp(20), dp(10), dp(20), 0);
        final EditText name = new EditText(this);
        name.setText(sub.optString("name"));
        final EditText color = new EditText(this);
        color.setText(sub.optString("color", "#4A7CF7"));
        color.setHint("颜色 #4A7CF7");
        form.addView(name);
        form.addView(color);
        new AlertDialog.Builder(this)
                .setTitle("修改科目")
                .setView(form)
                .setPositiveButton("保存", (d, w) -> {
                    try {
                        String n = name.getText().toString().trim();
                        if (!n.isEmpty()) sub.put("name", n);
                        sub.put("color", color.getText().toString().trim());
                    } catch (Exception ignored) {
                    }
                    afterEdit();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    void pickTermStart() {
        Calendar c = Calendar.getInstance();
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            Date d = f.parse(store.state.optString("termStart", ""));
            if (d != null) c.setTime(d);
        } catch (Exception ignored) {
        }
        new DatePickerDialog(this, (view, y, m, d) -> {
            Calendar t = Calendar.getInstance();
            t.set(y, m, d);
            setString("termStart", Store.isoDate(t.getTime()));
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show();
    }

    void reminderDialog() {
        JSONObject rj = store.state.optJSONObject("remind");
        boolean on = rj == null || rj.optBoolean("enabled", true);
        int lead = rj == null ? 5 : rj.optInt("lead", 5);
        String[] items = {"关闭提醒", "提前 5 分钟", "提前 10 分钟", "提前 15 分钟"};
        new AlertDialog.Builder(this)
                .setTitle(on ? "上课提醒：开" : "上课提醒：关")
                .setItems(items, (d, which) -> {
                    try {
                        JSONObject r = store.state.optJSONObject("remind");
                        if (r == null) {
                            r = new JSONObject();
                            store.state.put("remind", r);
                        }
                        if (which == 0) {
                            r.put("enabled", false);
                        } else {
                            r.put("enabled", true);
                            r.put("lead", which == 1 ? 5 : which == 2 ? 10 : 15);
                        }
                    } catch (Exception ignored) {
                    }
                    afterEdit();
                })
                .show();
    }

    void switchProfile() {
        JSONArray ps = store.profiles();
        final List<String> names = new ArrayList<String>();
        names.add("＋ 新建作息表");
        for (int i = 0; i < ps.length(); i++) {
            JSONObject p = ps.optJSONObject(i);
            names.add(p == null ? "" : p.optString("name"));
        }
        new AlertDialog.Builder(this)
                .setTitle("作息表")
                .setItems(names.toArray(new String[0]), (d, which) -> {
                    if (which == 0) {
                        prompt("新作息表名称", "", name -> {
                            try {
                                JSONObject p = new JSONObject();
                                String id = Store.uid();
                                p.put("id", id);
                                p.put("name", name);
                                JSONArray arr = new JSONArray();
                                JSONArray cur = store.periods();
                                for (int i = 0; i < cur.length(); i++) {
                                    JSONObject o = cur.optJSONObject(i);
                                    if (o == null) continue;
                                    JSONObject cp = new JSONObject(o.toString());
                                    cp.put("id", Store.uid());
                                    arr.put(cp);
                                }
                                p.put("periods", arr);
                                store.profiles().put(p);
                                store.state.put("activeProfile", id);
                            } catch (Exception ignored) {
                            }
                            afterEdit();
                        });
                    } else {
                        JSONObject p = ps.optJSONObject(which - 1);
                        if (p == null) return;
                        try {
                            store.state.put("activeProfile", p.optString("id"));
                        } catch (Exception ignored) {
                        }
                        afterEdit();
                    }
                })
                .show();
    }

    /* ================= 识别 ================= */

    /** 切格 + 逐格识别（模块 A + B），结果写回后由 onResume 刷新 */
    void openGridImport() {
        try {
            startActivity(new Intent(this, ImportActivity.class));
        } catch (Exception e) {
            toast("打不开切格页：" + e.getMessage());
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (ImportActivity.DIRTY) {
            ImportActivity.DIRTY = false;
            store = Store.load(this);
            render();
        }
    }

    void pickImageForOcr() {
        Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        it.addCategory(Intent.CATEGORY_OPENABLE);
        it.setType("image/*");
        try {
            startActivityForResult(it, REQ_OCR);
        } catch (ActivityNotFoundException e) {
            toast("这台设备没有图片选择器");
        }
    }

    void runOcr(final Uri uri) {
        final ProgressDialog pd = new ProgressDialog(this);
        pd.setMessage("正在识别，会跑两三次比对，等一下…");
        pd.setCancelable(true);
        pd.setOnCancelListener(dd -> {
            if (ocrToken != null) ocrToken.cancel();
        });
        pd.show();
        final Ocr.Token token = new Ocr.Token();
        ocrToken = token;
        new Thread(() -> {
            String json = null;
            String err = null;
            try {
                json = Ocr.recognize(getApplicationContext(), uri, token);
            } catch (Throwable t) {
                err = t.getClass().getSimpleName() + ": " + t.getMessage();
            }
            final String fj = json;
            final String fe = err;
            runOnUiThread(() -> {
                try {
                    pd.dismiss();
                } catch (Exception ignored) {
                }
                // Activity 已经销毁（旋转/切后台/返回）时不要再碰 UI，否则 BadTokenException
                if (isFinishing() || isDestroyed()) return;
                if (token.isCancelled()) {
                    toast("已取消识别");
                    return;
                }
                if (fe != null || fj == null) {
                    showRaw("识别引擎出错", fe == null ? "没有返回结果" : fe, "");
                    return;
                }
                OcrParser.Draft d = OcrParser.fromOcr(fj);
                String raw = OcrParser.rawText(fj);
                if (d == null) {
                    showRaw("没排成表格", "识别到的文字如下。可以复制后点「粘贴文字导入」手动整理。", raw);
                } else {
                    confirmDraft(d);
                }
            });
        }).start();
    }

    void showRaw(String title, String msg, final String raw) {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = col();
        box.setPadding(dp(20), dp(8), dp(20), dp(8));
        TextView t = tv(msg + (raw.isEmpty() ? "" : "\n\n" + raw), 13, C_TEXT, false);
        t.setTextIsSelectable(true);
        box.addView(t);
        sv.addView(box);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(sv)
                .setPositiveButton("粘贴文字导入", (dd, w) -> pastePanel())
                .setNegativeButton("关闭", null)
                .show();
    }

    void confirmDraft(final OcrParser.Draft d) {
        new AlertDialog.Builder(this)
                .setTitle("识别到 " + d.summary)
                .setItems(new String[]{"覆盖并清空当前课表（所有周）"}, (dd, which) -> applyDraft(d, false))
                .setNegativeButton("取消", null)
                .show();
    }

    void applyDraft(OcrParser.Draft d, boolean newProfile) {
        try {
            JSONArray periods = store.sch.periods();

            // 1) 建「节次名 → id」映射，跳过 break 行（大课间/午休/晚餐活动不该被写成课）
            java.util.HashMap<String, String> byName = new java.util.HashMap<>();
            java.util.ArrayList<JSONObject> lessons = new java.util.ArrayList<>();
            for (int i = 0; i < periods.length(); i++) {
                JSONObject p = periods.optJSONObject(i);
                if (p == null) continue;
                if ("break".equals(p.optString("kind"))) continue;
                lessons.add(p);
                String nm = p.optString("name", "").trim();
                if (!nm.isEmpty()) byName.put(nm, p.optString("id"));
            }

            // 2) 先清空：按钮写的是「覆盖并清空当前课表（所有周）」，代码就得这么做
            JSONArray ws = store.state.getJSONArray("weeks");
            for (int i = 0; i < ws.length(); i++) {
                JSONObject wk = ws.optJSONObject(i);
                if (wk != null) wk.put("days", new JSONObject());
            }

            int lead = store.state.optJSONObject("remind") == null ? 5
                    : store.state.optJSONObject("remind").optInt("lead", 5);
            JSONArray subjectsArr = store.state.getJSONArray("subjects");

            for (int i = 0; i < d.periods.length(); i++) {
                JSONObject src = d.periods.optJSONObject(i);
                String pname = src == null ? "" : src.optString("name", "").trim();
                String pid = pname.isEmpty() ? null : byName.get(pname);
                JSONObject per = null;

                if (pid != null) {
                    for (int k = 0; k < lessons.size(); k++) {
                        if (pid.equals(lessons.get(k).optString("id"))) {
                            per = lessons.get(k);
                            break;
                        }
                    }
                }
                if (per == null && i < lessons.size()) {
                    // 名字对不上（如「第一节」vs「第1节」）：退回按下标取非 break 节次
                    per = lessons.get(i);
                    pid = per.optString("id");
                }
                if (per == null) {
                    // 位置也不够：新建一个真实节次，别再往 break 行上写
                    per = new JSONObject();
                    pid = Store.uidUniq(store.state);
                    per.put("id", pid);
                    per.put("name", pname.isEmpty() ? ("第" + (i + 1) + "节") : pname);
                    per.put("start", src == null ? "" : src.optString("start"));
                    per.put("end", src == null ? "" : src.optString("end"));
                    per.put("kind", "lesson");
                    periods.put(per);
                    lessons.add(per);
                    if (!pname.isEmpty()) byName.put(pname, pid);
                }

                String start = per.optString("start", "");
                String end = per.optString("end", "");
                String pidx = String.valueOf(i);

                for (int day = 0; day < 7; day++) {
                    JSONObject rowObj = d.cells.optJSONObject(String.valueOf(day));
                    if (rowObj == null) continue;
                    String name = rowObj.optString(pidx, "");
                    if (name == null || name.isEmpty()) continue;
                    JSONObject sub = store.subjectByName(name);
                    String sid;
                    if (sub == null) {
                        sub = new JSONObject();
                        sid = Store.uidUniq(store.state);
                        sub.put("id", sid);
                        sub.put("name", name);
                        sub.put("color", Store.PALETTE[subjectsArr.length() % Store.PALETTE.length]);
                        subjectsArr.put(sub);
                    } else {
                        sid = sub.optString("id");
                    }
                    for (int w = 1; w <= store.sch.cycle(); w++) {
                        store.sch.setCell(w, day, pid, sid, start, end, true, lead, "");
                    }
                }
            }
            store.save(this);
            scheduleReminders();
            settingsMode = false;
            weekMode = false;
            render();
            toast("已覆盖导入：" + d.summary);
        } catch (Exception e) {
            toast("导入失败：" + e.getMessage());
        }
    }

    void pastePanel() {
        EditText e = new EditText(this);
        e.setHint("一行一节，例如：\n一 数学 数学 物理 外语 外语\n二 语文 语文 数学 地理 历史\n表头写：星期一 星期二 星期三 星期四 星期五");
        e.setMinLines(6);
        e.setGravity(Gravity.TOP | Gravity.START);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        ScrollView sv = new ScrollView(this);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(16), dp(8), dp(16), 0);
        wrap.addView(e);
        sv.addView(wrap);
        new AlertDialog.Builder(this)
                .setTitle("粘贴文字导入")
                .setView(sv)
                .setPositiveButton("识别", (d, w) -> {
                    OcrParser.Draft dr = OcrParser.fromText(e.getText().toString());
                    if (dr == null) {
                        toast("这段文字排不成表格，注意每行开头要有节次、每列要有科目");
                    } else {
                        confirmDraft(dr);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /* ================= 文件 ================= */

    void exportKcb() {
        Intent it = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        it.addCategory(Intent.CATEGORY_OPENABLE);
        // 自定义扩展名必须声明成二进制：声明 text/plain 时，微信/邮件/网盘会按 MIME 给文件名补 .txt，
        // 导出后变成「课程表.kcb.txt」
        it.setType("application/octet-stream");
        it.putExtra(Intent.EXTRA_TITLE, "课程表.kcb");
        try {
            startActivityForResult(it, REQ_EXPORT);
        } catch (ActivityNotFoundException e) {
            toast("没有文件管理器");
        }
    }

    void importKcb() {
        Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        it.addCategory(Intent.CATEGORY_OPENABLE);
        it.setType("*/*");
        try {
            startActivityForResult(it, REQ_IMPORT);
        } catch (ActivityNotFoundException e) {
            toast("没有文件管理器");
        }
    }

    /** 课表文件实际只有几十 KB，4MB 已经宽松；超了直接拒，别把 heap 撑爆 */
    static final int MAX_KCB = 4 * 1024 * 1024;

    String readAll(Uri uri) throws Exception {
        InputStream in = getContentResolver().openInputStream(uri);
        if (in == null) throw new Exception("打不开文件");
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n, total = 0;
        try {
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > MAX_KCB) throw new Exception("文件超过 4MB，不是课表文件");
                bo.write(buf, 0, n);
            }
        } finally {
            try {
                in.close();
            } catch (Exception ignored) {
            }
        }
        return bo.toString("UTF-8");
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (req == REQ_OCR) {
            runOcr(uri);
        } else if (req == REQ_EXPORT) {
            try {
                OutputStream out = getContentResolver().openOutputStream(uri);
                if (out == null) throw new Exception("写不进去");
                out.write(Kcb.build(store.state).getBytes("UTF-8"));
                out.flush();
                out.close();
                toast("已导出");
            } catch (Exception e) {
                toast("导出失败：" + e.getMessage());
            }
        } else if (req == REQ_IMPORT) {
            try {
                Kcb.Result r = Kcb.parse(readAll(uri));
                if (!r.ok) {
                    toast(r.msg);
                    return;
                }
                confirm("导入会替换当前全部数据，继续？", () -> {
                    try {
                        store.state = Schedule.migrate(r.data);
                        store.sch = new Schedule(store.state);
                        store.selWeek = 0;
                        store.save(this);
                        scheduleReminders();
                        render();
                        toast("已导入");
                    } catch (Exception e) {
                        toast("导入失败");
                    }
                });
            } catch (Exception e) {
                toast("读取失败");
            }
        }
    }

    /* ================= 提醒排程 ================= */

    void scheduleReminders() {
        try {
            Reminders.schedule(this,
                    Reminders.plan(store, Reminders.WINDOW_DAYS, Reminders.MAX_ITEMS));
        } catch (Exception ignored) {
        }
    }
}
