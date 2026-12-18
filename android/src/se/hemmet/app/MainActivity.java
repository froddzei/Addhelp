package se.hemmet.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentUris;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.CalendarContract;
import android.provider.Settings;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Hemmet: the shared household board (a Claude artifact) in a WebView, plus a
 * small bridge so the board can reach the phone: SMS and calendar (only what the
 * user picks in a native dialog), text shared from other apps, reminders and
 * text-to-speech.
 */
public class MainActivity extends Activity {

    static final String BOARD_URL = "https://claude.ai/artifact/XHbLuGeoXgB7MeBucbijN8";
    static final String[] ALLOWED_HOSTS = {
        "claude.ai", "claude.com", "anthropic.com", "claudeusercontent.com", "cloudflare.com"
    };
    static final long DAY = 86400000L;
    static final int REQ_FILE = 11, REQ_PERM = 12, REQ_VOICE = 13, REQ_ACCESS = 14, REQ_SETUP = 15, REQ_CONNECT = 16;
    static final Pattern CODE_SMS = Pattern.compile(
        "(?is).*(kod|code|verifier|engångs|lösenord|password|bankid|otp).*\\b\\d{4,8}\\b.*");

    WebView web;
    ValueCallback<Uri[]> fileCallback;
    TextToSpeech tts;
    Dictation dictation;
    boolean ttsReady;
    final Handler ui = new Handler(Looper.getMainLooper());

    // Collected items wait in Store (on the phone) until the board picks them up.
    final Object lock = new Object();
    String pendingCommand = null;
    volatile long lastBridgeContact = 0;
    boolean transcribing = false;

    Runnable afterPermission;
    String permissionAsked;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Notify.ensureChannel(this);
        getWindow().setStatusBarColor(Color.parseColor("#eef2f0"));
        if (Build.VERSION.SDK_INT >= 23) {
            getWindow().getDecorView().setSystemUiVisibility(0x00002000); // light status bar
        }

        web = new WebView(this);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportMultipleWindows(false);
        s.setTextZoom(100);
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(web, true);
        web.addJavascriptInterface(new Bridge(), "HemmetAndroid");

