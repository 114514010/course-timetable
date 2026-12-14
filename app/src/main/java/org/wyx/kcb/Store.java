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

/** 全部数据：作息表、科目、课程、周次、提醒设置。存在 SharedPreferences 里，只有一个 JSON。 */
public class Store {

    public static final String KEY = "kcb-data-v1";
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

    public JSONObject state;

    public static Store load(Context c) {
        Store s = new Store();
        SharedPreferences sp = c.getSharedPreferences("kcb", Context.MODE_PRIVATE);
        String raw = sp.getString(KEY, null);
        if (raw != null) {
            try {
                JSONObject o = new JSONObject(raw);
                if (o.optJSONArray("profiles") != null && o.optJSONArray("profiles").length() > 0) {
                    s.state = migrate(o);
                    return s;
                }
            } catch (Exception ignored) {
            }
        }
        s.state = defaultState();
        s.save(c);
        return s;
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

    public static String isoDate(Date d) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(d);
    }

    public static JSONObject defaultState() {
        try {
            String pid = uid();
            JSONObject p = new JSONObject();
            p.put("id", pid);
            p.put("name", "上学日");
            JSONArray periods = new JSONArray();
            for (String[] r : REF_PERIODS) {
                JSONObject o = new JSONObject();
                o.put("id", uid());
                o.put("name", r[0]);
                o.put("start", r[1]);
                o.put("end", r[2]);
                o.put("kind", r[3]);
                o.put("remind", true);
                periods.put(o);
            }
            p.put("periods", periods);

            JSONArray profiles = new JSONArray();
            profiles.put(p);

            JSONArray subjects = new JSONArray();
            for (int i = 0; i < DEFAULT_SUBJECTS.length; i++) {
                JSONObject s = new JSONObject();
                s.put("id", uid());
                s.put("name", DEFAULT_SUBJECTS[i]);
                s.put("color", PALETTE[i % PALETTE.length]);
                subjects.put(s);
            }

            JSONObject lessonsOfProfile = new JSONObject();
            lessonsOfProfile.put("w1", new JSONObject());
            lessonsOfProfile.put("w2", new JSONObject());
            JSONObject lessons = new JSONObject();
            lessons.put(pid, lessonsOfProfile);

            JSONObject st = new JSONObject();
            st.put("version", 1);
            st.put("profiles", profiles);
            st.put("activeProfile", pid);
            st.put("subjects", subjects);
            st.put("lessons", lessons);
            st.put("weekMode", "auto");
            st.put("termStart", isoDate(new Date()));
            JSONObject remind = new JSONObject();
            remind.put("enabled", true);
            remind.put("lead", 5);
            st.put("remind", remind);
            return st;
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    public static JSONObject migrate(JSONObject s) {
        try {
            if (s.optJSONObject("lessons") == null) s.put("lessons", new JSONObject());
            if (s.optJSONArray("subjects") == null) s.put("subjects", new JSONArray());
            JSONArray ps = s.optJSONArray("profiles");
            JSONObject lessons = s.getJSONObject("lessons");
            for (int i = 0; ps != null && i < ps.length(); i++) {
                JSONObject p = ps.optJSONObject(i);
                if (p == null) continue;
                String id = p.optString("id");
                JSONObject l = lessons.optJSONObject(id);
                if (l == null) {
                    l = new JSONObject();
                    l.put("w1", new JSONObject());
                    l.put("w2", new JSONObject());
                    lessons.put(id, l);
                }
                if (l.optJSONObject("w1") == null) l.put("w1", new JSONObject());
                if (l.optJSONObject("w2") == null) l.put("w2", new JSONObject());
            }
            if (s.optString("weekMode").isEmpty()) s.put("weekMode", "auto");
            if (s.optJSONObject("remind") == null) {
                JSONObject r = new JSONObject();
                r.put("enabled", true);
                r.put("lead", 5);
                s.put("remind", r);
            }
        } catch (Exception ignored) {
        }
        return s;
    }

    /* ---------- 读取 ---------- */

    public JSONArray profiles() {
        JSONArray a = state.optJSONArray("profiles");
        return a == null ? new JSONArray() : a;
    }

    public JSONObject activeProfile() {
        JSONArray ps = profiles();
        String id = state.optString("activeProfile");
        for (int i = 0; i < ps.length(); i++) {
            JSONObject p = ps.optJSONObject(i);
            if (p != null && id.equals(p.optString("id"))) return p;
        }
        return ps.optJSONObject(0);
    }

    public JSONArray periods() {
        JSONObject p = activeProfile();
        JSONArray a = p == null ? null : p.optJSONArray("periods");
        return a == null ? new JSONArray() : a;
    }

    public JSONArray subjects() {
        JSONArray a = state.optJSONArray("subjects");
        return a == null ? new JSONArray() : a;
    }

    public JSONObject subjectById(String id) {
        JSONArray a = subjects();
        for (int i = 0; i < a.length(); i++) {
            JSONObject s = a.optJSONObject(i);
            if (s != null && s.optString("id").equals(id)) return s;
        }
        return null;
    }

    public JSONObject subjectByName(String name) {
        JSONArray a = subjects();
        for (int i = 0; i < a.length(); i++) {
            JSONObject s = a.optJSONObject(i);
            if (s != null && s.optString("name").equals(name)) return s;
        }
        return null;
    }

    /** 1=单周 2=双周 */
    public int currentParity() {
        String mode = state.optString("weekMode", "auto");
        if ("1".equals(mode)) return 1;
        if ("2".equals(mode)) return 2;
        return parityOf(new Date());
    }

    public int parityOf(Date date) {
        String ts = state.optString("termStart", "");
        try {
            if (!ts.isEmpty()) {
                SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
                Date start = f.parse(ts);
                if (start != null) {
                    long days = (startOfDay(date) - startOfDay(start)) / 86400000L;
                    long weeks = days / 7;
                    if (days < 0 && days % 7 != 0) weeks -= 1;
                    return (((weeks % 2) + 2) % 2 == 0) ? 1 : 2;
                }
            }
        } catch (Exception ignored) {
        }
        Calendar c = Calendar.getInstance();
        c.setTime(date);
        return (c.get(Calendar.WEEK_OF_YEAR) % 2 == 0) ? 2 : 1;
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

    /** 当前作息表 + 周次下的课程表：day -> periodId -> subjectId */
    public JSONObject lessonsOf(String profileId, int parity) {
        JSONObject lessons = state.optJSONObject("lessons");
        JSONObject l = lessons == null ? null : lessons.optJSONObject(profileId);
        if (l == null) {
            l = new JSONObject();
            try {
                l.put("w1", new JSONObject());
                l.put("w2", new JSONObject());
            } catch (Exception ignored) {
            }
            if (lessons != null) {
                try {
                    lessons.put(profileId, l);
                } catch (Exception ignored) {
                }
            }
        }
        JSONObject w = l.optJSONObject(parity == 2 ? "w2" : "w1");
        if (w == null) {
            w = new JSONObject();
            try {
                l.put(parity == 2 ? "w2" : "w1", w);
            } catch (Exception ignored) {
            }
        }
        return w;
    }

    public String cell(int day, String periodId) {
        JSONObject p = activeProfile();
        if (p == null) return "";
        JSONObject w = lessonsOf(p.optString("id"), currentParity());
        JSONObject row = w.optJSONObject(String.valueOf(day));
        return row == null ? "" : row.optString(periodId, "");
    }

    public void setCell(int day, String periodId, String subjectId, Context c) {
        JSONObject p = activeProfile();
        if (p == null) return;
        JSONObject w = lessonsOf(p.optString("id"), currentParity());
        try {
            JSONObject row = w.optJSONObject(String.valueOf(day));
            if (row == null) {
                row = new JSONObject();
                w.put(String.valueOf(day), row);
            }
            if (subjectId == null || subjectId.isEmpty()) row.remove(periodId);
            else row.put(periodId, subjectId);
        } catch (Exception ignored) {
        }
        save(c);
    }

    public static int toMin(String t) {
        try {
            String[] p = t.split(":");
            return Integer.parseInt(p[0]) * 60 + (p.length > 1 ? Integer.parseInt(p[1]) : 0);
        } catch (Exception e) {
            return 0;
        }
    }
}
