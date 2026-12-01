package se.hemmet.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.CallLog;
import android.provider.ContactsContract;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

/** Looks through the phone for things Chefen should know about since the last look. */
final class Collector {
    static final long FIRST_LOOKBACK = 3 * 86400000L;

    static boolean has(Context c, String perm) {
        return Build.VERSION.SDK_INT < 23 || c.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
    }

    /** Runs on a background thread. Returns the number of new items. */
    static synchronized int scan(Context c) {
        JSONObject src = Store.sources(c);
        int n = 0;
        if (src.optBoolean("sms", true) && has(c, "android.permission.READ_SMS")) n += scanSms(c);
        if (src.optBoolean("calls", true) && has(c, "android.permission.READ_CALL_LOG")) n += scanMissedCalls(c);
        if (src.optBoolean("recordings", true)) findRecordings(c);
        return n;
    }

    static long since(SharedPreferences p, String key) {
        long v = p.getLong(key, 0);
        return v > 0 ? v : System.currentTimeMillis() - FIRST_LOOKBACK;
    }

    static int scanSms(Context c) {
        SharedPreferences p = Store.prefs(c);
        long since = since(p, "lastSms"), newest = since;
        int n = 0;
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(Uri.parse("content://sms/inbox"),
                new String[]{"_id", "address", "body", "date"}, "date > ?",
                new String[]{String.valueOf(since)}, "date ASC");
            while (cur != null && cur.moveToNext()) {
                String body = cur.getString(2);
                long date = cur.getLong(3);
                newest = Math.max(newest, date);
                if (body == null || MainActivity.CODE_SMS.matcher(body).matches()) continue;
                String who = contactName(c, cur.getString(1));
                if (Store.add(c, "sms", "Sms från " + who + " (" + MainActivity.when(date) + ")", body, date, "s:" + cur.getLong(0))) n++;
            }
        } catch (Exception ignored) {
        } finally {
            if (cur != null) cur.close();
        }
        p.edit().putLong("lastSms", newest).apply();
        return n;
    }

    static int scanMissedCalls(Context c) {
        SharedPreferences p = Store.prefs(c);
        long since = since(p, "lastCalls"), newest = since;
        int n = 0;
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(CallLog.Calls.CONTENT_URI,
                new String[]{CallLog.Calls._ID, CallLog.Calls.NUMBER, CallLog.Calls.DATE, CallLog.Calls.CACHED_NAME},
                CallLog.Calls.TYPE + " = ? AND " + CallLog.Calls.DATE + " > ?",
                new String[]{String.valueOf(CallLog.Calls.MISSED_TYPE), String.valueOf(since)},
                CallLog.Calls.DATE + " ASC");
            while (cur != null && cur.moveToNext()) {
                String number = cur.getString(1);
                long date = cur.getLong(2);
                newest = Math.max(newest, date);
                if (number == null || number.isEmpty() || calledBack(c, number, date)) continue;
                String name = cur.getString(3);
                String who = name != null && !name.isEmpty() ? name : contactName(c, number);
                String text = "Missat samtal från " + who + (who.equals(number) ? "" : " (" + number + ")")
                    + ", " + MainActivity.when(date) + ". Ingen har ringt tillbaka än.";
                if (Store.add(c, "samtal", "Missat samtal från " + who, text, date, "m:" + cur.getLong(0))) n++;
            }
        } catch (Exception ignored) {
        } finally {
            if (cur != null) cur.close();
        }
        p.edit().putLong("lastCalls", newest).apply();
        return n;
    }

    static boolean calledBack(Context c, String number, long after) {
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(CallLog.Calls.CONTENT_URI, new String[]{CallLog.Calls._ID},
                CallLog.Calls.NUMBER + " = ? AND " + CallLog.Calls.DATE + " > ? AND " + CallLog.Calls.DURATION + " > 0",
                new String[]{number, String.valueOf(after)}, null);
            return cur != null && cur.getCount() > 0;
        } catch (Exception e) {
            return false;
        } finally {
            if (cur != null) cur.close();
        }
    }

    /** New call recordings (Samsung names them "Samtalsinspelning …" or "Call recording …") go on the transcription queue. */
    static synchronized int findRecordings(Context c) {
        String perm = Build.VERSION.SDK_INT >= 33 ? "android.permission.READ_MEDIA_AUDIO" : "android.permission.READ_EXTERNAL_STORAGE";
        if (!has(c, perm)) return 0;
        SharedPreferences p = Store.prefs(c);
        int n = 0;
        if (!p.getBoolean("rec14", false)) { // until 1.3 a call that failed was forgotten: look again
            p.edit().putBoolean("rec14", true).putLong("lastRec", System.currentTimeMillis() - FIRST_LOOKBACK).putString("recQueue", "[]").apply();
        }
        long sinceSec = since(p, "lastRec") / 1000, newestSec = sinceSec;
        Cursor cur = null;
        try {
            JSONArray q = new JSONArray(p.getString("recQueue", "[]"));
            cur = c.getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                new String[]{"_id", "_display_name", "date_added", "duration", "_data"},
                "date_added > ? AND (_data LIKE ? OR _data LIKE ? OR _display_name LIKE ? OR _display_name LIKE ? OR _display_name LIKE ?)",
                new String[]{String.valueOf(sinceSec), "%/Call/%", "%/Call recordings/%", "Samtal %", "Samtalsinspelning%", "Call %"},
                "date_added ASC");
            while (cur != null && cur.moveToNext()) {
                long id = cur.getLong(0), added = cur.getLong(2);
                newestSec = Math.max(newestSec, added);
                JSONObject o = new JSONObject();
                o.put("uri", Uri.withAppendedPath(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, String.valueOf(id)).toString());
                o.put("name", cur.getString(1));
                o.put("at", added * 1000);
                o.put("ms", cur.getLong(3));
                o.put("id", id);
                q.put(o);
                n++;
            }
            p.edit().putString("recQueue", q.toString()).putLong("lastRec", newestSec * 1000).apply();
        } catch (Exception ignored) {
        } finally {
            if (cur != null) cur.close();
        }
        return n;
    }

    static String contactName(Context c, String number) {
        if (number == null) return "okänt nummer";
        if (!has(c, "android.permission.READ_CONTACTS")) return number;
        Cursor cur = null;
        try {
            Uri u = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number));
            cur = c.getContentResolver().query(u, new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null);
            if (cur != null && cur.moveToFirst()) return cur.getString(0);
        } catch (Exception ignored) {
        } finally {
            if (cur != null) cur.close();
        }
        return number;
    }

    private Collector() { }
}
