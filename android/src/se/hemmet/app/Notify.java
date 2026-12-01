package se.hemmet.app;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** Notifications. Channels (API 26+) are reached by reflection because the build uses the API 23 SDK. */
final class Notify {
    static final String CHANNEL = "hemmet";

    static void ensureChannel(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            Class<?> chc = Class.forName("android.app.NotificationChannel");
            Object ch = chc.getConstructor(String.class, CharSequence.class, int.class)
                .newInstance(CHANNEL, "Påminnelser", 4 /* IMPORTANCE_HIGH */);
            chc.getMethod("setDescription", String.class)
                .invoke(ch, "Dagens sysslor och när tiden är ute");
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            NotificationManager.class.getMethod("createNotificationChannel", chc).invoke(nm, ch);
        } catch (Exception ignored) { }
    }

    /** cmd is what the board opens when the notification is tapped: "nu", "plan", "inkorg" or null for the calendar. */
    static void show(Context c, int id, String title, String text, String cmd) {
        Intent open = new Intent(c, MainActivity.class)
            .putExtra("cmd", cmd)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        show(c, id, title, text, open);
    }

    /** Opens the given activity when tapped. */
    static void show(Context c, int id, String title, String text, Intent open) {
        ensureChannel(c);
        PendingIntent pi = PendingIntent.getActivity(c, id, open,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                b = (Notification.Builder) Notification.Builder.class
                    .getConstructor(Context.class, String.class).newInstance(c, CHANNEL);
            } catch (Exception e) {
                b = new Notification.Builder(c);
            }
        } else {
            b = new Notification.Builder(c);
        }
        b.setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(new Notification.BigTextStyle().bigText(text))
            .setColor(0xFFF2B705)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setPriority(Notification.PRIORITY_HIGH)
            .setDefaults(Notification.DEFAULT_ALL);
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        try { nm.notify(id, b.build()); } catch (SecurityException ignored) { }
    }

    private Notify() { }
}
