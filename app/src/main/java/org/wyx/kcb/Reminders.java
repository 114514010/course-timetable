package org.wyx.kcb;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;

public class Reminders {

    public static final String CHANNEL = "kcb_class";
    private static final int BASE_ID = 200;
    /** 排程窗口：14 天，最多 200 条（13 节/天 × 14 天也用不满） */
    public static final int WINDOW_DAYS = 14;
    public static final int MAX_ITEMS = 200;
    private static final int SLOT_MAX = 256;

    public static void createChannel(Context c) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            NotificationChannel ch = new NotificationChannel(CHANNEL, "上课提醒", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("按节次提醒下一节课");
            ch.enableVibration(true);
            nm.createNotificationChannel(ch);
        }
    }

    private static PendingIntent intentFor(Context c, int idx) {
        Intent it = new Intent(c, AlarmReceiver.class);
        it.setAction("org.wyx.kcb.ALARM." + idx);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(c, BASE_ID + idx, it, flags);
    }

    public static void schedule(Context c, String json) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        for (int i = 0; i < SLOT_MAX; i++) {
            am.cancel(intentFor(c, i));
        }
        try {
            JSONArray arr = new JSONArray(json == null ? "[]" : json);
            boolean exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms();
            long now = System.currentTimeMillis();
            for (int i = 0; i < arr.length() && i < SLOT_MAX; i++) {
                JSONObject o = arr.getJSONObject(i);
                long at = o.optLong("at", 0);
                if (at <= now + 5000) continue;
                Intent it = new Intent(c, AlarmReceiver.class);
                it.setAction("org.wyx.kcb.ALARM." + i);
                it.putExtra("title", o.optString("title", "上课提醒"));
                it.putExtra("text", o.optString("text", ""));
                int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
                PendingIntent pi = PendingIntent.getBroadcast(c, BASE_ID + i, it, flags);
                if (exact) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
                } else {
                    am.set(AlarmManager.RTC_WAKEUP, at, pi);
                }
            }
        } catch (Exception ignored) {
        }
    }

    /**
     * 算未来 days 天的提醒条目（纯函数，不碰 UI）。
     * MainActivity 编辑后调用，BootReceiver 开机后也调用同一份逻辑。
     */
    public static String plan(Store store, int days, int max) {
        JSONArray out = new JSONArray();
        try {
            JSONObject rj = store.state.optJSONObject("remind");
            boolean on = rj == null || rj.optBoolean("enabled", true);
            if (!on) return "[]";
            int defLead = rj == null ? 5 : rj.optInt("lead", 5);
            Calendar day = Calendar.getInstance();
            for (int k = 0; k < days && out.length() < max; k++) {
                Calendar d = (Calendar) day.clone();
                d.add(Calendar.DAY_OF_MONTH, k);
                String iso = Store.isoDate(d.getTime());
                JSONArray slots = store.resolve(iso);
                for (int i = 0; i < slots.length() && out.length() < max; i++) {
                    JSONObject o = slots.optJSONObject(i);
                    if (o == null) continue;
                    if ("break".equals(o.optString("kind"))) continue;
                    String sid = o.optString("s", "");
                    if (sid.isEmpty() || !o.optBoolean("on", true)) continue;
                    JSONObject sub = store.subjectById(sid);
                    if (sub == null) continue;
                    int startMin = Store.toMin(o.optString("start", ""));
                    if (startMin <= 0) continue;
                    int lead = o.optInt("lead", defLead);
                    Calendar at = (Calendar) d.clone();
                    int m = startMin - lead;
                    at.set(Calendar.HOUR_OF_DAY, Math.max(0, m / 60));
                    at.set(Calendar.MINUTE, Math.max(0, m % 60));
                    at.set(Calendar.SECOND, 0);
                    at.set(Calendar.MILLISECOND, 0);
                    if (at.getTimeInMillis() < System.currentTimeMillis() + 10000) continue;
                    JSONObject item = new JSONObject();
                    item.put("at", at.getTimeInMillis());
                    item.put("title", sub.optString("name") + " · " + o.optString("pname"));
                    String text = o.optString("start") + "-" + o.optString("end") + " 上课";
                    if (!o.optString("note").isEmpty()) text += " · " + o.optString("note");
                    if (o.optBoolean("ov")) text += "（临时更改）";
                    item.put("text", text);
                    out.put(item);
                }
            }
        } catch (Exception ignored) {
        }
        return out.toString();
    }

    /** 无 Activity 场景（开机 / 升级后）重新排程 */
    public static void reschedule(Context c) {
        try {
            Store s = Store.load(c);
            schedule(c, plan(s, WINDOW_DAYS, MAX_ITEMS));
        } catch (Exception ignored) {
        }
    }

    /** 开机、应用被覆盖安装、部分厂商的快速开机广播 → 重排 */
    public static class BootReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent intent) {
            if (intent == null) return;
            String a = intent.getAction();
            if (Intent.ACTION_BOOT_COMPLETED.equals(a)
                    || Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)
                    || "android.intent.action.QUICKBOOT_POWERON".equals(a)
                    || "com.htc.intent.action.QUICKBOOT_POWERON".equals(a)) {
                reschedule(c);
            }
        }
    }

    public static class AlarmReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent intent) {
            String title = intent.getStringExtra("title");
            String text = intent.getStringExtra("text");
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            createChannel(c);

            Intent open = new Intent(c, MainActivity.class);
            open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pi = PendingIntent.getActivity(c, 900, open, flags);

            Notification.Builder b;
            if (Build.VERSION.SDK_INT >= 26) {
                b = new Notification.Builder(c, CHANNEL);
            } else {
                b = new Notification.Builder(c);
                b.setPriority(Notification.PRIORITY_HIGH);
            }
            b.setSmallIcon(android.R.drawable.ic_popup_reminder)
                    .setContentTitle(title == null ? "上课提醒" : title)
                    .setContentText(text == null ? "" : text)
                    .setAutoCancel(true)
                    .setContentIntent(pi);
            nm.notify((int) (System.currentTimeMillis() % 100000), b.build());
        }
    }
}
