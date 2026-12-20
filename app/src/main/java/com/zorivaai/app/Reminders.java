package com.zorivaai.app;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * Reminders that arrive when ZORIVA is closed, also after the phone restarts.
 * The page hands over the list from the customer's account; this class keeps a copy, sets one alarm for each
 * reminder and shows a notification. What was shown is reported back, so nothing is announced twice.
 */
public class Reminders extends BroadcastReceiver {
    private static final String STORE = "zv_reminders", LIST = "list", SHOWN = "shown", ACT = "com.zorivaai.app.REMIND", CHANNEL = "zv_reminders";

    private static SharedPreferences store(Context c) { return c.getSharedPreferences(STORE, Context.MODE_PRIVATE); }

    private static JSONArray read(Context c, String key) {
        try { return new JSONArray(store(c).getString(key, "[]")); } catch (Exception e) { return new JSONArray(); }
    }

    private static PendingIntent alarm(Context c, int id) {
        Intent i = new Intent(c, Reminders.class).setAction(ACT).putExtra("id", id);
        return PendingIntent.getBroadcast(c, id, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** Replaces the whole list: old alarms are removed, new ones are set. */
    static synchronized void set(Context c, JSONArray list) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        JSONArray old = read(c, LIST);
        for (int i = 0; i < old.length(); i++) am.cancel(alarm(c, old.optJSONObject(i).optInt("id")));
        JSONArray keep = new JSONArray();
        for (int i = 0; i < list.length() && i < 50; i++) {
            JSONObject r = list.optJSONObject(i);
            if (r != null && r.optInt("id") > 0 && r.optLong("at") > 0) keep.put(r);
        }
        store(c).edit().putString(LIST, keep.toString()).apply();
        schedule(c);
    }

    static synchronized void schedule(Context c) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        JSONArray list = read(c, LIST);
        for (int i = 0; i < list.length(); i++) {
            JSONObject r = list.optJSONObject(i);
            long at = Math.max(r.optLong("at") * 1000L, System.currentTimeMillis() + 1000L); // missed while the phone was off: now
            PendingIntent p = alarm(c, r.optInt("id"));
            boolean exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms();
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p); else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p);
        }
    }

    /** Reminders shown as notifications since the page last asked: [{id, at}]. */
    static synchronized String takeShown(Context c) {
        String s = read(c, SHOWN).toString();
        store(c).edit().remove(SHOWN).apply();
        return s;
    }

    /** The same clock time on the next day that counts. */
    static long next(long at, String repeat, long now, ZoneId zone) {
        ZonedDateTime d = Instant.ofEpochSecond(at).atZone(zone);
        do { d = d.plusDays("weekly".equals(repeat) ? 7 : 1); }
        while (d.toEpochSecond() <= now || "weekdays".equals(repeat) && (d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY));
        return d.toEpochSecond();
    }

    @Override
    public void onReceive(Context c, Intent in) {
        if (!ACT.equals(in.getAction())) { schedule(c); return; } // the phone restarted, or the app was updated
        if (MainActivity.visible) return; // the open app announces it by voice
        synchronized (Reminders.class) {
            int id = in.getIntExtra("id", 0);
            long now = System.currentTimeMillis() / 1000L;
            JSONArray list = read(c, LIST), keep = new JSONArray(), shown = read(c, SHOWN);
            JSONObject hit = null;
            for (int i = 0; i < list.length(); i++) {
                JSONObject r = list.optJSONObject(i);
                if (r.optInt("id") != id || r.optLong("at") > now + 60) { keep.put(r); continue; }
                hit = r;
                try {
                    shown.put(new JSONObject().put("id", id).put("at", r.optLong("at")));
                    if (!"none".equals(r.optString("repeat", "none"))) {
                        ZoneId z;
                        try { z = ZoneId.of(r.optString("zone")); } catch (Exception e) { z = ZoneId.systemDefault(); }
                        keep.put(new JSONObject(r.toString()).put("at", next(r.optLong("at"), r.optString("repeat"), now, z)));
                    }
                } catch (Exception ignored) { }
            }
            if (hit == null) return;
            store(c).edit().putString(LIST, keep.toString()).putString(SHOWN, shown.toString()).apply();
            schedule(c);
            show(c, id, hit.optString("text"));
        }
    }

    private static void show(Context c, int id, String text) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_HIGH));
        PendingIntent open = PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE);
        nm.notify(1000 + id, new Notification.Builder(c, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_popup_reminder).setContentTitle("ZORIVA reminder").setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text)).setCategory(Notification.CATEGORY_REMINDER)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open).setAutoCancel(true).build());
    }
}
