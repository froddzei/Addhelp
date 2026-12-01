package se.hemmet.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;

/**
 * Reminders the board asks for. The page sends the whole set each time:
 * {"daily":[{"h":8,"m":0}], "weekly":[{"wd":0,"h":18,"m":0,"title":"…","text":"…"}], "title":"…", "text":"…",
 *  "alarms":[{"at":ms,"title":"…","text":"…"}]}
 * Daily reminders fire every day at the given times with the latest text, weekly ones once a week
 * (wd 0 = Sunday) with the latest text; alarms fire once.
 */
final class Reminders {
    static final int MAX_DAILY = 6, MAX_ALARMS = 12, MAX_WEEKLY = 2;

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("hemmet", Context.MODE_PRIVATE);
    }

    static void save(Context c, String json) {
        try {
            new JSONObject(json); // validate
            prefs(c).edit().putString("reminders", json).apply();
        } catch (Exception ignored) { }
    }

    static JSONObject load(Context c) {
        try {
            return new JSONObject(prefs(c).getString("reminders", "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    static boolean hasAny(Context c) {
        JSONObject o = load(c);
        JSONArray d = o.optJSONArray("daily"), a = o.optJSONArray("alarms"), w = o.optJSONArray("weekly");
        return (d != null && d.length() > 0) || (a != null && a.length() > 0) || (w != null && w.length() > 0);
    }

    static PendingIntent intent(Context c, int code, String kind, int index) {
        Intent i = new Intent(c, ReminderReceiver.class)
            .setAction("se.hemmet.app.REMIND." + code)
            .putExtra("kind", kind)
            .putExtra("index", index);
        return PendingIntent.getBroadcast(c, code, i,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void scheduleAll(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        for (int k = 0; k < MAX_DAILY; k++) am.cancel(intent(c, 1000 + k, "daily", k));
        for (int k = 0; k < MAX_ALARMS; k++) am.cancel(intent(c, 2000 + k, "alarm", k));
        for (int k = 0; k < MAX_WEEKLY; k++) am.cancel(intent(c, 3000 + k, "weekly", k));

        JSONObject o = load(c);
        long now = System.currentTimeMillis();
        JSONArray daily = o.optJSONArray("daily");
        if (daily != null) {
            for (int k = 0; k < Math.min(MAX_DAILY, daily.length()); k++) {
                JSONObject d = daily.optJSONObject(k);
                if (d == null) continue;
                Calendar cal = Calendar.getInstance();
                cal.set(Calendar.HOUR_OF_DAY, Math.max(0, Math.min(23, d.optInt("h", 8))));
                cal.set(Calendar.MINUTE, Math.max(0, Math.min(59, d.optInt("m", 0))));
                cal.set(Calendar.SECOND, 0);
                cal.set(Calendar.MILLISECOND, 0);
                if (cal.getTimeInMillis() <= now + 1000) cal.add(Calendar.DAY_OF_YEAR, 1);
                set(am, cal.getTimeInMillis(), intent(c, 1000 + k, "daily", k));
            }
        }
        JSONArray weekly = o.optJSONArray("weekly");
        if (weekly != null) {
            for (int k = 0; k < Math.min(MAX_WEEKLY, weekly.length()); k++) {
                JSONObject d = weekly.optJSONObject(k);
                if (d == null) continue;
                Calendar cal = Calendar.getInstance();
                cal.set(Calendar.HOUR_OF_DAY, Math.max(0, Math.min(23, d.optInt("h", 18))));
                cal.set(Calendar.MINUTE, Math.max(0, Math.min(59, d.optInt("m", 0))));
                cal.set(Calendar.SECOND, 0);
                cal.set(Calendar.MILLISECOND, 0);
                int want = Math.max(0, Math.min(6, d.optInt("wd", 0))) + 1; // Calendar.SUNDAY = 1
                cal.add(Calendar.DAY_OF_YEAR, (want - cal.get(Calendar.DAY_OF_WEEK) + 7) % 7);
                if (cal.getTimeInMillis() <= now + 1000) cal.add(Calendar.DAY_OF_YEAR, 7);
                set(am, cal.getTimeInMillis(), intent(c, 3000 + k, "weekly", k));
            }
        }
        JSONArray alarms = o.optJSONArray("alarms");
        if (alarms != null) {
            for (int k = 0; k < Math.min(MAX_ALARMS, alarms.length()); k++) {
                JSONObject a = alarms.optJSONObject(k);
                if (a == null) continue;
                long at = a.optLong("at", 0);
                if (at > now) set(am, at, intent(c, 2000 + k, "alarm", k));
            }
        }
    }

    static void set(AlarmManager am, long at, PendingIntent pi) {
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        } catch (SecurityException e) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        }
    }

    private Reminders() { }
}
