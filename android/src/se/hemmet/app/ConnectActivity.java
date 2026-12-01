package se.hemmet.app;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Message;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * Connecting Outlook, inside Hemmet. Opens Claude's own connector page with the login Hemmet already
 * has, so it always lands on the right Claude account, and lets Microsoft's sign-in run here too.
 * The person signs in themselves; Hemmet sees no password and gets no bridge into these pages.
 */
public class ConnectActivity extends Activity {
    static final String URL = "https://claude.ai/customize/connectors";
    static final String[] HOSTS = {
        "claude.ai", "claude.com", "anthropic.com", "claudeusercontent.com", "cloudflare.com",
        "microsoftonline.com", "microsoftonline-p.com", "microsoft.com", "live.com", "msauth.net",
        "msftauth.net", "office.com", "outlook.com", "windows.net"
    };

    private FrameLayout stack;
    private boolean desktop;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int bg = Color.parseColor(night ? "#121816" : "#eef2f0"), fg = Color.parseColor(night ? "#e7eeea" : "#1d2a26");
        getWindow().setStatusBarColor(bg);
        if (!night) getWindow().getDecorView().setSystemUiVisibility(0x00002000); // dark icons on a light bar

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bg);
        root.setFitsSystemWindows(true);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(16), dp(10), dp(10), dp(10));
        TextView t = new TextView(this);
        t.setText("Tryck Microsoft 365 → Connect → Personal account och logga in. Tryck sedan Klar.");
        t.setTextColor(fg);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        top.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        top.addView(button("Klar", fg, new View.OnClickListener() {
            @Override public void onClick(View v) { setResult(RESULT_OK); finish(); }
        }));
        root.addView(top);

        stack = new FrameLayout(this);
        root.addView(stack, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout foot = new LinearLayout(this);
        foot.setGravity(Gravity.CENTER);
        foot.addView(button("Börja om", fg, new View.OnClickListener() {
            @Override public void onClick(View v) { restart(); }
        }));
        foot.addView(button("Byt till datorvy", fg, new View.OnClickListener() {
            @Override public void onClick(View v) {
                desktop = !desktop;
                ((Button) v).setText(desktop ? "Byt till mobilvy" : "Byt till datorvy");
                restart();
            }
        }));
        root.addView(foot);
        setContentView(root);
        restart();
    }

    private void restart() {
        while (stack.getChildCount() > 0) drop();
        WebView w = make();
        stack.addView(w);
        w.loadUrl(URL);
    }

    private WebView top() {
        return stack.getChildCount() == 0 ? null : (WebView) stack.getChildAt(stack.getChildCount() - 1);
    }

    private void drop() {
        WebView w = top();
        if (w == null) return;
        stack.removeView(w);
        w.destroy();
    }

    private WebView make() {
        final WebView w = new WebView(this);
        w.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setSupportMultipleWindows(true); // Claude opens the sign-in in a window of its own
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        if (desktop) {
            String ua = s.getUserAgentString();
            int k = ua.indexOf("Chrome/");
            String v = k < 0 ? "Chrome/140.0.0.0" : ua.substring(k).split(" ")[0];
            s.setUserAgentString("Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) " + v + " Safari/537.36");
        }
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(w, true);
        w.setWebViewClient(new WebViewClient() {
            // API 24+ overload; the build SDK (23) does not declare it, so no @Override.
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                return req.isForMainFrame() && leave(req.getUrl());
            }

            @Override
            @SuppressWarnings("deprecation")
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return leave(Uri.parse(url));
            }
        });
        w.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onCreateWindow(WebView view, boolean dialog, boolean gesture, Message result) {
                WebView child = make();
                stack.addView(child);
                ((WebView.WebViewTransport) result.obj).setWebView(child);
                result.sendToTarget();
                return true;
            }

            @Override
            public void onCloseWindow(final WebView view) {
                stack.post(new Runnable() { @Override public void run() { if (stack.getChildCount() > 1 && view == top()) drop(); } });
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) { request.deny(); }
        });
        return w;
    }

    /** Only Claude's and Microsoft's own pages open here; anything else goes to the browser. */
    private boolean leave(Uri u) {
        if (u == null) return true;
        if ("about".equals(u.getScheme())) return false;
        String h = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
        if ("https".equals(u.getScheme())) for (String a : HOSTS) if (h.equals(a) || h.endsWith("." + a)) return false;
        try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
        return true;
    }

    @Override
    public void onBackPressed() {
        WebView w = top();
        if (w != null && w.canGoBack()) w.goBack();
        else if (stack.getChildCount() > 1) drop();
        else { setResult(RESULT_OK); finish(); }
    }

    @Override
    protected void onPause() {
        super.onPause();
        CookieManager.getInstance().flush();
    }

    @Override
    protected void onDestroy() {
        while (stack != null && stack.getChildCount() > 0) drop();
        super.onDestroy();
    }

    private int dp(float v) { return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics())); }

    private Button button(String label, int ink, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(ink);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setOnClickListener(l);
        return b;
    }
}
