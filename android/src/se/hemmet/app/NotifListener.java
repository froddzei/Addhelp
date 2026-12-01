package se.hemmet.app;

import android.app.Notification;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.CallLog;
import android.provider.MediaStore;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import org.json.JSONObject;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Reads notifications from other apps (Outlook, Gmail, Kivra, school apps, deliveries …) so
 * Chefen can spot things to do. Chat apps are off by default; the user can turn any app on or off.
 */
public class NotifListener extends NotificationListenerService {

    /** Never read: the system, ourselves, and SMS apps (sms are read directly instead). */
    static final Set<String> SKIP = new HashSet<String>(Arrays.asList(
        "android", "com.android.systemui", "se.hemmet.app", "com.android.vending", "com.google.android.gms",
        "com.samsung.android.messaging", "com.google.android.apps.messaging", "com.android.mms",
        "com.samsung.android.incallui", "com.android.server.telecom", "com.samsung.android.dialer",
        "com.google.android.dialer", "com.samsung.android.lool", "com.samsung.android.app.smartcapture",
        "com.sec.android.app.clockpackage", "com.google.android.deskclock"));

    /** Off until the user turns them on: private chats. */
    static final Set<String> DEFAULT_OFF = new HashSet<String>(Arrays.asList(
        "com.whatsapp", "com.facebook.orca", "org.thoughtcrime.securesms", "org.telegram.messenger",
        "com.snapchat.android", "com.instagram.android", "com.discord", "com.facebook.katana",
        "com.zhiliaoapp.musically", "com.google.android.youtube", "com.spotify.music"));

    static final Set<String> SKIP_CATEGORIES = new HashSet<String>(Arrays.asList(
        "transport", "progress", "service", "sys", "status", "navigation", "alarm", "call",
        "stopwatch", "missed_call", "location_sharing", "workout"));

    static boolean enabledFor(JSONObject sources, String pkg) {
        JSONObject apps = sources.optJSONObject("apps");
        if (apps != null && apps.has(pkg)) return apps.optBoolean(pkg, true);
        return !DEFAULT_OFF.contains(pkg);
    }

    // ---------- a call was just recorded ----------

    private ContentObserver recordings;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable look = new Runnable() {
        @Override public void run() {
            new Thread(new Runnable() { @Override public void run() { lookForCalls(); } }, "hemmet-calls").start();
        }
    };

    // ---------- a call just ended: ask what to remember ----------

    private ContentObserver calls;
    private final Runnable afterCall = new Runnable() {
        @Override public void run() {
            new Thread(new Runnable() { @Override public void run() { checkCalls(); } }, "hemmet-aftercall").start();
        }
    };

    /** A call of at least MIN_CALL_SEC that ended since last time gets a notification: "Något att komma ihåg?" */
    static final int MIN_CALL_SEC = 45;

