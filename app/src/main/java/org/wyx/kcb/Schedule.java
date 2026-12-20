package org.wyx.kcb;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * 课表模型 v2（纯 Java，不依赖 Android，可在电脑上跑用例）。
 *
 * 结构：
 * {
 *   app, version:2, title, termStart:"yyyy-MM-dd"(第1周周一), cycle:2, weekMode:"auto"|"1"|"2",
 *   remind:{enabled:true, lead:5},
 *   subjects:[{id,name,color}],
 *   periods:[{id,name,start,end,kind}],           // 节次骨架，只是默认时间
 *   weeks:[{index:1, days:{"0":{pid:{s,start,end,on,lead,note}}}}],
 *   overrides:[{date,pid,s,start,end,on,lead,note,title}]   // 只作用于某个具体日期
 * }
 *
 * 每格自带 start/end/on/lead/note，不靠节次推算；overrides 优先级最高。
 */
public class Schedule {

    public final JSONObject d;

    public Schedule(JSONObject d) {
        this.d = d;
        try {
            for (int i = 1; i <= cycle(); i++) week(d, i);
        } catch (Exception ignored) {
        }
    }

    /* ================= 构造 / 迁移 ================= */

    public static JSONObject blank(String title, String termStart) {
        try {
            JSONObject o = new JSONObject();
            o.put("app", "kcb-timetable");
            o.put("version", 2);
            o.put("title", title == null ? "" : title);
            o.put("termStart", termStart == null ? todayISO() : termStart);
            o.put("cycle", 2);
            o.put("weekMode", "auto");
            JSONObject r = new JSONObject();
            r.put("enabled", true);
            r.put("lead", 5);
            o.put("remind", r);
            o.put("subjects", new JSONArray());
            o.put("periods", new JSONArray());
            o.put("weeks", new JSONArray());
            o.put("overrides", new JSONArray());
            return o;
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    /** 任何版本的数据都整理成 v2。 */
    public static JSONObject migrate(JSONObject in) {
        if (in == null) return blank("", null);
        try {
            if (in.optJSONArray("weeks") != null) return normalize(in);
            return fromV1(in);
        } catch (Exception e) {
            return blank("", null);
        }
        // notify: 失败时给空表，避免界面崩
    }

    private static JSONObject fromV1(JSONObject v1) throws Exception {
        JSONObject o = blank("", v1.optString("termStart", todayISO()));
        o.put("subjects", v1.optJSONArray("subjects") == null ? new JSONArray() : v1.optJSONArray("subjects"));
        o.put("remind", v1.optJSONObject("remind") == null ? o.getJSONObject("remind") : v1.optJSONObject("remind"));
        if (v1.optString("weekMode", "").length() > 0) o.put("weekMode", v1.optString("weekMode"));

        JSONArray periodsOut = new JSONArray();
        JSONArray profs = v1.optJSONArray("profiles");
        JSONArray periodsIn = null;
        String activeId = v1.optString("activeProfile");
        JSONObject prof = null;
        if (profs != null) {
            for (int i = 0; i < profs.length(); i++) {
                JSONObject p = profs.optJSONObject(i);
                if (p == null) continue;
                if (periodsIn == null) periodsIn = p.optJSONArray("periods");
                if (p.optString("id").equals(activeId)) {
                    prof = p;
                    periodsIn = p.optJSONArray("periods");
                }
            }
        }
        if (periodsIn != null) {
            for (int i = 0; i < periodsIn.length(); i++) {
                JSONObject p = periodsIn.optJSONObject(i);
                if (p == null) continue;
                JSONObject n = new JSONObject();
                n.put("id", p.optString("id"));
                n.put("name", p.optString("name"));
                n.put("start", p.optString("start"));
                n.put("end", p.optString("end"));
                n.put("kind", "break".equals(p.optString("kind")) ? "break" : "lesson");
                periodsOut.put(n);
            }
        }
        o.put("periods", periodsOut);
        if (prof != null) o.put("title", prof.optString("name"));

        JSONObject lessons = v1.optJSONObject("lessons");
        JSONObject lm = lessons == null ? null : lessons.optJSONObject(activeId);
        for (int w = 1; w <= 2; w++) {
            JSONObject wsrc = lm == null ? null : lm.optJSONObject("w" + w);
            JSONObject wdst = week(o, w);
            if (wsrc == null) continue;
            for (int day = 0; day < 7; day++) {
                JSONObject row = wsrc.optJSONObject(String.valueOf(day));
                if (row == null) continue;
                for (int i = 0; i < periodsOut.length(); i++) {
                    JSONObject p = periodsOut.getJSONObject(i);
                    String sid = row.optString(p.optString("id"), "");
                    if (sid.isEmpty()) continue;
                    putCellRaw(wdst, day, p.optString("id"), cell(sid,
                            p.optString("start"), p.optString("end"), true, 5, ""));
                }
            }
        }
        o.put("cycle", 2);
        return normalize(o);
    }

    private static JSONObject normalize(JSONObject o) throws Exception {
        if (o.optJSONArray("subjects") == null) o.put("subjects", new JSONArray());
        if (o.optJSONArray("periods") == null) o.put("periods", new JSONArray());
        if (o.optJSONArray("weeks") == null) o.put("weeks", new JSONArray());
        if (o.optJSONArray("overrides") == null) o.put("overrides", new JSONArray());
        if (o.optInt("cycle", 0) < 1) o.put("cycle", 2);
        if (o.optJSONObject("remind") == null) {
            JSONObject r = new JSONObject();
            r.put("enabled", true);
            r.put("lead", 5);
            o.put("remind", r);
        }
        if (o.optString("termStart").isEmpty()) o.put("termStart", todayISO());
        if (o.optString("weekMode").isEmpty()) o.put("weekMode", "auto");
        o.put("version", 2);
        o.put("app", "kcb-timetable");
        // 补齐每周
        for (int i = 1; i <= o.optInt("cycle", 2); i++) week(o, i);
        return o;
    }

    /* ================= 基本读写 ================= */

    public int cycle() {
        int c = d.optInt("cycle", 2);
        return c < 1 ? 1 : (c > 52 ? 52 : c);
    }

    public String title() {
        return d.optString("title", "");
    }

    public JSONArray periods() {
        JSONArray a = d.optJSONArray("periods");
        return a == null ? new JSONArray() : a;
    }

    public JSONObject period(String pid) {
        JSONArray ps = periods();
        for (int i = 0; i < ps.length(); i++) {
            JSONObject p = ps.optJSONObject(i);
            if (p != null && p.optString("id").equals(pid)) return p;
        }
        return null;
    }

    public JSONArray subjects() {
        JSONArray a = d.optJSONArray("subjects");
        return a == null ? new JSONArray() : a;
    }

    public JSONObject subject(String sid) {
        JSONArray a = subjects();
        for (int i = 0; i < a.length(); i++) {
            JSONObject s = a.optJSONObject(i);
            if (s != null && s.optString("id").equals(sid)) return s;
        }
        return null;
    }

    /** 第 week 周（1 起）的对象，不存在则建。 */
    public JSONObject week(int week) {
        if (week < 1) week = 1;
        if (week > 52) week = 52;
        try {
            return week(d, week);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static JSONObject week(JSONObject o, int week) throws Exception {
        JSONArray ws = o.optJSONArray("weeks");
        if (ws == null) {
            ws = new JSONArray();
            o.put("weeks", ws);
        }
        for (int i = 0; i < ws.length(); i++) {
            JSONObject w = ws.optJSONObject(i);
            if (w != null && w.optInt("index", -1) == week) return w;
        }
        JSONObject w = new JSONObject();
        w.put("index", week);
        w.put("days", new JSONObject());
        ws.put(w);
        return w;
    }

    public static JSONObject cell(String sid, String start, String end, boolean on, int lead, String note) {
        try {
            JSONObject c = new JSONObject();
            c.put("s", sid == null ? "" : sid);
            c.put("start", start == null ? "" : start);
            c.put("end", end == null ? "" : end);
            c.put("on", on);
            c.put("lead", lead);
            c.put("note", note == null ? "" : note);
            return c;
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static void putCellRaw(JSONObject weekObj, int day, String pid, JSONObject cell) throws Exception {
        JSONObject days = weekObj.optJSONObject("days");
        if (days == null) {
            days = new JSONObject();
            weekObj.put("days", days);
        }
        JSONObject row = days.optJSONObject(String.valueOf(day));
        if (row == null) {
            row = new JSONObject();
            days.put(String.valueOf(day), row);
        }
        row.put(pid, cell);
    }

    public JSONObject cellAt(int week, int day, String pid) {
        JSONObject w = week(week);
        JSONObject days = w.optJSONObject("days");
        JSONObject row = days == null ? null : days.optJSONObject(String.valueOf(day));
        return row == null ? null : row.optJSONObject(pid);
    }

    /**
     * 某个具体日期某节实际怎么上：有临时更改就用临时更改，否则用循环模板。
     * 返回的是副本，附带 ov 标记，调用方可以放心读取 s/start/end/on/lead/note。
     */
    public JSONObject cellAtDate(String iso, String pid) {
        JSONObject ov = overrideAt(iso, pid);
        JSONObject src = ov;
        if (src == null) {
            Date d0 = parseISO(iso);
            if (d0 == null) return null;
            src = cellAt(cycleWeekFor(iso), dowIndex(d0), pid);
        }
        if (src == null) return null;
        JSONObject out = new JSONObject();
        try {
            out.put("s", src.optString("s", ""));
            out.put("start", src.optString("start", ""));
            out.put("end", src.optString("end", ""));
            out.put("on", src.optBoolean("on", true));
            out.put("lead", src.optInt("lead", 5));
            out.put("note", src.optString("note", ""));
            out.put("ov", ov != null);
        } catch (Exception ignored) {
            return null;
        }
        return out;
    }

    public void setCell(int week, int day, String pid, String sid, String start, String end,
                        boolean on, int lead, String note) {
        try {
            putCellRaw(week(week), day, pid, cell(sid, start, end, on, lead, note));
        } catch (Exception ignored) {
        }
    }

    public void clearCell(int week, int day, String pid) {
        try {
            JSONObject w = week(week);
            JSONObject days = w.optJSONObject("days");
            if (days == null) return;
            JSONObject row = days.optJSONObject(String.valueOf(day));
            if (row == null) return;
            row.remove(pid);
        } catch (Exception ignored) {
        }
    }

    /* ================= 周次 / 日期 ================= */

    public static String todayISO() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    public static String iso(Date date) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(date);
    }

    public static Date parseISO(String s) {
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            f.setLenient(false);
            return f.parse(s);
        } catch (Exception e) {
            return null;
        }
    }

    /** 该日期在循环里的第几周（1..cycle）。termStart 那周算第 1 周。 */
    public int cycleWeekFor(String iso) {
        String mode = d.optString("weekMode", "auto");
        if ("1".equals(mode)) return 1;
        if ("2".equals(mode)) return cycle() >= 2 ? 2 : 1;
        Date day = parseISO(iso);
        Date start = parseISO(d.optString("termStart", ""));
        if (day == null || start == null) return 1;
        long days = (startOfDay(day) - startOfDay(start)) / 86400000L;
        long weeks = days / 7;
        if (days < 0 && days % 7 != 0) weeks -= 1;
        int idx = (int) (((weeks % cycle()) + cycle()) % cycle());
        return idx + 1;
    }

    /** 学期第几周（从 1 起，可能为负）。 */
    public int termWeekFor(String iso) {
        Date day = parseISO(iso);
        Date start = parseISO(d.optString("termStart", ""));
        if (day == null || start == null) return 1;
        long days = (startOfDay(day) - startOfDay(start)) / 86400000L;
        long weeks = days / 7;
        if (days < 0 && days % 7 != 0) weeks -= 1;
        return (int) weeks + 1;
    }

    static long startOfDay(Date day) {
        Calendar c = Calendar.getInstance();
        c.setTime(day);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    /** 0=周一 … 6=周日 */
    public static int dowIndex(Date day) {
        Calendar c = Calendar.getInstance();
        c.setTime(day);
        int dow = c.get(Calendar.DAY_OF_WEEK);
        return dow == Calendar.SUNDAY ? 6 : dow - 2;
    }

    /** dateFor 的缓存：key = "week:day"，同一次进程内复用；跨天由 clearDateCache() 清掉 */
    private final java.util.HashMap<String, String> dateCache = new java.util.HashMap<>();

    public void clearDateCache() {
        dateCache.clear();
    }

    /** 找“循环第 week 周、星期 day”对应的最近日期（从今天起算，含今天）。 */
    public String dateFor(int week, int day) {
        String key = week + ":" + day;
        String hit = dateCache.get(key);
        if (hit != null) return hit;
        Calendar c = Calendar.getInstance();
        for (int i = 0; i < 7 * cycle() + 7; i++) {
            String iso = iso(c.getTime());
            if (dowIndex(c.getTime()) == day && cycleWeekFor(iso) == week) {
                dateCache.put(key, iso);
                return iso;
            }
            c.add(Calendar.DAY_OF_MONTH, 1);
        }
        return todayISO();
    }

    /* ================= 临时更改 ================= */

    public JSONArray overrides() {
        JSONArray a = d.optJSONArray("overrides");
        return a == null ? new JSONArray() : a;
    }

    public JSONObject overrideAt(String iso, String pid) {
        JSONArray a = overrides();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && o.optString("date").equals(iso) && o.optString("pid").equals(pid)) return o;
        }
        return null;
    }

    public void putOverride(String iso, String pid, String sid, String start, String end,
                            boolean on, int lead, String note) {
        try {
            JSONArray a = overrides();
            for (int i = a.length() - 1; i >= 0; i--) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && o.optString("date").equals(iso) && o.optString("pid").equals(pid)) a.remove(i);
            }
            JSONObject o = cell(sid, start, end, on, lead, note);
            o.put("date", iso);
            o.put("pid", pid);
            a.put(o);
        } catch (Exception ignored) {
        }
    }

    public void removeOverride(String iso, String pid) {
        try {
            JSONArray a = overrides();
            for (int i = a.length() - 1; i >= 0; i--) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && o.optString("date").equals(iso) && o.optString("pid").equals(pid)) a.remove(i);
            }
        } catch (Exception ignored) {
        }
    }

    /* ================= 展开成“那一天实际怎么上” ================= */

    /**
     * 返回某天展开后的每一节：
     * {pid, pname, kind, s(科目 id), start, end, on, lead, note, ov(是否为临时更改)}
     * 顺序与 periods 一致。
     */
    public JSONArray resolve(String iso) {
        JSONArray out = new JSONArray();
        try {
            int week = cycleWeekFor(iso);
            int day = dowIndex(parseISO(iso) == null ? new Date() : parseISO(iso));
            JSONArray ps = periods();
            for (int i = 0; i < ps.length(); i++) {
                JSONObject p = ps.optJSONObject(i);
                if (p == null) continue;
                String pid = p.optString("id");
                JSONObject c = cellAt(week, day, pid);
                JSONObject ov = overrideAt(iso, pid);
                JSONObject src = ov != null ? ov : c;
                JSONObject row = new JSONObject();
                row.put("pid", pid);
                row.put("pname", p.optString("name"));
                row.put("kind", p.optString("kind", "lesson"));
                row.put("s", src == null ? "" : src.optString("s", ""));
                String st = src == null ? "" : src.optString("start", "");
                String en = src == null ? "" : src.optString("end", "");
                if (st.isEmpty()) st = p.optString("start", "");
                if (en.isEmpty()) en = p.optString("end", "");
                row.put("start", st);
                row.put("end", en);
                row.put("on", src == null || src.optBoolean("on", true));
                row.put("lead", src == null ? d.optJSONObject("remind") == null ? 5
                        : d.optJSONObject("remind").optInt("lead", 5) : src.optInt("lead", 5));
                row.put("note", src == null ? "" : src.optString("note", ""));
                row.put("ov", ov != null);
                out.put(row);
            }
        } catch (Exception ignored) {
        }
        return out;
    }
}
