package se.hemmet.app;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

/**
 * What the side button opens when Hemmet is the phone's digital assistant. Starts listening at once
 * (nothing has to load), keeps listening until the person is done, and then lets them choose who gets
 * the words: Chefen, ChatGPT or Gemini. Nothing is sent anywhere before one of those is tapped.
 */
public class AssistActivity extends Activity {
    static final String CHATGPT = "com.openai.chatgpt";
    static final String GEMINI = "com.google.android.apps.bard";
    static final String GOOGLE = "com.google.android.googlequicksearchbox";
    static final int REQ_MIC = 21;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Dictation dictation;
    private String said = "", partial = "";
    /** Set when opened from the after-call notification: "samtalet med Mamma (4 min, slut kl 14:06)". */
    private String about;
    private boolean paused, leaving, asked;
    private TextView status, words;
    private ScrollView scroll;
    private Button pause;
    private int fg, muted, surface, soft, accent, accentInk;

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            take();
            show();
            ui.postDelayed(this, 200);
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        // May open over the lock screen: it shows nothing but what is being said right now.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
            | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (saved != null) said = saved.getString("said", "");
        about = getIntent().getStringExtra("about");
        dictation = new Dictation(this);
        build();
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        String a = i.getStringExtra("about");
        if (a != null) about = a;
        if (!leaving) { paused = false; listen(); }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!paused && !leaving) listen();
        ui.removeCallbacks(poll);
        ui.post(poll);
    }

    @Override
    protected void onPause() {
        super.onPause();
        dictation.stop(); // never listen in the background
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (leaving || isChangingConfigurations()) return;
        // Left without choosing (screen off, home button): never throw away what was said.
        take();
        keep();
        leaving = true;
        finish();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("said", said);
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        dictation.cancel();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() { closeAndKeep(); }

    // ---------- listening ----------

    private void listen() {
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission("android.permission.RECORD_AUDIO") != PackageManager.PERMISSION_GRANTED) {
            if (!asked) {
                asked = true;
                requestPermissions(new String[]{"android.permission.RECORD_AUDIO"}, REQ_MIC);
            }
            return;
        }
        status.setText(listening());
        pause.setText("Pausa");
        dictation.start();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (code != REQ_MIC) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) listen();
        else { paused = true; status.setText("Hemmet får inte använda mikrofonen."); }
    }

    private void take() {
        try {
            JSONObject o = new JSONObject(dictation.take());
            add(o.optString("text", ""));
            partial = o.optString("partial", "");
            String error = o.optString("error", "");
            if (!error.isEmpty() && !paused) { paused = true; status.setText(error); pause.setText("Försök igen"); }
        } catch (Exception ignored) { }
    }

    private void add(String t) {
        t = t == null ? "" : t.trim();
        if (t.isEmpty()) return;
        t = t.substring(0, 1).toUpperCase() + t.substring(1);
        said = said.isEmpty() ? t : said + (said.matches("(?s).*[.!?:,]$") ? " " : ". ") + t;
    }

    private void show() {
        String all = partial.isEmpty() ? said : said.isEmpty() ? partial : said + " " + partial;
        if (all.isEmpty()) {
            words.setText(about != null ? "Säg vad ni kom överens om och vad som behöver göras." : "Fråga något, eller säg vad som ska göras.");
            words.setTextColor(muted);
        } else if (!all.contentEquals(words.getText())) {
            words.setText(all);
            words.setTextColor(fg);
            scroll.post(new Runnable() { @Override public void run() { scroll.fullScroll(View.FOCUS_DOWN); } });
        }
    }

    /** Stops the microphone, waits for the last words, then goes on. */
    private void afterLastWords(final Runnable then) {
        if (leaving) return;
        leaving = true;
        status.setText("Ett ögonblick …");
        dictation.stop();
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                String last = partial;
                take();
                String rest = partial.isEmpty() ? "" : partial;
                if (!rest.isEmpty() && rest.equals(last)) add(rest); // the recognizer never finished this bit
                partial = "";
                dictation.cancel();
                then.run();
            }
        }, partial.isEmpty() ? 250 : 1100);
    }

    // ---------- where it goes ----------

    /** Keeps the words on the phone. The board shows them, unsent, next time it opens. */
    private boolean keep() {
        if (!partial.isEmpty()) { add(partial); partial = ""; }
        if (said.trim().isEmpty()) return false;
        save(said.trim());
        said = "";
        Toast.makeText(this, "Sparat. Det ligger kvar i Hemmet.", Toast.LENGTH_SHORT).show();
        return true;
    }

    /** A question: Hemmet answers it (and reads the answer aloud). Nothing is saved as a task. */
    private void toAsk() {
        afterLastWords(new Runnable() {
            @Override public void run() {
                String t = said.trim();
                if (t.isEmpty()) { leaving = false; paused = false; listen(); return; }
                Store.add(AssistActivity.this, "fråga", "", t, System.currentTimeMillis(), null);
                said = "";
                go(new Intent(AssistActivity.this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            }
        });
    }

    private void toChefen() {
        afterLastWords(new Runnable() {
            @Override public void run() {
                boolean any = !said.trim().isEmpty();
                if (any) save(said.trim());
                Intent i = new Intent(AssistActivity.this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                if (any) i.putExtra("cmd", about != null ? "inkorg" : "chefen");
                go(i);
            }
        });
    }

    private void toApp(final String pkg, final String label) {
        afterLastWords(new Runnable() {
            @Override public void run() {
                PackageManager pm = getPackageManager();
                String t = said.trim();
                Intent i = null;
                if (!t.isEmpty()) {
                    Intent s = new Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(pkg).putExtra(Intent.EXTRA_TEXT, t);
                    if (s.resolveActivity(pm) != null) i = s;
                    else copy(t, label);
                } else {
                    Intent a = new Intent(Intent.ACTION_ASSIST).setPackage(pkg).addCategory(Intent.CATEGORY_DEFAULT);
                    if (a.resolveActivity(pm) != null) i = a;
                }
                if (i != null && go(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) return;
                Intent l = pm.getLaunchIntentForPackage(pkg);
                if (l == null && GEMINI.equals(pkg)) l = new Intent(Intent.ACTION_VOICE_COMMAND).setPackage(GOOGLE);
                if (l != null && i != null && !t.isEmpty()) copy(t, label);
                if (l == null || !go(l.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) {
                    Toast.makeText(AssistActivity.this, label + " gick inte att öppna.", Toast.LENGTH_LONG).show();
                    leaving = false;
                    paused = true;
                }
            }
        });
    }

    private String listening() {
        return about != null ? "Efter " + about : "Hemmet lyssnar";
    }

    /** A note after a call goes to the inbox (Chefen suggests, you choose); anything else is ordinary speech. */
    private void save(String t) {
        if (about != null) {
            String a = about.substring(0, 1).toUpperCase() + about.substring(1);
            Store.add(this, "samtal", "Anteckning efter " + about, a + ". Det här sa jag efteråt: " + t, System.currentTimeMillis(), null);
        } else {
            Store.add(this, "röst", "", t, System.currentTimeMillis(), null);
        }
    }

    private void copy(String t, String label) {
        ClipboardManager cb = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cb != null) cb.setPrimaryClip(ClipData.newPlainText("Hemmet", t));
        Toast.makeText(this, "Texten är kopierad. Klistra in den i " + label + ".", Toast.LENGTH_LONG).show();
    }

    private boolean go(Intent i) {
        try {
            KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
            if (Build.VERSION.SDK_INT >= 26 && km != null && km.isKeyguardLocked()) {
                try { // asks for the fingerprint or the code; the app waits behind it
                    KeyguardManager.class.getMethod("requestDismissKeyguard", Activity.class,
                        Class.forName("android.app.KeyguardManager$KeyguardDismissCallback")).invoke(km, this, null);
                } catch (Exception ignored) { }
            }
            startActivity(i);
            leaving = true;
            finish();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void closeAndKeep() {
        afterLastWords(new Runnable() { @Override public void run() { keep(); finish(); } });
    }

    private void discard() {
        leaving = true;
        said = "";
        partial = "";
        dictation.cancel();
        finish();
    }

    private void togglePause() {
        paused = !paused;
        if (paused) { dictation.stop(); status.setText("Pausad"); pause.setText("Fortsätt"); }
        else listen();
    }

    // ---------- the panel ----------

    private int dp(float v) { return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics())); }

    private GradientDrawable round(int color, float r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(r));
        return g;
    }

    private Button button(String label, int bg, int ink, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(ink);
        b.setBackground(round(bg, 16));
        b.setStateListAnimator(null);
        b.setMinHeight(dp(52));
        b.setPadding(dp(10), dp(6), dp(10), dp(6));
        b.setOnClickListener(l);
        return b;
    }

    private LinearLayout row(View... views) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        for (int k = 0; k < views.length; k++) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            if (k > 0) p.leftMargin = dp(8);
            r.addView(views[k], p);
        }
        return r;
    }

    private boolean has(String pkg) {
        try { getPackageManager().getPackageInfo(pkg, 0); return true; } catch (Exception e) { return false; }
    }

    private void build() {
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        fg = Color.parseColor(night ? "#e7eeea" : "#1d2a26");
        muted = Color.parseColor(night ? "#9aaba4" : "#5d6e68");
        surface = Color.parseColor(night ? "#1b2420" : "#ffffff");
        soft = Color.parseColor(night ? "#2b3833" : "#e3e9e6");
        accent = Color.parseColor(night ? "#f5c431" : "#f2b705");
        accentInk = Color.parseColor("#3a2c00");

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0x99000000);
        root.setFitsSystemWindows(true);
        root.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { closeAndKeep(); } });

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(round(surface, 26));
        panel.setPadding(dp(18), dp(18), dp(18), dp(18));
        panel.setClickable(true);

        status = new TextView(this);
        status.setText(listening());
        status.setTextColor(fg);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        status.setTypeface(Typeface.DEFAULT_BOLD);
        panel.addView(status);

        scroll = new ScrollView(this);
        words = new TextView(this);
        words.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        words.setLineSpacing(0, 1.2f);
        words.setPadding(0, dp(8), 0, dp(8));
        scroll.addView(words);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(150));
        sp.topMargin = dp(4);
        sp.bottomMargin = dp(10);
        panel.addView(scroll, sp);

        // Two choices: a question gets an answer, anything else is kept as something to do.
        Button save = button(about != null ? "Spara anteckningen" : "Spara som att göra", accent, accentInk, new View.OnClickListener() {
            @Override public void onClick(View v) { toChefen(); }
        });
        if (about != null) {
            panel.addView(save, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } else {
            Button ask = button("Fråga", accent, accentInk, new View.OnClickListener() {
                @Override public void onClick(View v) { toAsk(); }
            });
            panel.addView(row(ask, save), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        Button gpt = has(CHATGPT) ? button("ChatGPT", soft, fg, new View.OnClickListener() {
            @Override public void onClick(View v) { toApp(CHATGPT, "ChatGPT"); }
        }) : null;
        Button gem = has(GEMINI) || has(GOOGLE) ? button("Gemini", soft, fg, new View.OnClickListener() {
            @Override public void onClick(View v) { toApp(GEMINI, "Gemini"); }
        }) : null;
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rp.topMargin = dp(8);
        if (gpt != null && gem != null) panel.addView(row(gpt, gem), rp);
        else if (gpt != null || gem != null) panel.addView(gpt != null ? gpt : gem, rp);

        pause = button("Pausa", Color.TRANSPARENT, fg, new View.OnClickListener() {
            @Override public void onClick(View v) { togglePause(); }
        });
        Button drop = button("Släng", Color.TRANSPARENT, muted, new View.OnClickListener() {
            @Override public void onClick(View v) { discard(); }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(4);
        panel.addView(row(pause, drop), lp);

        int w = Math.min(getResources().getDisplayMetrics().widthPixels - dp(20), dp(520));
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        fp.bottomMargin = dp(10);
        root.addView(panel, fp);
        setContentView(root);
        show();
    }
}
