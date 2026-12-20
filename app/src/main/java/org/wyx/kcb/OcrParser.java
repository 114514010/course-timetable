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

    /** 常见科目，用来把被 OCR 粘在一起的两格拆开 */
    static final String[] SUBJECT_WORDS = {
            "综合实践活动", "道德与法治", "体育与健康", "信息技术", "信息科技", "心理健康",
            "通用技术", "生涯规划", "班团队活动", "综合实践", "劳动技术", "生物学",
            "语文", "数学", "外语", "英语", "物理", "化学", "生物", "历史", "地理", "政治",
            "道法", "体育", "音乐", "美术", "劳动", "心理", "校本", "班会", "自习", "阅读",
            "写字", "科学", "社会", "实践", "健康", "书法", "编程", "日语", "俄语"
    };

    static final Pattern DAY_PAT = Pattern.compile("(?:星期|周|礼拜)\\s*([一二三四五六日天])");
    /** 08:10-08:55 这类时间段 */
    static final Pattern TIME_PAT = Pattern.compile(
            "(\\d{1,2})\\s*[:：]\\s*(\\d{2})\\s*[-–—~～至]\\s*(\\d{1,2})\\s*[:：]\\s*(\\d{2})");
    /** 第1节 / 第一节 / 1 */
    static final Pattern PERIOD_PAT = Pattern.compile("^第?([一二三四五六七八九十]{1,2}|\\d{1,2})节?$");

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

    /** "综合实践活动体育与健康" → [综合实践活动, 体育与健康]；拆不开返回 null */
    static String[] splitBySubject(String text) {
        if (text == null || text.length() < 4) return null;
        for (String a : SUBJECT_WORDS) {
            if (!text.startsWith(a) || text.length() == a.length()) continue;
            String rest = text.substring(a.length());
            for (String b : SUBJECT_WORDS) {
                if (rest.equals(b)) return new String[]{a, b};
            }
            String[] r2 = splitBySubject(rest);
            if (r2 != null && a.length() + r2[0].length() + r2[1].length() == text.length()) {
                return new String[]{a, r2[0] + r2[1]};
            }
        }
        return null;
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
        // 上限放宽到 24：真实科目名最长在 10 字左右，24 足以兜住「语文（含阅读）」这种带括号的
        return t.length() > 24 ? t.substring(0, 24) : t;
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

        // 表头可能斜着拍，按首尾两个表头的斜率把整图 y 拉平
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
        if (slope != 0) {
            for (Line l : work) l.cy = l.cy - slope * l.cx;
            sortByCyCx(work);
        }
        // 先用粗聚类估一次列位置，把表格外的东西（班号、压在下面的另一张纸）剔掉
        double estCol0 = Double.MAX_VALUE, estColLast = -1;
        for (Row r : rough) {
            List<Hit> h = dayHitsOf(r.items);
            if (h != null && h.size() >= 3) {
                for (Hit hh : h) {
                    estCol0 = Math.min(estCol0, hh.cx);
                    estColLast = Math.max(estColLast, hh.cx);
                }
                break;
            }
        }
        if (estCol0 < Double.MAX_VALUE && estColLast > estCol0) {
            double estGap = (estColLast - estCol0) / 2.0;
            final double xMin = estCol0 - estGap * 1.05;
            final double xMax = estColLast + estGap * 0.55;
            List<Line> kept = new ArrayList<Line>();
            for (Line l : work) {
                if (l.cx >= xMin && l.cx <= xMax) kept.add(l);
            }
            if (kept.size() >= work.size() * 0.5) work = kept;
        }
        List<Row> rows = clusterRows(work, Math.max(10, rowH * 0.7));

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

        // 行标签列（"一/二/三…"）的位置：标签可能被 OCR 漏掉几个，所以只用来定位列，不用来判断行
        List<Double> labelCxList = new ArrayList<Double>();
        for (int i = headIdx + 1; i < rows.size(); i++) {
            double leftMost = Double.MAX_VALUE;
            for (Line l : rows.get(i).items) leftMost = Math.min(leftMost, l.cx);
            if (leftMost > colX.get(0) - gap * 1.2 && leftMost < leftEdge) labelCxList.add(leftMost);
        }
        double labelCx;
        if (!labelCxList.isEmpty()) {
            java.util.Collections.sort(labelCxList);
            labelCx = labelCxList.get(labelCxList.size() / 2);
        } else {
            labelCx = colX.get(0) - gap * 0.6;
        }
        double outsideLimit = labelCx - gap * 0.45;
        // 表内可能空一行（午休/大课间），行距放宽；表外那张纸靠标签列位置挡住
        double gapLimit = Math.max(rowH * 3.2, 100);

        List<JSONObject> periods = new ArrayList<JSONObject>();
        Map<Integer, Map<Integer, String>> grid = new HashMap<Integer, Map<Integer, String>>();
        double lastCy = rows.get(headIdx).cy;
        int periodNo = 0;
        int outsideRun = 0;
        int weakRun = 0;

        for (int i = headIdx + 1; i < rows.size(); i++) {
            Row r = rows.get(i);
            List<Line> right = new ArrayList<Line>();
            List<Line> left = new ArrayList<Line>();
            double leftMost = Double.MAX_VALUE;
            for (Line l : r.items) {
                leftMost = Math.min(leftMost, l.cx);
                if (l.cx < leftEdge) left.add(l);
                else right.add(l);
            }
            if (right.isEmpty()) {
                // 表格内部可能有一行空白，隔得太远才算结束
                if (r.cy - lastCy > gapLimit) break;
                continue;
            }
            // 左边跑出标签列太多：可能是表格外的杂字（班号、日期），连续的才算另一张纸
            if (leftMost < outsideLimit) {
                outsideRun++;
                if (outsideRun >= 2) break;
                continue;
            }
            outsideRun = 0;
            if (periodNo > 0 && r.cy - lastCy > gapLimit) break;

            // 没有行标签、右边又只有一两个格子的，多半是表格外的碎字（下面那张纸）
            if (left.isEmpty() && right.size() < 3) {
                weakRun++;
                if (weakRun >= 4) break;
                continue;
            }
            weakRun = 0;

            String leftText = "";
            for (Line l : left) {
                if (!leftText.isEmpty()) leftText += " ";
                leftText += l.t;
            }
            leftText = leftText.trim();

            Matcher tm = TIME_PAT.matcher(leftText);
            boolean hasTime = tm.find();
            periodNo++;

            String name = null;
            String label = left.isEmpty() ? "" : left.get(0).t.replaceAll("\\s+", "");
            if (label.matches(".*(早读|晨读|早自习).*")) name = "早读";
            else if (label.matches("^晚自习[一二三四1234]?$")) name = label;
            else {
                Matcher pm = PERIOD_PAT.matcher(label);
                if (pm.find()) {
                    int n = cnNum(pm.group(1));
                    name = n > 0 ? ("第" + n + "节") : ("第" + periodNo + "节");
                }
            }
            if (name == null) name = "第" + periodNo + "节";

            JSONObject p = new JSONObject();
            try {
                p.put("name", name);
                p.put("start", hasTime ? pad2(tm.group(1)) + ":" + tm.group(2) : "");
                p.put("end", hasTime ? pad2(tm.group(3)) + ":" + tm.group(4) : "");
            } catch (Exception ignored) {
            }
            periods.add(p);
            Map<Integer, String> rowMap = new HashMap<Integer, String>();
            grid.put(periods.size() - 1, rowMap);
            lastCy = r.cy;

            for (Line it : right) {
                List<String> parts = new ArrayList<String>();
                String whole = cleanCell(it.t);
                if (whole.isEmpty()) continue;
                if (it.w > gap * 1.45) {
                    String[] seg = it.t.replaceAll("\\s+", " ").trim().split("[\\s|｜/、,，]+");
                    List<String> tmp = new ArrayList<String>();
                    for (String sx : seg) {
                        String c = cleanCell(sx);
                        if (!c.isEmpty()) tmp.add(c);
                    }
                    if (tmp.size() >= 2 && tmp.size() <= colX.size()) parts = tmp;
                }
                if (parts.size() <= 1) {
                    String[] sp = splitBySubject(whole);
                    if (sp != null) {
                        parts.clear();
                        parts.add(sp[0]);
                        parts.add(sp[1]);
                    }
                }
                if (parts.isEmpty()) parts.add(whole);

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
                    rowMap.put(day, prev == null ? t : (prev.contains(t) ? prev : prev + " / " + t));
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
