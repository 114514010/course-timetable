package org.wyx.kcb;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * .kcb 文件：首行标识 + 键值头 + --- + JSON 正文，正文带 8 位校验摘要。
 * 头部 version=2；正文是 Schedule v2（单张课表 + 循环周 + 临时更改）。
 * 读的时候兼容 version=1 的老文件，自动迁移。
 */
public class Kcb {

    public static final int FILE_VERSION = 2;

    public static class Result {
        public boolean ok;
        public String msg;
        public JSONObject data;
    }

    public static String build(JSONObject state) {
        try {
            JSONObject payload = new JSONObject(state == null ? "{}" : state.toString());
            payload.put("app", "kcb-timetable");
            payload.put("version", FILE_VERSION);
            String body = payload.toString();
            String created = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", java.util.Locale.US)
                    .format(new java.util.Date());
            StringBuilder sb = new StringBuilder();
            sb.append("KCB\n");
            sb.append("version=").append(FILE_VERSION).append('\n');
            sb.append("created=").append(created).append('\n');
            sb.append("checksum=").append(hash8(body)).append('\n');
            sb.append("---\n");
            sb.append(body).append('\n');
            return sb.toString();
        } catch (Exception e) {
            return "KCB\nversion=2\n---\n{}";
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
            if (!text.startsWith("KCB")) {
                r.msg = "不是 .kcb 文件";
                return r;
            }
            int idx = text.indexOf("---\n");
            if (idx < 0) idx = text.indexOf("---");
            if (idx < 0) {
                r.msg = "文件头不完整";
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
            if (version != null && !version.isEmpty() && Integer.parseInt(version) > FILE_VERSION) {
                r.msg = "文件版本过高，请升级 App";
                return r;
            }
            if (checksum != null && !checksum.isEmpty() && !hash8(payload).equals(checksum)) {
                r.msg = "文件不完整或已被修改";
                return r;
            }
            JSONObject raw = new JSONObject(payload);
            JSONObject data = Schedule.migrate(raw);
            JSONArray periods = data.optJSONArray("periods");
            if (periods == null || periods.length() == 0) {
                r.msg = "文件里没有节次";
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