        web.setWebViewClient(new WebViewClient() {
            // API 24+ overload; the build SDK (23) does not declare it, so no @Override.
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                if (!req.isForMainFrame()) return false;
                return keepOrOpen(req.getUrl());
            }

            @Override
            @SuppressWarnings("deprecation")
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return keepOrOpen(Uri.parse(url));
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = cb;
                try {
                    startActivityForResult(params.createIntent(), REQ_FILE);
                } catch (Exception e) {
                    fileCallback = null;
                    cb.onReceiveValue(null);
                    return false;
                }
                return true;
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                request.deny(); // the board never needs camera or microphone through the page
            }
        });

        handleIntent(getIntent());
        if (saved != null) web.restoreState(saved);
        else web.loadUrl(BOARD_URL);
    }

    static boolean isAllowed(Uri u) {
        if (u == null || !"https".equals(u.getScheme()) || u.getHost() == null) return false;
        String h = u.getHost().toLowerCase(Locale.ROOT);
        for (String a : ALLOWED_HOSTS) if (h.equals(a) || h.endsWith("." + a)) return true;
        return false;
    }

    boolean keepOrOpen(Uri u) {
        if (isAllowed(u)) return false;
        openExternal(u);
        return true;
    }

    void openExternal(Uri u) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, u));
        } catch (Exception e) {
            toast("Kunde inte öppna länken");
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    void handleIntent(Intent i) {
        if (i == null) return;
        if (Intent.ACTION_SEND.equals(i.getAction())) {
            CharSequence text = i.getCharSequenceExtra(Intent.EXTRA_TEXT);
            String subject = i.getStringExtra(Intent.EXTRA_SUBJECT);
            if (text != null && text.length() > 0) {
                long now = System.currentTimeMillis();
                Store.add(this, "delat", subject == null ? "" : subject, text.toString(), now, null);
                toast("Chefen har fått texten");
                shareFallback(text.toString(), now);
            }
            i.setAction(null);
        }
        String cmd = i.getStringExtra("cmd");
        if (cmd != null) {
            synchronized (lock) { pendingCommand = cmd; }
            i.removeExtra("cmd");
        }
    }

    void addPending(String source, String title, String text, long at) {
        Store.add(this, source, title, text, at, null);
    }

    /** If the board never picks the text up (bridge not reachable in this view), put it on the clipboard. */
    void shareFallback(final String text, final long at) {
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (lastBridgeContact >= at) return;
                ClipboardManager cb = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cb != null) cb.setPrimaryClip(ClipData.newPlainText("Hemmet", text));
                toast("Texten är kopierad. Klistra in den i Chefens inkorg.");
            }
        }, 9000);
    }

    // ---------- access to the phone ----------

    static final String[] ACCESS = {
        "android.permission.READ_SMS", "android.permission.READ_CALL_LOG", "android.permission.READ_CONTACTS",
        "android.permission.READ_CALENDAR", "android.permission.RECORD_AUDIO", "android.permission.ACCESS_COARSE_LOCATION"
    };

    // ---------- setup guide: turns on, one step at a time, everything Hemmet needs ----------

    boolean setupRunning, setupAway;
    final java.util.HashSet<String> setupTried = new java.util.HashSet<String>();

    boolean batteryOk() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        return pm == null || pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    ArrayList<String> missingPermissions() {
        ArrayList<String> need = new ArrayList<String>();
        for (String p : ACCESS) if (!hasPermission(p)) need.add(p);
        if (Build.VERSION.SDK_INT >= 33) {
            if (!hasPermission("android.permission.READ_MEDIA_AUDIO")) need.add("android.permission.READ_MEDIA_AUDIO");
            if (!hasPermission("android.permission.POST_NOTIFICATIONS")) need.add("android.permission.POST_NOTIFICATIONS");
        } else if (!hasPermission("android.permission.READ_EXTERNAL_STORAGE")) {
            need.add("android.permission.READ_EXTERNAL_STORAGE");
        }
        return need;
    }

    /** What is still off, in the person's words. Empty when all is on. */
    ArrayList<String> missingInWords() {
        ArrayList<String> out = new ArrayList<String>();
        if (!notifAccessEnabled()) out.add("Läsa notiser (mejl, Kivra, nya inspelningar, notisen efter samtal)");
        if (!hasPermission("android.permission.READ_CALL_LOG")) out.add("Samtalsloggen (missade samtal, notisen efter samtal)");
        if (Build.VERSION.SDK_INT >= 33 && !hasPermission("android.permission.POST_NOTIFICATIONS")) out.add("Skicka notiser (påminnelser)");
        if (!hasPermission("android.permission.RECORD_AUDIO")) out.add("Mikrofonen (prata in)");
        if (!batteryOk()) out.add("Köras i bakgrunden (annars stänger Samsung av Hemmet)");
        if (!hasPermission("android.permission.READ_SMS")) out.add("Sms");
        if (!hasPermission("android.permission.READ_CALENDAR")) out.add("Kalendern");
        return out;
    }

    void setupAll() {
        setupRunning = true;
        setupTried.clear();
        setupNext();
    }

    void setupNext() {
        if (!setupRunning) return;
        ArrayList<String> need = missingPermissions();
        if (!need.isEmpty() && setupTried.add("perms")) {
            requestPermissions(need.toArray(new String[0]), REQ_SETUP);
            return;
        }
        if (!notifAccessEnabled()) {
            if (setupTried.add("notif")) { setupAway = true; openNotificationAccess(); return; }
            if (setupTried.add("restricted")) {
                setupAway = true;
                openAppDetails();
                toast("Var Hemmet gråmarkerad i listan? Tryck på ⋮ uppe till höger här, välj Tillåt begränsade inställningar och gå sedan tillbaka.");
                return;
            }
            if (setupTried.add("notif2")) { setupAway = true; openNotificationAccess(); return; }
        }
        if (!batteryOk() && setupTried.add("battery")) { setupAway = true; openBatterySettings(); return; }
        setupRunning = false;
        ArrayList<String> left = missingInWords();
        toast(left.isEmpty() ? "Allt är på. Nu kan Hemmet hålla koll åt er." : left.size() + " saker är fortfarande av. Listan finns under kugghjulet i Hemmet.");
        collectInBackground();
    }

    void openAppDetails() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
        } catch (Exception ignored) { }
    }

    void openBatterySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                toast("Välj Hemmet och sedan Obegränsad.");
            } catch (Exception ignored) { }
        }
    }

    /** Once a day at most, the app itself says what is missing, in case the board has not shown it. */
    void maybeAskSetup() {
        final SharedPreferences p = Store.prefs(this);
        if (setupRunning || p.getBoolean("setupNever", false)) return;
        if (System.currentTimeMillis() - p.getLong("setupAsked", 0) < 86400000L) return;
        ArrayList<String> left = missingInWords();
        if (left.isEmpty()) return;
        p.edit().putLong("setupAsked", System.currentTimeMillis()).apply();
        StringBuilder sb = new StringBuilder("För att Hemmet ska kunna hålla koll behöver det här slås på:\n");
        for (String s : left) sb.append("\n• ").append(s);
        sb.append("\n\nTryck Slå på, så går Hemmet igenom det steg för steg. Det som Android inte låter en app slå på själv öppnar Hemmet rätt sida för.");
        new AlertDialog.Builder(this)
            .setTitle("Hemmet behöver några inställningar")
            .setMessage(sb.toString())
            .setPositiveButton("Slå på", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int w) { setupAll(); }
            })
            .setNegativeButton("Senare", null)
            .setNeutralButton("Fråga inte igen", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int w) { p.edit().putBoolean("setupNever", true).apply(); }
            })
            .show();
    }

    /** Asks for everything Chefen can use in one go (adb can grant the same without dialogs). */
    void requestAccess() {
        ArrayList<String> need = new ArrayList<String>();
        for (String p : ACCESS) if (!hasPermission(p)) need.add(p);
        if (Build.VERSION.SDK_INT >= 33) {
            if (!hasPermission("android.permission.READ_MEDIA_AUDIO")) need.add("android.permission.READ_MEDIA_AUDIO");
            if (!hasPermission("android.permission.POST_NOTIFICATIONS")) need.add("android.permission.POST_NOTIFICATIONS");
        } else if (!hasPermission("android.permission.READ_EXTERNAL_STORAGE")) {
            need.add("android.permission.READ_EXTERNAL_STORAGE");
        }
        if (need.isEmpty()) {
            if (!notifAccessEnabled()) openNotificationAccess();
            else collectInBackground();
            return;
        }
        requestPermissions(need.toArray(new String[0]), REQ_ACCESS);
    }

    boolean notifAccessEnabled() {
        String flat = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return flat != null && flat.contains(getPackageName());
    }

    void openNotificationAccess() {
        try {
            startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"));
            toast("Slå på Hemmet i listan, så kan Chefen läsa notiser från mejl och andra appar.");
        } catch (Exception e) {
            toast("Öppna Inställningar → Meddelanden → Åtkomst till aviseringar och slå på Hemmet.");
        }
    }

    /** RoleManager is API 29; the build SDK is 23. */
    boolean isAssistant() {
        try {
            Object rm = getSystemService("role");
            return rm != null && (Boolean) rm.getClass().getMethod("isRoleHeld", String.class).invoke(rm, "android.app.role.ASSISTANT");
        } catch (Exception e) {
            return false;
        }
    }

    void openAssistantSettings() {
        for (String a : new String[]{"android.settings.VOICE_INPUT_SETTINGS", "android.settings.MANAGE_DEFAULT_APPS_SETTINGS", "android.settings.SETTINGS"}) {
            try {
                startActivity(new Intent(a));
                toast("Välj Digital assistentapp och sedan Hemmet.");
                return;
            } catch (Exception ignored) { }
        }
    }

    void collectInBackground() {
        new Thread(new Runnable() {
            @Override public void run() {
                Collector.scan(MainActivity.this);
                ui.post(new Runnable() { @Override public void run() { processRecordings(); } });
            }
        }, "hemmet-collect").start();
    }

    /** Puts calls that failed back on the queue: all of them, or only those that may work by themselves now. */
    void retryRecordings(boolean all) {
        SharedPreferences p = Store.prefs(this);
        try {
            JSONArray f = new JSONArray(p.getString("recFailed", "[]")), q = new JSONArray(p.getString("recQueue", "[]")), keep = new JSONArray();
            for (int k = 0; k < f.length(); k++) {
                JSONObject j = f.getJSONObject(k);
                if (all || (j.optBoolean("later") && j.optInt("tries") < 3)) {
                    j.put("tries", j.optInt("tries") + 1);
                    q.put(j);
                } else keep.put(j);
            }
            String now = p.getString("recNow", ""); // the app was closed in the middle of this one
            if (!transcribing && !now.isEmpty()) {
                JSONObject j = new JSONObject(now);
                j.put("tries", j.optInt("tries") + 1);
                if (j.optInt("tries") < 4) q.put(j);
                p.edit().remove("recNow").apply();
            }
            p.edit().putString("recQueue", q.toString()).putString("recFailed", keep.toString()).apply();
            if (all) p.edit().remove("transcribeError").apply();
        } catch (Exception ignored) { }
        processRecordings();
    }

    /** Transcribes queued call recordings one at a time while the app is open. */
    void processRecordings() {
        if (transcribing || !hasPermission("android.permission.RECORD_AUDIO")) return;
        final SharedPreferences p = Store.prefs(this);
        final JSONObject job;
        try {
            JSONArray q = new JSONArray(p.getString("recQueue", "[]"));
            if (q.length() == 0) return;
            job = q.getJSONObject(0);
            q.remove(0);
            p.edit().putString("recQueue", q.toString()).apply();
        } catch (Exception e) {
            return;
        }
        transcribing = true;
        p.edit().putString("transcribeNow", job.optString("name")).putString("recNow", job.toString()).apply();
        Transcriber.run(getApplicationContext(), Uri.parse(job.optString("uri")), new Transcriber.Done() {
            @Override public void done(String text, String error, final boolean later) {
                transcribing = false;
                p.edit().remove("transcribeNow").remove("recNow").apply();
                String name = job.optString("name").replaceAll("\\.[A-Za-z0-9]+$", "").replace('_', ' ');
                if (text != null) {
                    Store.add(MainActivity.this, "samtal", "Samtal: " + name, "Utskrift av inspelat samtal (" + name + "):\n" + text,
                        job.optLong("at"), "r:" + job.optLong("id"));
                    p.edit().remove("transcribeError").apply();
                } else {
                    try { // never lose a call: keep it, so it can be tried again
                        job.put("error", error);
                        job.put("later", later);
                        JSONArray f = new JSONArray(p.getString("recFailed", "[]"));
                        f.put(job);
                        while (f.length() > 20) f.remove(0);
                        p.edit().putString("recFailed", f.toString()).putString("transcribeError", name + ": " + error).apply();
                    } catch (Exception ignored) { }
                }
                // The recognizer needs a moment between two calls (error 11 if started at once).
                ui.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (later) retryRecordings(false);
                        else processRecordings();
                    }
                }, later ? 5000 : 2500);
            }
        });
    }

    // ---------- permissions ----------

    void withPermission(String perm, Runnable then) {
        if (Build.VERSION.SDK_INT < 23 || checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) {
            then.run();
            return;
        }
        afterPermission = then;
        permissionAsked = perm;
        requestPermissions(new String[]{perm}, REQ_PERM);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (code == REQ_SETUP) { setupNext(); return; }
        if (code == REQ_ACCESS) {
            if (!notifAccessEnabled()) openNotificationAccess();
            collectInBackground();
            return;
        }
        if (code != REQ_PERM) return;
        Runnable r = afterPermission;
        afterPermission = null;
        boolean ok = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
        if (ok && r != null) {
            r.run();
        } else if (!ok) {
            String what = "android.permission.READ_SMS".equals(permissionAsked) ? "sms"
                : "android.permission.READ_CALENDAR".equals(permissionAsked) ? "kalendern"
                : "android.permission.RECORD_AUDIO".equals(permissionAsked) ? "mikrofonen" : "påminnelser";
            toast("Hemmet fick inte tillgång till " + what + ". Du kan ändra det under Inställningar → Appar → Hemmet.");
        }
    }

    boolean hasPermission(String perm) {
        return Build.VERSION.SDK_INT < 23 || checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
    }

    // ---------- SMS ----------

    void pickSms(final int days) {
        withPermission("android.permission.READ_SMS", new Runnable() {
            @Override public void run() { showSmsPicker(days); }
        });
    }

    void showSmsPicker(int days) {
        final List<String[]> rows = new ArrayList<String[]>(); // address, body, date
        long since = System.currentTimeMillis() - days * DAY;
        Cursor c = null;
        try {
            c = getContentResolver().query(Uri.parse("content://sms/inbox"),
                new String[]{"address", "body", "date"}, "date > ?",
                new String[]{String.valueOf(since)}, "date DESC");
            while (c != null && c.moveToNext() && rows.size() < 150) {
                String body = c.getString(1);
                if (body == null || CODE_SMS.matcher(body).matches()) continue; // never send login codes
                rows.add(new String[]{c.getString(0), body, String.valueOf(c.getLong(2))});
            }
        } catch (Exception e) {
            toast("Kunde inte läsa sms: " + e.getMessage());
            return;
        } finally {
            if (c != null) c.close();
        }
        if (rows.isEmpty()) {
            toast("Inga sms de senaste " + days + " dagarna");
            return;
        }
        String[] labels = new String[rows.size()];
        final boolean[] checked = new boolean[rows.size()];
        for (int k = 0; k < rows.size(); k++) {
            String[] r = rows.get(k);
            String body = r[1].replace('\n', ' ');
            if (body.length() > 140) body = body.substring(0, 140) + "…";
            labels[k] = (r[0] == null ? "Okänd" : r[0]) + " · " + when(Long.parseLong(r[2])) + "\n" + body;
        }
        new AlertDialog.Builder(this)
            .setTitle("Vilka sms ska Chefen läsa?")
            .setMultiChoiceItems(labels, checked, new DialogInterface.OnMultiChoiceClickListener() {
                @Override public void onClick(DialogInterface d, int which, boolean isChecked) { checked[which] = isChecked; }
            })
            .setPositiveButton("Skicka till Chefen", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int w) {
                    int n = 0;
                    for (int k = 0; k < rows.size(); k++) {
                        if (!checked[k]) continue;
                        String[] r = rows.get(k);
                        addPending("sms", "Sms från " + r[0] + " (" + when(Long.parseLong(r[2])) + ")", r[1], Long.parseLong(r[2]));
                        n++;
                    }
                    toast(n == 0 ? "Inget valt" : "Skickade " + n + " sms till Chefen");
                }
            })
            .setNegativeButton("Avbryt", null)
            .show();
    }

    // ---------- Calendar (Outlook syncs here when "Synka kalendrar" is on) ----------

    void pickCalendar(final int days) {
        withPermission("android.permission.READ_CALENDAR", new Runnable() {
            @Override public void run() { showCalendarPicker(days); }
        });
    }

    void showCalendarPicker(int days) {
        final List<String[]> rows = new ArrayList<String[]>(); // title, begin, end, allDay, location, calendar, description
        long now = System.currentTimeMillis();
        Uri.Builder b = CalendarContract.Instances.CONTENT_URI.buildUpon();
        ContentUris.appendId(b, now - 2 * 3600000L);
        ContentUris.appendId(b, now + days * DAY);
        Cursor c = null;
        try {
            c = getContentResolver().query(b.build(), new String[]{
                CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
                CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.EVENT_LOCATION,
                CalendarContract.Instances.CALENDAR_DISPLAY_NAME, CalendarContract.Instances.DESCRIPTION
            }, null, null, CalendarContract.Instances.BEGIN + " ASC");
            while (c != null && c.moveToNext() && rows.size() < 200) {
                rows.add(new String[]{c.getString(0), String.valueOf(c.getLong(1)), String.valueOf(c.getLong(2)),
                    String.valueOf(c.getInt(3)), c.getString(4), c.getString(5), c.getString(6)});
            }
        } catch (Exception e) {
            toast("Kunde inte läsa kalendern: " + e.getMessage());
            return;
        } finally {
            if (c != null) c.close();
        }
        if (rows.isEmpty()) {
            toast("Inget i kalendern de närmaste " + days + " dagarna. Tips: slå på kalendersynk i Outlook-appen.");
            return;
        }
        String[] labels = new String[rows.size()];
        final boolean[] checked = new boolean[rows.size()];
        for (int k = 0; k < rows.size(); k++) {
            String[] r = rows.get(k);
            labels[k] = whenEvent(Long.parseLong(r[1]), "1".equals(r[3])) + " · " + nz(r[0], "(utan titel)")
                + (r[5] != null ? "\n" + r[5] : "");
        }
        new AlertDialog.Builder(this)
            .setTitle("Vilka händelser ska Chefen titta på?")
            .setMultiChoiceItems(labels, checked, new DialogInterface.OnMultiChoiceClickListener() {
                @Override public void onClick(DialogInterface d, int which, boolean isChecked) { checked[which] = isChecked; }
            })
            .setPositiveButton("Skicka till Chefen", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int w) {
                    int n = 0;
                    for (int k = 0; k < rows.size(); k++) {
                        if (!checked[k]) continue;
                        String[] r = rows.get(k);
                        boolean allDay = "1".equals(r[3]);
                        StringBuilder t = new StringBuilder();
                        t.append("Kalenderhändelse: ").append(nz(r[0], "(utan titel)"));
                        t.append("\nNär: ").append(whenEvent(Long.parseLong(r[1]), allDay));
                        if (!allDay) t.append("–").append(new SimpleDateFormat("HH:mm", new Locale("sv", "SE")).format(new Date(Long.parseLong(r[2]))));
                        if (r[4] != null && r[4].length() > 0) t.append("\nPlats: ").append(r[4]);
                        if (r[5] != null) t.append("\nKalender: ").append(r[5]);
                        if (r[6] != null && r[6].trim().length() > 0) {
                            String d0 = r[6].trim();
                            t.append("\nBeskrivning: ").append(d0.length() > 400 ? d0.substring(0, 400) + "…" : d0);
                        }
                        addPending("kalender", nz(r[0], "Kalenderhändelse"), t.toString(), Long.parseLong(r[1]));
                        n++;
                    }
                    toast(n == 0 ? "Inget valt" : "Skickade " + n + " händelser till Chefen");
                }
            })
            .setNegativeButton("Avbryt", null)
            .show();
    }

    static String nz(String s, String fallback) { return s == null || s.trim().isEmpty() ? fallback : s; }

    static String when(long t) {
        return new SimpleDateFormat("EEE d MMM HH:mm", new Locale("sv", "SE")).format(new Date(t));
    }

    static String whenEvent(long t, boolean allDay) {
        return new SimpleDateFormat(allDay ? "EEE d MMM" : "EEE d MMM HH:mm", new Locale("sv", "SE")).format(new Date(t));
    }

    // ---------- speech ----------

    void speak(final String text) {
        if (tts == null) {
            tts = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
                @Override public void onInit(int status) {
                    ttsReady = status == TextToSpeech.SUCCESS;
                    if (ttsReady) {
                        tts.setLanguage(new Locale("sv", "SE"));
                        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "hemmet");
                    }
                }
            });
        } else if (ttsReady) {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "hemmet");
        }
    }

    // ---------- lifecycle ----------

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        if (req == REQ_CONNECT) {
            // The board learns about a new connector when it is loaded again.
            web.reload();
            ui.postDelayed(new Runnable() {
                @Override public void run() { synchronized (lock) { pendingCommand = "outlook"; } }
            }, 4000);
            return;
        }
        if (req == REQ_VOICE) {
            if (result == RESULT_OK && data != null) {
                ArrayList<String> r = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                if (r != null && !r.isEmpty() && r.get(0) != null && !r.get(0).trim().isEmpty()) {
                    Store.add(this, "röst", "", r.get(0).trim(), System.currentTimeMillis(), null);
                }
            }
            return;
        }
        if (req == REQ_FILE) {
            if (fileCallback != null) fileCallback.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data));
            fileCallback = null;
            return;
        }
        super.onActivityResult(req, result, data);
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (web != null) web.saveState(out);
    }

    @Override
    protected void onPause() {
        super.onPause();
        CookieManager.getInstance().flush();
        if (dictation != null) dictation.stop(); // never listen in the background
        if (web != null) web.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.onResume();
        if (!transcribing) retryRecordings(false);
        collectInBackground();
        if (setupRunning && setupAway) {
            setupAway = false;
            ui.postDelayed(new Runnable() { @Override public void run() { setupNext(); } }, 700);
        } else {
            ui.postDelayed(new Runnable() { @Override public void run() { if (!isFinishing()) maybeAskSetup(); } }, 4000);
        }
    }

    @Override
    protected void onDestroy() {
        if (tts != null) tts.shutdown();
        if (dictation != null) dictation.stop();
        super.onDestroy();
    }

    void listen() {
        withPermission("android.permission.RECORD_AUDIO", new Runnable() {
            @Override public void run() {
                Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "sv-SE");
                i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Säg allt som behöver göras");
                i.putExtra("android.speech.extras.SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS", 4000L);
                i.putExtra("android.speech.extras.SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS", 4000L);
                try {
                    startActivityForResult(i, REQ_VOICE);
                } catch (Exception e) {
                    toast("Telefonen har ingen röstinmatning. Använd mikrofonen på tangentbordet.");
                }
            }
        });
    }

    void openClaude(String t) {
        final String pkg = "com.anthropic.claude";
        Intent s = new Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(pkg).putExtra(Intent.EXTRA_TEXT, t);
        try {
            if (s.resolveActivity(getPackageManager()) != null) { startActivity(s); return; }
            Intent l = getPackageManager().getLaunchIntentForPackage(pkg);
            if (l == null) { toast("Claude-appen finns inte på telefonen."); return; }
            ClipboardManager cb = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cb != null) cb.setPrimaryClip(ClipData.newPlainText("Hemmet", t));
            startActivity(l);
            toast("Frågan är kopierad. Klistra in den i Claude.");
        } catch (Exception e) {
            toast("Claude-appen gick inte att öppna.");
        }
    }

    void toast(final String msg) {
        ui.post(new Runnable() {
            @Override public void run() { Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show(); }
        });
    }

    /**
     * Exposed to the page as window.HemmetAndroid. WebView injects it into every frame, so every
     * call that reads personal data goes through a native dialog where the user picks what to send.
     */
    class Bridge {
        @JavascriptInterface
        public String version() {
            lastBridgeContact = System.currentTimeMillis();
            return "7";
        }

        @JavascriptInterface
        public String takePending() {
            lastBridgeContact = System.currentTimeMillis();
            try {
                JSONObject o = new JSONObject();
                synchronized (lock) {
                    o.put("items", Store.takeAll(MainActivity.this));
                    o.put("command", pendingCommand == null ? JSONObject.NULL : pendingCommand);
                    pendingCommand = null;
                }
                return o.toString();
            } catch (Exception e) {
                return "{\"items\":[]}";
            }
        }

        @JavascriptInterface
        public String status() {
            try {
                JSONObject o = new JSONObject();
                o.put("sms", hasPermission("android.permission.READ_SMS"));
                o.put("calendar", hasPermission("android.permission.READ_CALENDAR"));
                o.put("notifications", Build.VERSION.SDK_INT < 33 || hasPermission("android.permission.POST_NOTIFICATIONS"));
                o.put("reminders", Reminders.load(MainActivity.this));
                o.put("calls", hasPermission("android.permission.READ_CALL_LOG"));
                o.put("contacts", hasPermission("android.permission.READ_CONTACTS"));
                o.put("mic", hasPermission("android.permission.RECORD_AUDIO"));
                o.put("audio", hasPermission(Build.VERSION.SDK_INT >= 33 ? "android.permission.READ_MEDIA_AUDIO" : "android.permission.READ_EXTERNAL_STORAGE"));
                o.put("notifAccess", notifAccessEnabled());
                o.put("assistant", isAssistant());
                o.put("battery", batteryOk());
                o.put("location", Weather.hasLocationPermission(MainActivity.this));
                o.put("setupRunning", setupRunning);
                o.put("sources", Store.sources(MainActivity.this));
                o.put("apps", Store.apps(MainActivity.this));
                SharedPreferences p = Store.prefs(MainActivity.this);
                o.put("transcribeNow", p.getString("transcribeNow", ""));
                o.put("transcribeError", p.getString("transcribeError", ""));
                o.put("recQueue", new JSONArray(p.getString("recQueue", "[]")).length());
                o.put("recFailed", new JSONArray(p.getString("recFailed", "[]")));
                o.put("android", Build.VERSION.SDK_INT);
                return o.toString();
            } catch (Exception e) {
                return "{}";
            }
        }

        @JavascriptInterface
        public void listen() {
            ui.post(new Runnable() { @Override public void run() { MainActivity.this.listen(); } });
        }

        /** Listens until stopDictation(); the page polls dictation(). */
        @JavascriptInterface
        public void startDictation() {
            ui.post(new Runnable() {
                @Override public void run() {
                    withPermission("android.permission.RECORD_AUDIO", new Runnable() {
                        @Override public void run() {
                            if (dictation == null) dictation = new Dictation(MainActivity.this);
                            dictation.start();
                        }
                    });
                }
            });
        }

        @JavascriptInterface
        public void stopDictation() {
            ui.post(new Runnable() { @Override public void run() { if (dictation != null) dictation.stop(); } });
        }

        @JavascriptInterface
        public String dictation() {
            Dictation d = dictation;
            return d == null ? "{}" : d.take();
        }

        @JavascriptInterface
        public void requestAccess() {
            ui.post(new Runnable() { @Override public void run() { MainActivity.this.requestAccess(); } });
        }

        @JavascriptInterface
        public void openNotificationAccess() {
            ui.post(new Runnable() { @Override public void run() { MainActivity.this.openNotificationAccess(); } });
        }

        /** Goes through everything that is off, one step at a time. */
        @JavascriptInterface
        public void setupAll() {
            ui.post(new Runnable() { @Override public void run() { MainActivity.this.setupAll(); } });
        }

        @JavascriptInterface
        public void openBatterySettings() {
            ui.post(new Runnable() { @Override public void run() { MainActivity.this.openBatterySettings(); } });
        }

        /** Claude's connector page, with the login Hemmet already has. The person connects Outlook there. */
        @JavascriptInterface
        public void connectOutlook() {
            ui.post(new Runnable() { @Override public void run() {
                try { startActivityForResult(new Intent(MainActivity.this, ConnectActivity.class), REQ_CONNECT); } catch (Exception ignored) { }
            } });
        }

        /** Weather for "Fråga". Without a place, the phone's rough position (asks for it once). */
        @JavascriptInterface
        public String weather(String place) {
            if ((place == null || place.trim().isEmpty()) && !Weather.hasLocationPermission(MainActivity.this)) {
                ui.post(new Runnable() { @Override public void run() {
                    withPermission("android.permission.ACCESS_COARSE_LOCATION", new Runnable() { @Override public void run() { } });
                } });
            }
            return Weather.get(MainActivity.this, place);
        }

        /** Hands a question to the Claude app, which can search the web. */
        @JavascriptInterface
        public void openClaude(final String text) {
            ui.post(new Runnable() { @Override public void run() { MainActivity.this.openClaude(text == null ? "" : text); } });
        }

        @JavascriptInterface
        public void openAssistantSettings() {
            ui.post(new Runnable() { @Override public void run() { MainActivity.this.openAssistantSettings(); } });
        }

        @JavascriptInterface
        public void collectNow() {
            ui.post(new Runnable() { @Override public void run() { collectInBackground(); } });
        }

        @JavascriptInterface
        public void retryRecordings() {
            ui.post(new Runnable() { @Override public void run() { MainActivity.this.retryRecordings(true); } });
        }

        @JavascriptInterface
        public void dropRecordings() {
            Store.prefs(MainActivity.this).edit().putString("recFailed", "[]").remove("transcribeError").apply();
        }

        /** {"sms":true,"calls":true,"recordings":true,"apps":{"com.whatsapp":true}} */
        @JavascriptInterface
        public void setSources(String json) {
            Store.setSources(MainActivity.this, json);
        }

        @JavascriptInterface
        public void pickSms(final int days) {
            ui.post(new Runnable() { @Override public void run() { MainActivity.this.pickSms(Math.max(1, Math.min(60, days))); } });
        }

        @JavascriptInterface
        public void pickCalendar(final int days) {
            ui.post(new Runnable() { @Override public void run() { MainActivity.this.pickCalendar(Math.max(1, Math.min(90, days))); } });
        }

        @JavascriptInterface
        public void speak(final String text) {
            if (text == null) return;
            final String t = text.length() > 600 ? text.substring(0, 600) : text;
            ui.post(new Runnable() { @Override public void run() { MainActivity.this.speak(t); } });
        }

        /** json: {"daily":[{"h":8,"m":0}], "weekly":[{"wd":0,"h":18,"m":0,"title":"…","text":"…"}], "title":"…", "text":"…", "alarms":[{"at":ms,"title":"…","text":"…"}]} */
        @JavascriptInterface
        public void setReminders(final String json) {
            ui.post(new Runnable() {
                @Override public void run() {
                    Reminders.save(MainActivity.this, json);
                    Runnable apply = new Runnable() {
                        @Override public void run() { Reminders.scheduleAll(MainActivity.this); }
                    };
                    if (Build.VERSION.SDK_INT >= 33 && Reminders.hasAny(MainActivity.this)) {
                        withPermission("android.permission.POST_NOTIFICATIONS", apply);
                    } else {
                        apply.run();
                    }
                }
            });
        }
    }
}
