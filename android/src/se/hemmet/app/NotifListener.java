package se.hemmet.app;

import android.app.Notification;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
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

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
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
            Notify.show(this, 300, "Chefen har " + n + " nya saker", "Öppna Hemmet så går Chefen igenom dem och föreslår vad som behöver göras.", null);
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
