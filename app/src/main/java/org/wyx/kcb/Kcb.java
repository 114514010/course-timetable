package org.wyx.kcb;

import org.json.JSONObject;

/** .kcb 文件：首行标识 + 键值头 + --- + JSON 正文，正文带 8 位校验摘要。 */
public class Kcb {

    public static class Result {
        public boolean ok;
        public String msg;
        public JSONObject data;
    }

    public static String build(JSONObject state) {
        try {
            JSONObject payload = new JSONObject();
            payload.put("app", "kcb-timetable");
            payload.put("version", state.optInt("version", 1));
            payload.put("profiles", state.optJSONArray("profiles"));
            payload.put("activeProfile", state.optString("activeProfile"));
            payload.put("subjects", state.optJSONArray("subjects"));
            payload.put("lessons", state.optJSONObject("lessons"));
            payload.put("weekMode", state.optString("weekMode", "auto"));
            payload.put("termStart", state.optString("termStart"));
            payload.put("remind", state.optJSONObject("remind"));
            String body = payload.toString();
            String created = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", java.util.Locale.US)
                    .format(new java.util.Date());
            StringBuilder sb = new StringBuilder();
            sb.append("KCB\n");
            sb.append("version=1\n");
            sb.append("created=").append(created).append('\n');
            sb.append("checksum=").append(hash8(body)).append('\n');
            sb.append("---\n");
            sb.append(body).append('\n');
            return sb.toString();
        } catch (Exception e) {
            return "KCB\nversion=1\n---\n{}";
        }
    }

    public static Result parse(String text) {
        Result r = new Result();
        try {
            if (text == null) {
                r.msg = "文件是空的";
                return r;
            }
            if (text.length() > 0 && text.charAt(0) == '\uFEFF') text = text.substring(1);
            int idx = text.indexOf("---");
            if (!text.startsWith("KCB") || idx < 0) {
                r.msg = "不是 .kcb 文件";
                return r;
            }
            String head = text.substring(0, idx);
            String payload = text.substring(idx + 3).trim();
            String version = null, checksum = null;
            for (String line : head.split("\r?\n")) {
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String k = line.substring(0, eq).trim();
                String v = line.substring(eq + 1).trim();
                if ("version".equals(k)) version = v;
                if ("checksum".equals(k)) checksum = v;
            }
            if (version != null && !version.isEmpty() && Integer.parseInt(version) > 1) {
                r.msg = "文件版本过高，请升级 App";
                return r;
            }
            if (checksum != null && !checksum.isEmpty() && !hash8(payload).equals(checksum)) {
                r.msg = "文件不完整或已被修改";
                return r;
            }
            JSONObject data = new JSONObject(payload);
            if (data.optJSONArray("profiles") == null || data.optJSONArray("profiles").length() == 0) {
                r.msg = "文件里没有作息表";
                return r;
            }
            r.ok = true;
            r.data = data;
            return r;
        } catch (Exception e) {
            r.msg = "文件格式有误";
            return r;
        }
    }

    static String hash8(String s) {
        long h = 5381;
        for (int i = 0; i < s.length(); i++) {
            h = ((h * 33) ^ s.charAt(i)) & 0xFFFFFFFFL;
        }
        long h2 = 2166136261L;
        for (int i = 0; i < s.length(); i++) {
            h2 = ((h2 ^ s.charAt(i)) * 16777619L) & 0xFFFFFFFFL;
        }
        String hex = Long.toHexString(h) + Long.toHexString(h2);
        return hex.length() > 8 ? hex.substring(0, 8) : hex;
    }
}