    void checkCalls() {
        try {
            if (!Store.sources(this).optBoolean("afterCall", true)) return;
            if (!Collector.has(this, "android.permission.READ_CALL_LOG")) return;
            SharedPreferences p = Store.prefs(this);
            long since = p.getLong("lastAfterCall", 0);
            if (since == 0) { p.edit().putLong("lastAfterCall", System.currentTimeMillis()).apply(); return; }
            Cursor cur = null;
            long newest = since;
            String who = null, number = null;
            long at = 0, secs = 0;
            try {
                cur = getContentResolver().query(CallLog.Calls.CONTENT_URI,
                    new String[]{CallLog.Calls.NUMBER, CallLog.Calls.DATE, CallLog.Calls.DURATION, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE},
                    CallLog.Calls.DATE + " > ?", new String[]{String.valueOf(since)}, CallLog.Calls.DATE + " ASC");
                while (cur != null && cur.moveToNext()) {
                    long date = cur.getLong(1), dur = cur.getLong(2);
                    int type = cur.getInt(4);
                    newest = Math.max(newest, date);
                    if ((type != CallLog.Calls.INCOMING_TYPE && type != CallLog.Calls.OUTGOING_TYPE) || dur < MIN_CALL_SEC) continue;
                    number = cur.getString(0);
                    String name = cur.getString(3);
                    who = name != null && !name.isEmpty() ? name : Collector.contactName(this, number);
                    at = date;
                    secs = dur;
                }
            } finally {
                if (cur != null) cur.close();
            }
            p.edit().putLong("lastAfterCall", newest).apply();
            if (who == null) return;
            long mins = Math.max(1, Math.round(secs / 60.0));
            String clock = new java.text.SimpleDateFormat("HH:mm", new java.util.Locale("sv", "SE")).format(new java.util.Date(at + secs * 1000));
            String about = "samtalet med " + who + " (" + mins + " min, slut kl " + clock + ")";
            Intent open = new Intent(this, AssistActivity.class)
                .putExtra("about", about)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            Notify.show(this, 330, "Samtal med " + who + " (" + mins + " min)",
                "Något att komma ihåg? Tryck och säg det, så föreslår Chefen vad som ska göras.", open);
        } catch (Exception ignored) { }
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        SharedPreferences sp = Store.prefs(this);
        if (sp.getLong("lastAfterCall", 0) == 0) sp.edit().putLong("lastAfterCall", System.currentTimeMillis()).apply();
        if (calls == null) {
            calls = new ContentObserver(ui) {
                @Override public void onChange(boolean self) {
                    ui.removeCallbacks(afterCall);
                    ui.postDelayed(afterCall, 2500); // the call log is written a moment after hanging up
                }
            };
            try {
                getContentResolver().registerContentObserver(CallLog.Calls.CONTENT_URI, true, calls);
            } catch (Exception e) {
                calls = null;
            }
        }
        if (recordings != null) return;
        recordings = new ContentObserver(ui) {
            @Override public void onChange(boolean self) {
                ui.removeCallbacks(look);
                ui.postDelayed(look, 4000); // the file is written to a few times at the end of a call
            }
        };
        try {
            getContentResolver().registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, recordings);
        } catch (Exception e) {
            recordings = null;
        }
    }

    @Override
    public void onDestroy() {
        if (recordings != null) getContentResolver().unregisterContentObserver(recordings);
        if (calls != null) getContentResolver().unregisterContentObserver(calls);
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    void lookForCalls() {
        try {
            if (!Store.sources(this).optBoolean("recordings", true)) return;
            int n = Collector.findRecordings(this);
            if (n > 0) Notify.show(this, 310, n == 1 ? "Samtalet är inspelat" : n + " samtal är inspelade",
                "Tryck här, så gör Hemmet om det till text och Chefen läser det.", "inkorg");
        } catch (Exception ignored) { }
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            String pkg = sbn.getPackageName();
            if (SKIP.contains(pkg)) return;
            Notification n = sbn.getNotification();
            if (n == null) return;
            if ((n.flags & (Notification.FLAG_ONGOING_EVENT | Notification.FLAG_FOREGROUND_SERVICE | 0x200 /* group summary */)) != 0) return;
            if (n.category != null && SKIP_CATEGORIES.contains(n.category)) return;

            String label = appLabel(pkg);
            Store.sawApp(this, pkg, label);
            if (!enabledFor(Store.sources(this), pkg)) return;

            Bundle x = n.extras;
            if (x == null) return;
            String title = str(x.getCharSequence(Notification.EXTRA_TITLE));
            String text = str(x.getCharSequence(Notification.EXTRA_BIG_TEXT));
            if (text.isEmpty()) text = str(x.getCharSequence(Notification.EXTRA_TEXT));
            CharSequence[] lines = x.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
            if (lines != null && lines.length > 0) {
                StringBuilder sb = new StringBuilder(text);
                for (CharSequence l : lines) if (l != null) sb.append(sb.length() > 0 ? "\n" : "").append(l);
                text = sb.toString();
            }
            String sub = str(x.getCharSequence(Notification.EXTRA_SUB_TEXT));
            if (text.isEmpty() && title.isEmpty()) return;
            if (MainActivity.CODE_SMS.matcher(title + " " + text).matches()) return; // login codes

            String body = (title.isEmpty() ? "" : title + "\n") + text + (sub.isEmpty() ? "" : "\n(" + sub + ")");
            String key = "n:" + pkg + ":" + (title + "|" + text).hashCode();
            boolean added = Store.add(this, "notis", label + (title.isEmpty() ? "" : ": " + title), body, sbn.getPostTime(), key);
            if (added) maybeNudge();
        } catch (Exception ignored) { }
    }

    /** At most every six hours: "Chefen har N nya saker" once a few have piled up. */
    void maybeNudge() {
        int n = Store.count(this);
        long last = Store.prefs(this).getLong("lastNudge", 0);
        if (n >= 5 && System.currentTimeMillis() - last > 6 * 3600000L) {
            Store.prefs(this).edit().putLong("lastNudge", System.currentTimeMillis()).apply();
            Notify.show(this, 300, "Chefen har " + n + " nya saker", "Öppna Hemmet så går Chefen igenom dem och föreslår vad som behöver göras.", (String) null);
        }
    }

    String appLabel(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            return String.valueOf(pm.getApplicationLabel(ai));
        } catch (Exception e) {
            return pkg;
        }
    }

    static String str(CharSequence cs) {
        return cs == null ? "" : cs.toString().trim();
    }
}
