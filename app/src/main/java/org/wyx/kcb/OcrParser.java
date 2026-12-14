package org.wyx.kcb;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把 OCR 结果（带坐标的文字行）还原成课表草稿。
 * 不依赖 Android，纯 org.json，方便在电脑上跑单元测试。
 */
public class OcrParser {

    public static class Line {
        public String t;
        public double x, y, w, h, cx, cy;
    }

    static class Row {
        double cy;
        List<Line> items = new ArrayList<Line>();
    }

    static class Hit {
        int day;
        double cx, cy;
    }

    public static class Draft {
        public JSONArray periods = new JSONArray();   // [{name,start,end}]
        public JSONObject cells = new JSONObject();   // "day" -> {"periodIndex": "科目"}
        public int filled;
        public int subjectCount;
        public String summary = "";
    }

    /** 每节默认时间：按名字套参考作息 */
    static final String[][] REF_TIME = {
            {"早读", "07:30", "08:00"},
            {"第1节", "08:10", "08:55"},
            {"第2节", "09:05", "09:50"},
            {"第3节", "10:15", "11:00"},
            {"第4节", "11:10", "11:55"},
            {"第5节", "14:00", "14:45"},
            {"第6节", "14:55", "15:40"},
            {"第7节", "15:50", "16:35"},
            {"第8节", "16:45", "17:30"},
            {"第9节", "17:40", "18:25"},
            {"晚自习1", "18:40", "19:40"},
            {"晚自习2", "19:50", "20:50"},
            {"晚自习3", "21:00", "21:50"}
    };

    /* ---------- 对外入口 ---------- */

    public static Draft fromOcr(String ocrJson) {
        try {
            JSONObject o = new JSONObject(ocrJson);
            List<Line> lines = collectLines(o);
            Draft d = fromLines(lines);
            if (d != null) return d;
            List<String> texts = orderText(o);
            if (texts.size() < 4) return null;
            return fromTextLines(texts);
        } catch (Exception e) {
            return null;
        }
    }

    public static Draft fromText(String text) {
        if (text == null) return null;
        List<String> lines = new ArrayList<String>();
        for (String s : text.split("\r?\n")) {
            String t = s.replaceAll("\\s+", " ").trim();
            if (!t.isEmpty()) lines.add(t);
        }
        if (lines.size() < 3) return null;
        return fromTextLines(lines);
    }

    /** 给界面用：识别出的整段文字，排不成表时展示 */
    public static String rawText(String ocrJson) {
        try {
            StringBuilder sb = new StringBuilder();
            for (String s : orderText(new JSONObject(ocrJson))) sb.append(s).append('\n');
            return sb.toString().trim();
        } catch (Exception e) {
            return "";
        }
    }

    /* ---------- 取数据 ---------- */

    static List<Line> collectLines(JSONObject o) {
        List<Line> out = new ArrayList<Line>();
        JSONArray blocks = o.optJSONArray("blocks");
        if (blocks == null) return out;
        for (int i = 0; i < blocks.length(); i++) {
            JSONObject b = blocks.optJSONObject(i);
            if (b == null) continue;
            JSONArray ls = b.optJSONArray("lines");
            if (ls == null) continue;
            for (int j = 0; j < ls.length(); j++) {
                JSONObject lo = ls.optJSONObject(j);
                if (lo == null) continue;
                String t = lo.optString("t", "").replaceAll("\\s+", " ").trim();
                if (t.isEmpty()) continue;
                Line l = new Line();
                l.t = t;
                l.x = lo.optDouble("x", 0);
                l.w = lo.optDouble("w", 0);
                l.h = lo.optDouble("h", 12);
                if (l.h <= 0) l.h = 12;
                l.cx = lo.has("cx") ? lo.optDouble("cx", 0) : l.x + l.w / 2;
                l.cy = lo.has("cy") ? lo.optDouble("cy", 0) : lo.optDouble("y", 0) + l.h / 2;
                out.add(l);
            }
        }
        return out;
    }

