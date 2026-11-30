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
import android.provider.CalendarContract;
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
    static final int REQ_FILE = 11, REQ_PERM = 12;
    static final Pattern CODE_SMS = Pattern.compile(
        "(?is).*(kod|code|verifier|engångs|lösenord|password|bankid|otp).*\\b\\d{4,8}\\b.*");

    WebView web;
    ValueCallback<Uri[]> fileCallback;
    TextToSpeech tts;
    boolean ttsReady;
    final Handler ui = new Handler(Looper.getMainLooper());

    // Items waiting for the board to pick up (SMS, calendar events, shared text).
    final JSONArray pending = new JSONArray();
    String pendingCommand = null;
    long lastBridgeContact = 0;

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
                addPending("delat", subject == null ? "" : subject, text.toString(), System.currentTimeMillis());
                toast("Chefen har fått texten");
            }
            i.setAction(null);
        }
        String cmd = i.getStringExtra("cmd");
        if (cmd != null) {
            synchronized (pending) { pendingCommand = cmd; }
            i.removeExtra("cmd");
        }
    }

    void addPending(String source, String title, String text, long at) {
        try {
            JSONObject o = new JSONObject();
            o.put("source", source);
            o.put("title", title);
            o.put("text", text.length() > 6000 ? text.substring(0, 6000) : text);
            o.put("at", at);
            synchronized (pending) { pending.put(o); }
        } catch (Exception ignored) { }
        // If the board has not picked it up after a while, fall back to the clipboard.
        ui.postDelayed(new Runnable() {
            @Override public void run() { clipboardFallback(); }
        }, 9000);
    }

    void clipboardFallback() {
        StringBuilder sb = new StringBuilder();
        synchronized (pending) {
            if (pending.length() == 0) return;
            for (int k = 0; k < pending.length(); k++) {
                JSONObject o = pending.optJSONObject(k);
                if (o == null) continue;
                if (sb.length() > 0) sb.append("\n\n");
                String t = o.optString("title");
                if (t.length() > 0) sb.append(t).append("\n");
                sb.append(o.optString("text"));
            }
        }
        ClipboardManager cb = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cb != null) cb.setPrimaryClip(ClipData.newPlainText("Hemmet", sb.toString()));
        toast("Texten är kopierad. Klistra in den i Chefens inkorg.");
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
        if (code != REQ_PERM) return;
        Runnable r = afterPermission;
        afterPermission = null;
        boolean ok = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
        if (ok && r != null) {
            r.run();
        } else if (!ok) {
            String what = "android.permission.READ_SMS".equals(permissionAsked) ? "sms"
                : "android.permission.READ_CALENDAR".equals(permissionAsked) ? "kalendern" : "påminnelser";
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
        if (web != null) web.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.onResume();
    }

    @Override
    protected void onDestroy() {
        if (tts != null) tts.shutdown();
        super.onDestroy();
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
            return "1";
        }

        @JavascriptInterface
        public String takePending() {
            lastBridgeContact = System.currentTimeMillis();
            try {
                JSONObject o = new JSONObject();
                synchronized (pending) {
                    JSONArray items = new JSONArray();
                    for (int k = 0; k < pending.length(); k++) items.put(pending.get(k));
                    while (pending.length() > 0) pending.remove(0);
                    o.put("items", items);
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
                return o.toString();
            } catch (Exception e) {
                return "{}";
            }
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

        /** json: {"daily":[{"h":8,"m":0}], "title":"…", "text":"…", "alarms":[{"at":ms,"title":"…","text":"…"}]} */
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
