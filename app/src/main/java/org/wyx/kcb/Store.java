package org.wyx.kcb;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;

/**
 * 数据层：单张课表 + 循环周 + 临时更改，全部存在一个 JSON 里（SharedPreferences）。
 * 结构见 Schedule。
 */
public class Store {

    public static final String KEY = "kcb-data-v2";
    public static final String LEGACY_KEY = "kcb-data-v1";
    public static final String[] DAY_NAMES = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};
    public static final String[] PALETTE = {
            "#4A7CF7", "#E0674F", "#2FA672", "#B36BE0", "#D9A21B", "#3FA9C9",
            "#C1518E", "#6C7A89", "#5B8C3E", "#8E6BE0", "#D9754A", "#2F8F6B", "#9A6B4A"
    };
    public static final String[][] REF_PERIODS = {
            {"早读", "07:30", "08:00", "lesson"},
            {"第1节", "08:10", "08:55", "lesson"},
            {"第2节", "09:05", "09:50", "lesson"},
            {"大课间", "09:50", "10:15", "break"},
            {"第3节", "10:15", "11:00", "lesson"},
            {"第4节", "11:10", "11:55", "lesson"},
            {"午休", "12:00", "13:50", "break"},
            {"第5节", "14:00", "14:45", "lesson"},
            {"第6节", "14:55", "15:40", "lesson"},
            {"第7节", "15:50", "16:35", "lesson"},
            {"晚餐/活动", "16:35", "18:30", "break"},
            {"晚自习1", "18:40", "19:40", "lesson"},
            {"晚自习2", "19:50", "20:50", "lesson"},
            {"晚自习3", "21:00", "21:50", "lesson"}
    };
    public static final String[] DEFAULT_SUBJECTS = {
            "语文", "数学", "英语", "物理", "化学", "生物", "历史", "地理", "道法", "体育", "音乐", "美术", "自习"
    };

    /** 识别词 → 标准科目；每段首项是标准名，其余是 OCR 可能给出的写法（含残缺/全称/单字） */
    static final String[][] SUBJECT_ALIASES = {
            {"语文", "语文", "语"},
            {"数学", "数学"},
            {"英语", "英语", "外语", "外"},
            {"物理", "物理", "物"},
            {"化学", "化学"},
            {"生物", "生物", "生物学"},
            {"历史", "历史"},
            {"地理", "地理"},
            {"道法", "道法", "道德与法治", "法治", "德与法治"},
            {"体育", "体育", "体育与健康", "体育育与健", "体与康"},
            {"音乐", "音乐"},
            {"美术", "美术"},
            {"自习", "自习"},
    };

    /** 识别词归一化到标准科目名；对不上返回空串，调用方不应把它沉淀成候选科目 */
    public static String normalizeSubject(String raw) {
        if (raw == null) return "";
        String s = raw.trim().replaceAll("\\s+", "");
        if (s.isEmpty()) return "";
        for (String[] a : SUBJECT_ALIASES) {
            for (int k = 1; k < a.length; k++) if (s.equals(a[k])) return a[0];
        }
        for (String[] a : SUBJECT_ALIASES) {
            for (int k = 1; k < a.length; k++) {
                if (a[k].length() >= 2 && s.contains(a[k])) return a[0];
            }
        }
        return "";
    }

    public JSONObject state;
    public Schedule sch;
    /** 正在编辑第几周：0 = 跟随实际周 */
    public int selWeek = 0;

    public static Store load(Context c) {
        Store s = new Store();
        SharedPreferences sp = c.getSharedPreferences("kcb", Context.MODE_PRIVATE);
        JSONObject data = null;
        String raw = sp.getString(KEY, null);
        if (raw == null) raw = sp.getString(LEGACY_KEY, null);
        boolean broken = false;
        if (raw != null) {
            try {
                data = new JSONObject(raw);
            } catch (Exception ignored) {
                broken = true;   // 解析失败：原文先备份，再重建，别直接覆盖
            }
        }
        if (broken && raw != null) {
            try {
                String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
                sp.edit().putString("kcb-data-broken-" + stamp, raw).apply();
                s.brokenBackup = "kcb-data-broken-" + stamp;
            } catch (Exception ignored) {
            }
        }
        JSONObject migrated = null;
        if (data != null) {
            migrated = Schedule.migrate(data);
            // migrate 自己也会吞异常返回空表：原文有 weeks、迁完却没了，也算"丢了"，同样备份
            if (!broken && migrated != null && emptyWeeks(migrated) && !emptyWeeks(data)) {
                broken = true;
                try {
                    String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
                    sp.edit().putString("kcb-data-broken-" + stamp, raw).apply();
                    s.brokenBackup = "kcb-data-broken-" + stamp;
                } catch (Exception ignored) {
                }
                migrated = null;
            }
        }
        s.state = migrated == null ? defaultState() : migrated;
        s.sch = new Schedule(s.state);
        if (migrated == null) s.save(c);
        return s;
    }

    static boolean emptyWeeks(JSONObject o) {
        JSONArray ws = o.optJSONArray("weeks");
        return ws == null || ws.length() == 0;
    }

    public void save(Context c) {
        try {
            c.getSharedPreferences("kcb", Context.MODE_PRIVATE).edit()
                    .putString(KEY, state.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public static String uid() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    /** 损坏数据的备份键名（非空表示本次加载时救过一份原文） */
    public String brokenBackup;

    /** 这个 id 是否已被科目/节次占用 */
    public static boolean idUsed(JSONObject st, String id) {
        if (st == null || id == null) return false;
        JSONArray subs = st.optJSONArray("subjects");
        if (subs != null) {
            for (int i = 0; i < subs.length(); i++) {
                JSONObject o = subs.optJSONObject(i);
                if (o != null && id.equals(o.optString("id"))) return true;
            }
        }
        JSONArray ps = st.optJSONArray("periods");
        if (ps != null) {
            for (int i = 0; i < ps.length(); i++) {
                JSONObject o = ps.optJSONObject(i);
                if (o != null && id.equals(o.optString("id"))) return true;
            }
        }
        return false;
    }

    /** 批量建科目时用：保证不与已有 id 撞车 */
    public static String uidUniq(JSONObject st) {
        for (int k = 0; k < 50; k++) {
            String id = uid();
            if (!idUsed(st, id)) return id;
        }
        return UUID.randomUUID().toString().replace("-", "");
    }

    public static String isoDate(Date d) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(d);
    }

    /** "HH:mm" → 一天中的分钟数，解析失败返回 0 */
    public static int toMin(String hm) {
        try {
            String[] a = hm.trim().split(":");
            if (a.length < 2) return 0;
            int h = Integer.parseInt(a[0].trim());
            int m = Integer.parseInt(a[1].trim());
            return Math.max(0, Math.min(24 * 60, h * 60 + m));
        } catch (Exception e) {
            return 0;
        }
    }

    public static String fromMin(int min) {
        int m = Math.max(0, Math.min(24 * 60, min));
        return String.format(Locale.US, "%02d:%02d", m / 60, m % 60);
    }

    public static long startOfDay(Date d) {
        Calendar c = Calendar.getInstance();
        c.setTime(d);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    public static JSONObject defaultState() {
        JSONObject st = Schedule.blank("我的课表", Schedule.todayISO());
        try {
            JSONArray periods = new JSONArray();
            for (String[] r : REF_PERIODS) {
                JSONObject o = new JSONObject();
                o.put("id", uid());
                o.put("name", r[0]);
                o.put("start", r[1]);
                o.put("end", r[2]);
                o.put("kind", r[3]);
                periods.put(o);
            }
            st.put("periods", periods);
            JSONArray subjects = new JSONArray();
            for (int i = 0; i < DEFAULT_SUBJECTS.length; i++) {
                JSONObject s = new JSONObject();
                s.put("id", uid());
                s.put("name", DEFAULT_SUBJECTS[i]);
                s.put("color", PALETTE[i % PALETTE.length]);
                subjects.put(s);
            }
            st.put("subjects", subjects);
        } catch (Exception ignored) {
        }
        return st;
    }

    /** 目标周：selWeek>0 用它，否则用今天所在循环周。 */
    public int targetWeek() {
        if (selWeek > 0) return selWeek;
        return sch.cycleWeekFor(Schedule.todayISO());
    }

    /* ---------- 兼容旧界面的读取接口 ---------- */

    public JSONObject activeProfile() {
        try {
            JSONObject p = new JSONObject();
            p.put("id", "main");
            p.put("name", state.optString("title", "我的课表"));
            p.put("periods", periods());
            return p;
        } catch (Exception e) {
            return null;
        }
    }

    public JSONArray profiles() {
        JSONArray a = new JSONArray();
        JSONObject p = activeProfile();
        if (p != null) a.put(p);
        return a;
    }

    public JSONArray periods() {
        return sch.periods();
    }

    public JSONArray subjects() {
        return sch.subjects();
    }

    public JSONObject subjectById(String id) {
        return sch.subject(id);
    }

    public JSONObject subjectByName(String name) {
        JSONArray a = subjects();
        for (int i = 0; i < a.length(); i++) {
            JSONObject s = a.optJSONObject(i);
            if (s != null && s.optString("name").equals(name)) return s;
        }
        return null;
    }

    /** 目标周某格子的科目 id（模板，不含临时更改）。 */
    public String cell(int day, String pid) {
        JSONObject c = sch.cellAt(targetWeek(), day, pid);
        return c == null ? "" : c.optString("s", "");
    }

    /** 目标周某格子的完整细胞（可能为 null）。 */
    public JSONObject cellObj(int day, String pid) {
        return sch.cellAt(targetWeek(), day, pid);
    }

    /** 某日期某节“实际怎么上”：临时更改优先，其次循环模板（可能为 null）。 */
    public JSONObject cellOn(String iso, String pid) {
        return sch.cellAtDate(iso, pid);
    }

    public void setCell(int day, String pid, String sid, Context c) {
        JSONObject p = sch.period(pid);
        String st = p == null ? "" : p.optString("start", "");
        String en = p == null ? "" : p.optString("end", "");
        int lead = state.optJSONObject("remind") == null ? 5 : state.optJSONObject("remind").optInt("lead", 5);
        JSONObject old = cellObj(day, pid);
        if (old != null) {
            st = old.optString("start", st);
            en = old.optString("end", en);
            lead = old.optInt("lead", lead);
        }
        if (sid == null || sid.isEmpty()) sch.clearCell(targetWeek(), day, pid);
        else sch.setCell(targetWeek(), day, pid, sid, st, en, true, lead,
                old == null ? "" : old.optString("note", ""));
    }

    /** 1=循环第1周 2=循环第2周（旧版“单双周”语义） */
    public int currentParity() {
        return sch.cycleWeekFor(Schedule.todayISO()) == 2 ? 2 : 1;
    }

    public int parityOf(Date d) {
        return sch.cycleWeekFor(isoDate(d)) == 2 ? 2 : 1;
    }

    /* ---------- 临时更改 ---------- */

    public JSONObject overrideAt(String iso, String pid) {
        return sch.overrideAt(iso, pid);
    }

    public void putOverride(String iso, String pid, String sid, String start, String end,
                            boolean on, int lead, String note) {
        sch.putOverride(iso, pid, sid, start, end, on, lead, note);
    }

    public void removeOverride(String iso, String pid) {
        sch.removeOverride(iso, pid);
    }

    /** 某天实际怎么上（含临时更改）。 */
    public JSONArray resolve(String iso) {
        return sch.resolve(iso);
    }
}