    static List<String> orderText(JSONObject o) {
        List<String> out = new ArrayList<String>();
        JSONArray blocks = o.optJSONArray("blocks");
        if (blocks != null) {
            for (int i = 0; i < blocks.length(); i++) {
                JSONObject b = blocks.optJSONObject(i);
                JSONArray ls = b == null ? null : b.optJSONArray("lines");
                if (ls == null) continue;
                for (int j = 0; j < ls.length(); j++) {
                    JSONObject lo = ls.optJSONObject(j);
                    if (lo == null) continue;
                    String t = lo.optString("t", "").replaceAll("\\s+", " ").trim();
                    if (!t.isEmpty()) out.add(t);
                }
            }
        }
        if (out.isEmpty()) {
            String all = o.optString("text", "");
            for (String s : all.split("\r?\n")) {
                String t = s.replaceAll("\\s+", " ").trim();
                if (!t.isEmpty()) out.add(t);
            }
        }
        return out;
    }

    /* ---------- 文字工具 ---------- */

    static final Pattern DAY_PAT = Pattern.compile("(?:星期|周|礼拜)\\s*([一二三四五六日天])");

    static int dayIdxOfText(String t) {
        if (t == null) return -1;
        Matcher m = DAY_PAT.matcher(t);
        String k = null;
        if (m.find()) k = m.group(1);
        else {
            String s = t.replaceAll("\\s+", "");
            if (s.length() == 1 && "一二三四五六日天".indexOf(s.charAt(0)) >= 0) k = s;
        }
        if (k == null) return -1;
        if ("日".equals(k) || "天".equals(k)) return 6;
        return "一二三四五六".indexOf(k);
    }

    static boolean isPeriodLabel(String raw) {
        if (raw == null) return false;
        String s = raw.replaceAll("\\s+", "");
        if (s.isEmpty()) return false;
        if (s.matches("^(早读|早自习|晨读|晚自习[一二三四1234]?|午休|课间操|升旗仪式|班会)$")) return true;
        if (s.matches("^第?[一二三四五六七八九十]{1,2}$")) return true;
        if (s.matches("^第?\\d{1,2}节?$")) return true;
        if (s.matches("^第?[一二三四五六七八九十]{1,2}节$")) return true;
        if (s.matches("^\\d{1,2}[:：]\\d{2}.*")) return true;
        return false;
    }

    static int cnNum(String s) {
        if (s == null) return 0;
        s = s.trim();
        if (s.matches("^\\d{1,3}$")) return Integer.parseInt(s);
        String digits = "一二三四五六七八九十";
        if (s.length() == 1) {
            int i = digits.indexOf(s.charAt(0));
            return i >= 0 ? i + 1 : 0;
        }
        if (s.length() == 2 && s.charAt(0) == '十') {
            int i = digits.indexOf(s.charAt(1));
            return i >= 0 ? 10 + i + 1 : 10;
        }
        if (s.length() == 2 && s.charAt(1) == '十') {
            int i = digits.indexOf(s.charAt(0));
            return i >= 0 ? (i + 1) * 10 : 0;
        }
        return 0;
    }

    static String cleanCell(String raw) {
        if (raw == null) return "";
        String t = raw.replaceAll("\\s+", "");
        t = t.replaceAll("^[·•、,，.。:：\\-—_|()（）]+", "");
        t = t.replaceAll("[·•、,，.。:：\\-—_|()（）]+$", "");
        if (t.isEmpty()) return "";
        if (t.matches("^\\d+$")) return "";
        if (t.matches("^\\d{1,2}[:：]\\d{2}([-–—~～至]\\d{1,2}[:：]\\d{2})?$")) return "";
        if (t.matches("^(上午|下午|中午|晚上|星期|周次|课程表|课表|时间)$")) return "";
        return t.length() > 14 ? t.substring(0, 14) : t;
    }

    static List<Hit> dayHitsOf(List<Line> items) {
        List<Hit> strong = new ArrayList<Hit>();
        List<Hit> weak = new ArrayList<Hit>();
        for (Line l : items) {
            int d = dayIdxOfText(l.t);
            if (d < 0) continue;
            Hit h = new Hit();
            h.day = d;
            h.cx = l.cx;
            h.cy = l.cy;
            if (l.t.matches(".*(星期|周|礼拜).*")) strong.add(h);
            else if (l.t.replaceAll("\\s+", "").length() == 1) weak.add(h);
        }
        if (strong.size() >= 3) return strong;
        if (weak.size() >= 3) return weak;
        return null;
    }

    /* ---------- 行聚类 ---------- */

