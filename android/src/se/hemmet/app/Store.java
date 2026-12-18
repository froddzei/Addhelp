package se.hemmet.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Everything the phone has collected for Chefen (sms, missed calls, notifications, call
 * transcripts, voice notes). Kept on the phone until the board picks it up.
 */
final class Store {
    static final int MAX_ITEMS = 200, MAX_SEEN = 600;

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("hemmet", Context.MODE_PRIVATE);
    }

    static synchronized boolean add(Context c, String source, String title, String text, long at, String key) {
        if (text == null || text.trim().isEmpty()) return false;
        SharedPreferences p = prefs(c);
        try {
            JSONArray seen = new JSONArray(p.getString("seen", "[]"));
            if (key != null) {
                for (int k = 0; k < seen.length(); k++) if (key.equals(seen.optString(k))) return false;
                seen.put(key);
                while (seen.length() > MAX_SEEN) seen.remove(0);
            }
            JSONArray q = new JSONArray(p.getString("queue", "[]"));
            JSONObject o = new JSONObject();
            o.put("source", source);
            o.put("title", title == null ? "" : title);
            o.put("text", text.length() > 12000 ? text.substring(0, 12000) : text);
            o.put("at", at);
            q.put(o);
            while (q.length() > MAX_ITEMS) q.remove(0);
            p.edit().putString("queue", q.toString()).putString("seen", seen.toString()).apply();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static synchronized JSONArray takeAll(Context c) {
        SharedPreferences p = prefs(c);
        try {
            JSONArray q = new JSONArray(p.getString("queue", "[]"));
            p.edit().putString("queue", "[]").apply();
            return q;
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    static synchronized int count(Context c) {
        try {
            return new JSONArray(prefs(c).getString("queue", "[]")).length();
        } catch (Exception e) {
            return 0;
        }
    }

    /** Which sources Chefen may read: {"sms":true,"calls":true,"recordings":true,"apps":{"pkg":false}} */
    static JSONObject sources(Context c) {
        try {
            JSONObject o = new JSONObject(prefs(c).getString("sources", "{}"));
            if (!o.has("sms")) o.put("sms", true);
            if (!o.has("calls")) o.put("calls", false); // missed calls are rarely worth saving
            if (!o.has("recordings")) o.put("recordings", true);
            if (!o.has("apps")) o.put("apps", new JSONObject());
            return o;
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    static void setSources(Context c, String json) {
        try {
            new JSONObject(json);
            prefs(c).edit().putString("sources", json).apply();
        } catch (Exception ignored) { }
    }

    /** Apps whose notifications have been seen: {"pkg":"Label"} */
    static synchronized void sawApp(Context c, String pkg, String label) {
        try {
            JSONObject o = new JSONObject(prefs(c).getString("apps", "{}"));
            if (!label.equals(o.optString(pkg, null))) {
                o.put(pkg, label);
                prefs(c).edit().putString("apps", o.toString()).apply();
            }
        } catch (Exception ignored) { }
    }

    static JSONObject apps(Context c) {
        try {
            return new JSONObject(prefs(c).getString("apps", "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private Store() { }
}