    static List<Row> clusterRows(List<Line> lines, double tol) {
        List<Row> rows = new ArrayList<Row>();
        for (Line l : lines) {
            boolean placed = false;
            for (int i = rows.size() - 1; i >= Math.max(0, rows.size() - 3); i--) {
                Row r = rows.get(i);
                if (Math.abs(r.cy - l.cy) <= tol) {
                    r.items.add(l);
                    r.cy = (r.cy * (r.items.size() - 1) + l.cy) / r.items.size();
                    placed = true;
                    break;
                }
            }
            if (!placed) {
                Row r = new Row();
                r.cy = l.cy;
                r.items.add(l);
                rows.add(r);
            }
        }
        for (Row r : rows) sortByCx(r.items);
        return rows;
    }

    static void sortByCx(List<Line> l) {
        java.util.Collections.sort(l, new java.util.Comparator<Line>() {
            public int compare(Line a, Line b) {
                return Double.compare(a.cx, b.cx);
            }
        });
    }

    static void sortByCyCx(final List<Line> l) {
        java.util.Collections.sort(l, new java.util.Comparator<Line>() {
            public int compare(Line a, Line b) {
                int c = Double.compare(a.cy, b.cy);
                return c != 0 ? c : Double.compare(a.cx, b.cx);
            }
        });
    }

    static double medianHeight(List<Line> lines) {
        List<Double> hs = new ArrayList<Double>();
        for (Line l : lines) hs.add(l.h);
        java.util.Collections.sort(hs);
        double v = hs.isEmpty() ? 18 : hs.get(hs.size() / 2);
        return Math.max(10, v);
    }

    /* ---------- 主还原 ---------- */

    public static Draft fromLines(List<Line> lines) {
        if (lines == null || lines.size() < 6) return null;
        double rowH = medianHeight(lines);

        List<Line> work = new ArrayList<Line>(lines);
        sortByCyCx(work);
        List<Row> rough = clusterRows(work, Math.max(12, rowH));

        List<Hit> headHits = null;
        for (Row r : rough) {
            List<Hit> h = dayHitsOf(r.items);
            if (h != null) {
                headHits = h;
                break;
            }
        }
        if (headHits == null) return null;

        java.util.Collections.sort(headHits, new java.util.Comparator<Hit>() {
            public int compare(Hit a, Hit b) {
                return Double.compare(a.cx, b.cx);
            }
        });
        double slope = 0;
        if (headHits.size() >= 2) {
            Hit a = headHits.get(0), b = headHits.get(headHits.size() - 1);
            if (b.cx - a.cx > 20) slope = (b.cy - a.cy) / (b.cx - a.cx);
            if (Math.abs(slope) > 0.35) slope = 0;
        }
        for (Line l : work) l.cy = l.cy - slope * l.cx;
        sortByCyCx(work);

        List<Row> rows = clusterRows(work, Math.max(8, rowH * 0.45));

        int headIdx = -1;
        List<Hit> cols = null;
        for (int i = 0; i < rows.size(); i++) {
            List<Hit> h = dayHitsOf(rows.get(i).items);
            if (h != null) {
                headIdx = i;
                cols = h;
                break;
            }
        }
        if (cols == null) return null;
        java.util.Collections.sort(cols, new java.util.Comparator<Hit>() {
            public int compare(Hit a, Hit b) {
                return Double.compare(a.cx, b.cx);
            }
        });

        List<Double> colX = new ArrayList<Double>();
        List<Integer> colDay = new ArrayList<Integer>();
        for (Hit h : cols) {
            if (!colX.isEmpty() && Math.abs(colX.get(colX.size() - 1) - h.cx) < 38) continue;
            colX.add(h.cx);
            colDay.add(h.day);
        }
        if (colX.size() < 3) return null;
        double gap = colX.size() > 1 ? (colX.get(colX.size() - 1) - colX.get(0)) / (colX.size() - 1) : 120;
        double leftEdge = colX.get(0) - gap * 0.5;

        List<JSONObject> periods = new ArrayList<JSONObject>();
        Map<Integer, Map<Integer, String>> grid = new HashMap<Integer, Map<Integer, String>>();
        double lastCy = rows.get(headIdx).cy;
        boolean started = false;

        for (int i = headIdx + 1; i < rows.size(); i++) {
            Row r = rows.get(i);
            List<Line> left = new ArrayList<Line>();
            List<Line> right = new ArrayList<Line>();
            for (Line l : r.items) {
                if (l.cx < leftEdge) left.add(l);
                else right.add(l);
            }
            StringBuilder leftSb = new StringBuilder();
            for (Line l : left) {
                if (leftSb.length() > 0) leftSb.append(' ');
                leftSb.append(l.t);
            }
            String leftText = leftSb.toString().trim();
            String labelText = left.isEmpty() ? "" : left.get(0).t.replaceAll("\\s+", "");

            Matcher tm = Pattern.compile("(\\d{1,2})\\s*[:：]\\s*(\\d{2})\\s*[-–—~～至]\\s*(\\d{1,2})\\s*[:：]\\s*(\\d{2})").matcher(leftText);
            boolean hasTime = tm.find();
            boolean isLabel = isPeriodLabel(labelText) || hasTime;

            if (isLabel && !right.isEmpty()) {
                String name;
                int n = 0;
                Matcher pm = Pattern.compile("^第?([一二三四五六七八九十]{1,2}|\\d{1,2})节?$").matcher(labelText);
                if (pm.find()) n = cnNum(pm.group(1));
                if (labelText.matches(".*(早读|晨读|早自习).*")) name = "早读";
                else if (labelText.matches(".*晚自习.*")) name = labelText.length() > 5 ? labelText.substring(0, 5) : labelText;
                else if (n > 0) name = "第" + n + "节";
                else {
                    String s = leftText.replaceAll("(\\d{1,2}\\s*[:：]\\s*\\d{2}\\s*[-–—~～至]\\s*\\d{1,2}\\s*[:：]\\s*\\d{2})", "")
                            .replaceAll("[·•、,，.。:：\\-—_]+$", "").trim();
                    if (s.length() > 6) s = s.substring(0, 6);
                    name = s.isEmpty() ? ("第" + (periods.size() + 1) + "节") : s;
                }
                JSONObject p = new JSONObject();
                try {
                    p.put("name", name);
                    p.put("start", hasTime ? pad2(tm.group(1)) + ":" + tm.group(2) : "");
                    p.put("end", hasTime ? pad2(tm.group(3)) + ":" + tm.group(4) : "");
                } catch (Exception ignored) {
                }
                periods.add(p);
                grid.put(periods.size() - 1, new HashMap<Integer, String>());
                lastCy = r.cy;
                started = true;
            } else if (right.isEmpty()) {
                continue;
            } else {
                if (!started) continue;
                if (r.cy - lastCy > rowH * 3.0) break;
                lastCy = r.cy;
            }

            if (!started) continue;
            int pidx = periods.size() - 1;
            Map<Integer, String> rowMap = grid.get(pidx);
            for (Line it : right) {
                List<String> parts = new ArrayList<String>();
                parts.add(cleanCell(it.t));
                if (it.w > gap * 1.5) {
                    String[] seg = it.t.replaceAll("\\s+", " ").trim().split("[\\s|｜/、,，]+");
                    List<String> tmp = new ArrayList<String>();
                    for (String s : seg) {
                        String c = cleanCell(s);
                        if (!c.isEmpty()) tmp.add(c);
                    }
                    if (tmp.size() >= 2 && tmp.size() <= colX.size()) parts = tmp;
                }
                if (parts.isEmpty() || parts.get(0).isEmpty()) continue;
                double anchor = parts.size() > 1 ? (it.x + (it.w / parts.size()) / 2) : it.cx;
                int bi = -1;
                double bd = 1e9;
                for (int j = 0; j < colX.size(); j++) {
                    double d = Math.abs(colX.get(j) - anchor);
                    if (d < bd) {
                        bd = d;
                        bi = j;
                    }
                }
                if (bi < 0 || bd > gap * 0.7) continue;
                for (int k = 0; k < parts.size(); k++) {
                    int j = bi + k;
                    if (j >= colX.size()) break;
                    String t = parts.get(k);
                    if (t.isEmpty()) continue;
                    int day = colDay.get(j);
                    String prev = rowMap.get(day);
                    rowMap.put(day, prev == null ? t : prev + " " + t);
                }
            }
        }

        if (periods.size() < 2) return null;
        fillTimes(periods);
        return buildDraft(periods, grid);
    }

    static int toMin(String t) {
        try {
            String[] p = t.split(":");
            return Integer.parseInt(p[0]) * 60 + (p.length > 1 ? Integer.parseInt(p[1]) : 0);
        } catch (Exception e) {
            return 0;
        }
    }

    static String pad2(String s) {
        return s.length() == 1 ? "0" + s : s;
    }

    static void fillTimes(List<JSONObject> periods) {
        int cursor = 8 * 60;
        for (JSONObject p : periods) {
            String name = p.optString("name");
            String start = p.optString("start");
            String end = p.optString("end");
            String[] ref = null;
            for (String[] r : REF_TIME) if (r[0].equals(name)) ref = r;
            try {
                if (start.isEmpty()) p.put("start", ref != null ? ref[1] : String.format("%02d:%02d", cursor / 60, cursor % 60));
                if (end.isEmpty()) p.put("end", ref != null ? ref[2] : String.format("%02d:%02d", (cursor + 45) / 60, (cursor + 45) % 60));
                cursor = toMin(p.optString("end")) + 10;
            } catch (Exception ignored) {
            }
        }
    }

    static Draft buildDraft(List<JSONObject> periods, Map<Integer, Map<Integer, String>> grid) {
        Draft d = new Draft();
        for (JSONObject p : periods) d.periods.put(p);
        java.util.Set<String> names = new java.util.HashSet<String>();
        int filled = 0;
        for (Map.Entry<Integer, Map<Integer, String>> e : grid.entrySet()) {
            for (Map.Entry<Integer, String> c : e.getValue().entrySet()) {
                String t = cleanCell(c.getValue());
                if (t.isEmpty()) continue;
                try {
                    JSONObject dayObj = d.cells.optJSONObject(String.valueOf(c.getKey()));
                    if (dayObj == null) {
                        dayObj = new JSONObject();
                        d.cells.put(String.valueOf(c.getKey()), dayObj);
                    }
                    dayObj.put(String.valueOf(e.getKey()), t);
                } catch (Exception ignored) {
                }
                names.add(t);
                filled++;
            }
        }
        if (filled == 0) return null;
        d.filled = filled;
        d.subjectCount = names.size();
        d.summary = periods.size() + " 个节次 · " + filled + " 个格子 · " + names.size() + " 个科目";
        return d;
    }

    /* ---------- 只有文字时：把文字铺成假坐标再走同一套还原 ---------- */

    static Draft fromTextLines(List<String> lines) {
        int hi = -1;
        List<Integer> daySeq = new ArrayList<Integer>();
        for (int i = 0; i < Math.min(lines.size(), 14); i++) {
            List<Integer> ds = new ArrayList<Integer>();
            for (String tk : lines.get(i).split("\\s+")) {
                int d = dayIdxOfText(tk);
                if (d >= 0 && !ds.contains(d)) ds.add(d);
            }
            if (ds.size() >= 3) {
                hi = i;
                daySeq = ds;
                break;
            }
        }
        if (hi < 0) return null;

        double gap = 160, rowH = 40;
        List<Line> items = new ArrayList<Line>();
        String[] ht = lines.get(hi).split("\\s+");
        int ci = 0;
        for (String tk : ht) {
            if (dayIdxOfText(tk) < 0) continue;
            items.add(pseudo(tk, 280 + gap * ci, hi * rowH, 110));
            ci++;
        }
        double y = hi * rowH;
        for (int i = hi + 1; i < lines.size(); i++) {
            String[] toks = lines.get(i).split("\\s+");
            List<String> tk = new ArrayList<String>();
            for (String s : toks) if (!s.trim().isEmpty()) tk.add(s.trim());
            if (tk.isEmpty()) continue;
            String lab = tk.get(0).replaceAll("[：:、.。]", "");
            boolean keep = isPeriodLabel(lab) || isPeriodLabel(tk.get(0)) || tk.size() >= Math.max(2, daySeq.size() - 1);
            if (!keep) continue;
            y += rowH;
            items.add(pseudo(tk.get(0), 110, y, 120));
            for (int k = 1; k < tk.size() && k - 1 < daySeq.size(); k++) {
                items.add(pseudo(tk.get(k), 280 + gap * (k - 1), y, 140));
            }
        }
        return fromLines(items);
    }

    static Line pseudo(String t, double cx, double cy, double w) {
        Line l = new Line();
        l.t = t;
        l.x = cx - w / 2;
        l.y = cy - 11;
        l.w = w;
        l.h = 22;
        l.cx = cx;
        l.cy = cy;
        return l;
    }
}
