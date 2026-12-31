package app.demusic;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.List;

public class MainActivity extends Activity {
    static final String VERSION = "2.9.7";
    static final int COLOR_DANGER = 0xFFE5484D;
    static final int COLOR_OK = 0xFF34C759;
    static final int COLOR_WARN = 0xFFF5A524;
    private static final String DETUBE_PKG = "app.tubebox";
    public static final String MUSIC_HOME = "https://music.youtube.com/";

    // Streams the page is playing (captured by dm_inject.js) — used as a download fallback.
    static volatile String dmStreamAId;
    static volatile String dmStreamAUrl;
    static volatile String dmStreamVId;
    static volatile String dmStreamVUrl;

    private static volatile MainActivity instance;

    private float downRawX;
    private float downRawY;
    private long downT;
    private boolean dragging;
    LiquidGlassFab fab;
    private WebChromeClient.CustomViewCallback fullCallback;
    private View fullView;
    private View placeholder;
    FrameLayout root;
    WebView web;
    DmWindow win;
    final PathInterpolator ease = new PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f);
    boolean isDark = true;
    boolean vpnRouted = false;
    private boolean vpnWarnedThisSession = false;
    private boolean engineRoutedOnce = false;
    private int statusColor = COLOR_WARN;
    private int failAttempts = 0;
    private long lastLoaded = 0;
    private String injectJs = "";
    private String extraJs = "";

    // ------------------------------------------------------------------ helpers

    static MainActivity get() {
        return instance;
    }

    int dp(int i) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, i, getResources().getDisplayMetrics());
    }

    PathInterpolator getEase() {
        return ease;
    }

    static float clamp(float v, float lo, float hi) {
        if (hi < lo) hi = lo;
        return Math.max(lo, Math.min(v, hi));
    }

    private static String asset(Context ctx, String name) {
        try {
            InputStream in = ctx.getAssets().open(name);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) >= 0) bos.write(buf, 0, n);
            in.close();
            return bos.toString("UTF-8");
        } catch (Throwable t) {
            DlHelper.noteError(t);
            return "";
        }
    }

    public static String dmStreamFor(String videoId) {
        if (videoId == null) return null;
        if (videoId.equals(dmStreamAId) && dmStreamAUrl != null) return dmStreamAUrl;
        if (videoId.equals(dmStreamVId) && dmStreamVUrl != null) return dmStreamVUrl;
        return null;
    }

    static void publishEngineTest(final String label) {
        MainActivity a = instance;
        if (a == null || label == null || label.isEmpty()) return;
        a.runOnUiThread(() -> {
            a.statusColor = COLOR_WARN;
            a.updateFabDot();
        });
    }

    public static void runJs(final String js) {
        MainActivity a = instance;
        if (a == null || a.web == null) return;
        a.runOnUiThread(() -> {
            WebView w = a.web;
            if (w != null) {
                try {
                    w.evaluateJavascript(js, null);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    /** Runs JS and returns its JSON-encoded result ("null" on failure). */
    void runJsResult(final String js, final ValueCallback<String> cb) {
        final WebView w = web;
        if (w == null) {
            cb.onReceiveValue("null");
            return;
        }
        runOnUiThread(() -> {
            try {
                w.evaluateJavascript(js, cb);
            } catch (Throwable t) {
                cb.onReceiveValue("null");
            }
        });
    }

    private void toast(String s) {
        try {
            Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        DlHelper.installCrashLog(this);
        instance = this;
        isDark = (getResources().getConfiguration().uiMode & 48) == 32;
        try {
            getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        } catch (Throwable ignored) {
        }
        injectJs = asset(this, "dm_inject.js");
        extraJs = asset(this, "dm_extra.js");
        FrameLayout fl = new FrameLayout(this);
        root = fl;
        setContentView(fl);
        buildPlaceholder();
        setupInsets();
        buildWeb();
        buildFab();
        win = new DmWindow(this);
        startEngine(true);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            try {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
            } catch (Throwable ignored) {
            }
        }
        dmReqStorage();
        if (!getSharedPreferences("dm", 0).getBoolean("hint_shown", false)) {
            getSharedPreferences("dm", 0).edit().putBoolean("hint_shown", true).apply();
            Toast.makeText(this, "Кнопка — меню. Удерживайте — скачать песню. Свайп сверху — обновить.", Toast.LENGTH_SHORT).show();
        }
        applyImmersive();
        root.post(this::applyImmersive);
        // The home page loads once, when the connection is ready (no intermediate page first);
        // if the engine is not ready in 8 seconds, load anyway.
        root.postDelayed(() -> {
            WebView w = web;
            if (w != null && (w.getUrl() == null || w.getUrl().startsWith("file:"))) loadHome();
        }, 8000L);
        DmApp.set(this);
        YtEngine.initAsync(this);
    }

    // ------------------------------------------------------------------ start-up placeholder and window insets

    /** Logo on black while the home page is being prepared; fades out as soon as the page starts drawing. */
    private void buildPlaceholder() {
        // the page theme of the last session decides the WebView colour until the page paints
        try {
            isDark = getSharedPreferences("dm", 0).getBoolean("page_dark", isDark);
        } catch (Throwable ignored) {
        }
        WebView w0 = web;
        if (w0 != null) w0.setBackgroundColor(isDark ? 0xFF111111 : 0xFFFFFFFF);
        try {
            FrameLayout ph = new FrameLayout(this);
            ph.setBackgroundColor(0xFF000000);
            ImageView logo = new ImageView(this);
            logo.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            try (InputStream in = getAssets().open("logo_dark.jpg")) {
                Bitmap b = BitmapFactory.decodeStream(in);
                if (b != null) logo.setImageBitmap(b);
            } catch (Throwable ignored) {
            }
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(150), dp(150), Gravity.CENTER);
            ph.addView(logo, lp);
            TextView hint = new TextView(this);
            hint.setText("Подключаемся…");
            hint.setTextColor(0xFF9B9B9B);
            hint.setTextSize(14f);
            FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL);
            hl.topMargin = dp(300);
            ph.addView(hint, hl);
            root.addView(ph, new FrameLayout.LayoutParams(-1, -1));
            placeholder = ph;
        } catch (Throwable th) {
            DlHelper.noteError(th);
        }
    }

    private void hidePlaceholder() {
        final View ph = placeholder;
        if (ph == null || ph.getVisibility() != View.VISIBLE) return;
        placeholder = null;
        runOnUiThread(() -> {
            try {
                ph.animate().alpha(0f).setDuration(160L).withEndAction(() -> ph.setVisibility(View.GONE)).start();
            } catch (Throwable ignored) {
                ph.setVisibility(View.GONE);
            }
        });
    }

    /**
     * Edge-to-edge: the window itself pads for the status bar (when it is shown) and for the keyboard,
     * so no system bar leaves a black strip; the page draws under everything else.
     */
    private void setupInsets() {
        if (Build.VERSION.SDK_INT < 30) return;
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            try {
                int top = 0;
                if (!immersiveWanted(this)) {
                    top = insets.getInsets(android.view.WindowInsets.Type.statusBars() | android.view.WindowInsets.Type.displayCutout()).top;
                }
                int nav = insets.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom;
                int bottom = insets.getInsets(android.view.WindowInsets.Type.ime()).bottom;
                // gesture navigation: the bar is a thin transparent strip, the page shows through it;
                // a three-button bar is high — keep the page above it
                if (bottom == 0 && nav > dp(40)) bottom = nav;
                if (v.getPaddingTop() != top || v.getPaddingBottom() != bottom) v.setPadding(0, top, 0, bottom);
            } catch (Throwable th) {
                DlHelper.noteError(th);
            }
            return android.view.WindowInsets.CONSUMED;
        });
    }

    // ------------------------------------------------------------------ status bar

    static boolean immersiveWanted(Context ctx) {
        try {
            return ctx.getSharedPreferences("dm", 0).getBoolean("immersive", true);
        } catch (Throwable t) {
            return true;
        }
    }

    void toggleImmersive() {
        boolean now = !immersiveWanted(this);
        getSharedPreferences("dm", 0).edit().putBoolean("immersive", now).apply();
        applyImmersive();
        toast(now ? "Строка состояния скрыта" : "Строка состояния показана");
    }

    /**
     * Full-screen mode: the app draws edge to edge (no black strips from the system bars), the
     * navigation bar is always hidden; the status bar follows the user's choice (menu «Строка состояния»).
     */
    void applyImmersive() {
        boolean hideStatus = immersiveWanted(this);
        try {
            getWindow().setStatusBarColor(0);
            getWindow().setNavigationBarColor(0);
        } catch (Throwable ignored) {
        }
        // draw into the camera cut-out area as well (otherwise a black strip stays above the page)
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                getWindow().setAttributes(lp);
            } catch (Throwable th) {
                DlHelper.noteError(th);
            }
        }
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                getWindow().setDecorFitsSystemWindows(false);
                android.view.WindowInsetsController c = getWindow().getInsetsController();
                if (c != null) {
                    c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                    if (hideStatus) {
                        c.hide(android.view.WindowInsets.Type.statusBars());
                    } else {
                        c.show(android.view.WindowInsets.Type.systemBars());
                    }
                }
            } catch (Throwable th) {
                DlHelper.noteError(th);
            }
        } else if (Build.VERSION.SDK_INT >= 16) {
            try {
                android.view.View d = getWindow().getDecorView();
                int base = android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE | android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
                d.setSystemUiVisibility(hideStatus ? base | android.view.View.SYSTEM_UI_FLAG_FULLSCREEN | android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY : base);
            } catch (Throwable th) {
                DlHelper.noteError(th);
            }
        }
    }

    /** Keeps the full-screen flags when the system brings bars back (dialogs, returning to the app). */
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applyImmersive();
    }

    private void dmReqStorage() {
        if (Build.VERSION.SDK_INT >= 30 || checkSelfPermission("android.permission.WRITE_EXTERNAL_STORAGE") == PackageManager.PERMISSION_GRANTED) {
            return;
        }
        try {
            requestPermissions(new String[]{"android.permission.WRITE_EXTERNAL_STORAGE"}, 2);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onBackPressed() {
        if (UpdateWindow.isShown()) {
            UpdateWindow.dismiss();
            return;
        }
        if (fullView != null) {
            exitFullscreen();
            return;
        }
        if (win != null && win.isOpen()) {
            win.close();
            return;
        }
        WebView w = web;
        if (w == null || !w.canGoBack()) {
            super.onBackPressed();
        } else {
            w.goBack();
        }
    }

    private void exitFullscreen() {
        WebChromeClient.CustomViewCallback cb = fullCallback;
        if (cb != null) {
            cb.onCustomViewHidden();
            fullCallback = null;
        }
        try {
            root.removeView(fullView);
        } catch (Throwable ignored) {
        }
        fullView = null;
        if (fab != null) fab.setVisibility(View.VISIBLE);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override
    protected void onResume() {
        super.onResume();
        root.post(this::applyImmersive);
        Bypass.onAppResumed(this);
        AppUpdate.scheduleStartupCheck(this);
        applyVpnRoute(VpnUtil.isVpnActive(this), false);
    }

    @Override
    protected void onPause() {
        try {
            if (CookieManager.getInstance().hasCookies()) CookieManager.getInstance().flush();
        } catch (Throwable ignored) {
        }
        Bypass.onAppPaused(this);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (instance == this) instance = null;
        WebView w = web;
        if (w != null) {
            try {
                ((ViewGroup) w.getParent()).removeView(w);
            } catch (Throwable ignored) {
            }
            w.destroy();
            web = null;
        }
        Bypass.onAppDestroyed(this);
        UpdateWindow.dismiss();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ WebView

    private void buildWeb() {
        WebView w = new BgWebView(this);
        web = w;
        w.setBackgroundColor(isDark ? 0xFF111111 : 0xFFFFFFFF);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportZoom(false);
        s.setGeolocationEnabled(false);
        s.setUserAgentString(s.getUserAgentString().replace("; wv", ""));
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(w, true);
        w.setWebChromeClient(new DmChrome());
        w.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri url = req.getUrl();
                String scheme = url.getScheme() == null ? "" : url.getScheme();
                if (scheme.equals("http") || scheme.equals("https")) return false;
                if (scheme.equals("intent") || scheme.startsWith("vnd.youtube") || scheme.startsWith("youtube")) return true;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, url));
                } catch (Exception ignored) {
                }
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                hidePlaceholder();
                failAttempts = 0;
                WebReload.onLoaded();
                if (injectJs.isEmpty()) return;
                view.evaluateJavascript(injectJs, null);
                if (!extraJs.isEmpty()) view.evaluateJavascript(extraJs, null);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError err) {
                super.onReceivedError(view, req, err);
                if (req.isForMainFrame()) onMainFrameError();
            }
        });
        w.addJavascriptInterface(new Bridge(), "DmNative");
        w.addJavascriptInterface(new DmExtra(this), "DmExtra");
        root.addView(w, new FrameLayout.LayoutParams(-1, -1));
    }

    /**
     * WebView that keeps thinking it is on screen: Android WebView otherwise pauses a <b>video</b>
     * element when the app goes to the background (audio-only songs keep playing, songs with a
     * clip stop) — this is the usual fix for background playback in WebView players.
     */
    static final class BgWebView extends WebView {
        BgWebView(Context ctx) {
            super(ctx);
        }

        @Override
        protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(View.VISIBLE);
        }
    }

    private final class DmChrome extends WebChromeClient {
        @Override
        public void onProgressChanged(WebView view, int progress) {
            if (progress >= 5) hidePlaceholder();
        }

        @Override
        public void onShowCustomView(View view, CustomViewCallback callback) {
            if (fullView == null) {
                fullView = view;
                fullCallback = callback;
                view.setBackgroundColor(0xFF000000);
                root.addView(view, new FrameLayout.LayoutParams(-1, -1));
                if (fab != null) fab.setVisibility(View.GONE);
                win.close();
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                return;
            }
            callback.onCustomViewHidden();
        }

        @Override
        public void onHideCustomView() {
            if (fullView == null) return;
            exitFullscreen();
        }
    }

    /** JavascriptInterface exposed to the page as window.DmNative. */
    private final class Bridge {
        @JavascriptInterface
        public void artData(String payload) {
            // "<key>\n<base64 jpeg>" — the page rendered the cover itself (no network on our side).
            try {
                int nl = payload.indexOf('\n');
                if (nl <= 0) return;
                String key = payload.substring(0, nl);
                byte[] bytes = Base64.decode(payload.substring(nl + 1), 0);
                Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                if (bmp != null) PlaybackService.onArtReady(key, bmp);
            } catch (Throwable th) {
                DlHelper.noteError(th);
            }
        }

        @JavascriptInterface
        public void stream(String payload) {
            try {
                String[] p = payload.split("\\|", 3);
                if (p.length < 3) return;
                if (p[0].equals("a")) {
                    dmStreamAId = p[1];
                    dmStreamAUrl = p[2];
                } else {
                    dmStreamVId = p[1];
                    dmStreamVUrl = p[2];
                }
            } catch (Throwable ignored) {
            }
        }

        @JavascriptInterface
        public void haptic(int level) {
            try {
                Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
                if (v != null) {
                    if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(15L, -1));
                    else v.vibrate(15L);
                }
            } catch (Throwable ignored) {
            }
        }

        @JavascriptInterface
        public void resolveResult(String reqId, String json) {
            pageResolveResult(reqId, json);
        }

        @JavascriptInterface
        public void dlStart(int jobId, long len) {
            DownloadService.pageStart(jobId, len);
        }

        @JavascriptInterface
        public void dlChunk(int jobId, int idx, String b64) {
            try {
                DownloadService.pageChunk(jobId, idx, Base64.decode(b64, 0));
            } catch (Throwable th) {
                DlHelper.noteError(th);
                DownloadService.pageDone(jobId, false, "данные из страницы не читаются");
            }
        }

        @JavascriptInterface
        public void dlDone(int jobId, boolean ok, String err) {
            DownloadService.pageDone(jobId, ok, err);
        }

        @JavascriptInterface
        public void mediaState(String json) {
            try {
                JSONObject o = new JSONObject(json);
                boolean has = o.optBoolean("has", false);
                boolean playing = o.optBoolean("playing", false);
                boolean flow = o.optBoolean("flow", playing);
                int err = o.optInt("err", 0);
                String title = o.optString("title", "");
                String artist = o.optString("artist", "");
                String vid = o.optString("vid", "");
                long dur = o.optLong("dur", 0L);
                long pos = o.optLong("pos", 0L);
                double spd = o.optDouble("spd", 1.0d);
                if (o.has("dark") && !o.isNull("dark")) {
                    final boolean dark = o.optBoolean("dark", isDark);
                    applyPageTheme(dark);
                }
                PlaybackService.setCurVid(MainActivity.this, vid);
                if (o.has("liked") && !o.isNull("liked")) PlaybackService.setLiked(o.optBoolean("liked"));
                if (!has) {
                    PlaybackService.onNoTrack(MainActivity.this);
                    return;
                }
                PlaybackService.setActiveWebView(web);
                PlaybackService.ensureStarted(MainActivity.this);
                String art = o.optString("art", "");
                if (art.isEmpty() && !vid.isEmpty()) art = "https://i.ytimg.com/vi/" + vid + "/hqdefault.jpg";
                PlaybackService.updateMeta(title, artist, art, vid, dur, pos, playing, flow, err, (float) spd);
            } catch (Exception e) {
                DlHelper.noteError(e);
            }
        }
    }

    // ------------------------------------------------------------------ page-side download support

    private static final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.CountDownLatch> RESOLVE_LATCHES = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ConcurrentHashMap<String, String> RESOLVE_RESULTS = new java.util.concurrent.ConcurrentHashMap<>();

    /** Streams of {@code videoId} as the page knows them (player response + captured URLs); null if the page has nothing. */
    static org.json.JSONObject pageStreamsInfo(String videoId, long timeoutMs) {
        MainActivity a = instance;
        if (a == null || a.web == null || videoId == null) return null;
        final String[] out = {null};
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        String js = "(window.__dmStreamsInfo ? __dmStreamsInfo(" + org.json.JSONObject.quote(videoId) + ") : null)";
        a.runJsResult(js, (ValueCallback<String>) value -> {
            out[0] = value;
            latch.countDown();
        });
        try {
            if (!latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)) return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
        return jsonObjectFromString(out[0]);
    }

    /** Asks YouTube from inside the page (the site's client, the user's cookies); null on failure. */
    static org.json.JSONObject pageResolve(String videoId, long timeoutMs) {
        MainActivity a = instance;
        if (a == null || a.web == null || videoId == null) return null;
        String reqId = String.valueOf(System.nanoTime());
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        RESOLVE_LATCHES.put(reqId, latch);
        try {
            String js = "(window.__dmResolve ? __dmResolve(" + org.json.JSONObject.quote(reqId) + "," + org.json.JSONObject.quote(videoId)
                    + ") : (window.DmNative && DmNative.resolveResult(" + org.json.JSONObject.quote(reqId) + ",'')))";
            a.runJs(js);
            try {
                if (!latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)) return null;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
            return jsonObjectFromString(RESOLVE_RESULTS.get(reqId));
        } finally {
            RESOLVE_LATCHES.remove(reqId);
            RESOLVE_RESULTS.remove(reqId);
        }
    }

    private static void pageResolveResult(String reqId, String json) {
        if (reqId == null) return;
        RESOLVE_RESULTS.put(reqId, json);
        java.util.concurrent.CountDownLatch l = RESOLVE_LATCHES.get(reqId);
        if (l != null) l.countDown();
    }

    /** evaluateJavascript returns a JSON literal; a JS string comes back quoted and escaped. */
    static org.json.JSONObject jsonObjectFromString(String value) {
        if (value == null || value.isEmpty() || "null".equals(value)) return null;
        try {
            Object v = new org.json.JSONTokener(value).nextValue();
            String text = v instanceof String ? (String) v : String.valueOf(v);
            if (text.isEmpty()) return null;
            return new org.json.JSONObject(text);
        } catch (Throwable th) {
            DlHelper.noteError(th);
            return null;
        }
    }

    /** What the page has recorded of a song (the sound the player played); null if nothing. */
    static org.json.JSONObject pageRecInfo(String videoId) {
        MainActivity a = instance;
        if (a == null || a.web == null || videoId == null) return null;
        final String[] out = {null};
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        String js = "(window.__dmRecInfo ? __dmRecInfo(" + org.json.JSONObject.quote(videoId) + ") : null)";
        a.runJsResult(js, (ValueCallback<String>) value -> {
            out[0] = value;
            latch.countDown();
        });
        try {
            if (!latch.await(2500L, java.util.concurrent.TimeUnit.MILLISECONDS)) return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
        return jsonObjectFromString(out[0]);
    }

    /** Hands the recorded sound of a song to download job {@code jobId} (pieces arrive through dlChunk/dlDone). */
    static void pageRecSend(int jobId, String videoId) {
        MainActivity a = instance;
        if (a == null || a.web == null) {
            DownloadService.pageDone(jobId, false, "страница недоступна");
            return;
        }
        a.runJs("(window.__dmRecSend ? __dmRecSend(" + jobId + "," + org.json.JSONObject.quote(videoId) + ")"
                + " : (window.DmNative && DmNative.dlDone(" + jobId + ",false,'страница не готова')))");
    }

    /** Starts a download inside the page (same network path and cookies as playback). */
    static void pageFetchStart(int jobId, String url) {
        MainActivity a = instance;
        if (a == null || a.web == null) {
            DownloadService.pageDone(jobId, false, "страница недоступна");
            return;
        }
        a.runJs("(window.__dmFetchStream ? __dmFetchStream(" + jobId + "," + org.json.JSONObject.quote(url)
                + ") : (window.DmNative && DmNative.dlDone(" + jobId + ",false,'страница не готова')))");
    }

    public void loadHome() {
        lastLoaded = System.currentTimeMillis();
        runOnUiThread(() -> {
            WebView w = web;
            if (w != null) w.loadUrl(MUSIC_HOME);
        });
    }

    void reload() {
        WebView w = web;
        if (w != null) w.reload();
    }

    void goHome() {
        WebView w = web;
        if (w != null) w.loadUrl(MUSIC_HOME);
    }

    void seekBy(int seconds) {
        runJs("(()=>{const v=window.__dmVideo&&__dmVideo();if(v){try{v.currentTime=Math.max(0,Math.min(v.duration||1e9,v.currentTime+" + seconds + "));}catch(_){}}})()");
    }

    void applyPageTheme(final boolean dark) {
        runOnUiThread(() -> {
            if (dark != isDark) {
                isDark = dark;
                getSharedPreferences("dm", 0).edit().putBoolean("page_dark", dark).apply();
                WebView w = web;
                if (w != null) w.setBackgroundColor(dark ? 0xFF111111 : 0xFFFFFFFF);
                if (fab != null) fab.setThemeDark(dark);
                if (win != null) win.onThemeChanged();
            }
        });
    }

    // ------------------------------------------------------------------ floating button

    private void buildFab() {
        LiquidGlassFab f = new LiquidGlassFab(this, 54);
        f.setThemeDark(isDark);
        f.setStatusColor(statusColor);
        f.setElevation(dp(130));
        fab = f;
        setupFabTouch();
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(54), dp(54), Gravity.END | Gravity.BOTTOM);
        lp.setMarginEnd(dp(16));
        lp.bottomMargin = dp(96);
        root.addView(f, lp);
        final float sx = getSharedPreferences("dm", 0).getFloat("fab_x", -1f);
        final float sy = getSharedPreferences("dm", 0).getFloat("fab_y", -1f);
        if (sx < 0 || sy < 0) return;
        f.post(() -> {
            FrameLayout r = root;
            if (fab == null || r == null || fab.getWidth() == 0) return;
            fab.setX(clamp(sx, 0, Math.max(0, r.getWidth() - fab.getWidth())));
            fab.setY(clamp(sy, 0, Math.max(0, r.getHeight() - fab.getHeight())));
        });
    }

    private void setupFabTouch() {
        fab.setOnTouchListener((view, ev) -> onFabTouch(view, ev));
    }

    private boolean onFabTouch(View view, MotionEvent ev) {
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downRawX = ev.getRawX();
            downRawY = ev.getRawY();
            startX = view.getX();
            startY = view.getY();
            downT = System.currentTimeMillis();
            dragging = false;
            fab.setDragging(true);
            view.animate().scaleX(0.94f).scaleY(0.94f).setDuration(120L).setInterpolator(ease).start();
        } else if (action == MotionEvent.ACTION_MOVE) {
            float dx = ev.getRawX() - downRawX;
            float dy = ev.getRawY() - downRawY;
            if (!dragging && (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6))) dragging = true;
            if (dragging) {
                float maxX = Math.max(0, (root.getWidth() - view.getWidth()) - dp(8));
                float maxY = Math.max(0, (root.getHeight() - view.getHeight()) - dp(8));
                view.setX(clamp(startX + dx, dp(8), maxX));
                view.setY(clamp(startY + dy, dp(24), maxY));
                fab.triggerRefresh();
                if (win != null) win.onFabMoved();
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            fab.setDragging(false);
            view.animate().scaleX(1f).scaleY(1f).setDuration(220L).setInterpolator(ease).start();
            if (dragging) {
                getSharedPreferences("dm", 0).edit().putFloat("fab_x", view.getX()).putFloat("fab_y", view.getY()).apply();
                if (win != null) win.onFabMoved();
            } else if (action == MotionEvent.ACTION_UP) {
                if (win.isOpen()) {
                    win.close();
                } else if (System.currentTimeMillis() - downT > 550) {
                    openDownloadWindow();
                } else {
                    win.showMenu();
                }
            }
            downT = 0L;
        }
        return true;
    }

    private float startX;
    private float startY;

    /**
     * Where a window should appear: always at the bottom edge (as before), on the same side as the
     * floating button, and never covering it — above the button when it sits low, below it when it
     * sits high.
     */
    static final class Anchor {
        final boolean alignStart;
        /** true: the window sits above the button (grows up from the bottom edge); false: below it. */
        final boolean above;
        /** true: neither side has room — the window takes the whole height, the button stays on top of it. */
        final boolean full;
        final int topMargin;
        final int bottomMargin;
        final int sideMargin;

        Anchor(boolean alignStart, boolean above, boolean full, int topMargin, int bottomMargin, int sideMargin) {
            this.alignStart = alignStart;
            this.above = above;
            this.full = full;
            this.topMargin = topMargin;
            this.bottomMargin = bottomMargin;
            this.sideMargin = sideMargin;
        }

        boolean fromBottom() {
            return !full && above;
        }

        int gravity() {
            return (full || above ? Gravity.BOTTOM : Gravity.TOP) | (alignStart ? Gravity.START : Gravity.END);
        }
    }

    Anchor windowAnchor() {
        boolean alignStart = false;
        boolean above = true;
        boolean full = false;
        int top = dp(36);
        int bottom = dp(12);
        try {
            int h = root.getHeight();
            int w = root.getWidth();
            if (fab != null && h > 0 && w > 0) {
                float cx = fab.getX() + fab.getWidth() / 2f;
                alignStart = cx < w * 0.45f;                    // button on the left -> window on the left
                int fabTop = (int) fab.getY();
                int fabBottom = fabTop + fab.getHeight();
                int spaceAbove = Math.max(0, fabTop - dp(10) - dp(36));
                int spaceBelow = Math.max(0, h - fabBottom - dp(10) - dp(12));
                above = spaceAbove >= spaceBelow;                // open on the side where there is more room
                int room = Math.max(spaceAbove, spaceBelow);
                // the menu needs ~500 dp: when the button leaves less room on both sides, the window takes the
                // whole height (never cut) and the button stays on top of it
                if (room < dp(500)) full = true;
                if (full) {
                    top = dp(36);
                    bottom = dp(12);
                } else if (above) {
                    bottom = h - fabTop + dp(10);
                } else {
                    top = fabBottom + dp(10);
                }
            }
        } catch (Throwable ignored) {
        }
        return new Anchor(alignStart, above, full, top, bottom, dp(16));
    }

    /** Maximum height for a window: the room on its side, or the whole screen height for a "full" window. */
    int windowMaxHeight(Anchor a) {
        int h = root.getHeight();
        if (h <= 0) return -1;
        return Math.max(dp(160), h - a.topMargin - a.bottomMargin - dp(4));
    }

    void updateFabDot() {
        LiquidGlassFab f = fab;
        if (f != null) f.setStatusColor(vpnRouted ? COLOR_OK : statusColor);
    }

    void openDownloadWindow() {
        WebView w = web;
        if (w == null) return;
        w.evaluateJavascript("(window.__dmNow ? __dmNow() : null)", (ValueCallback<String>) value -> {
            String id = "";
            String title = "";
            String artist = "";
            try {
                JSONObject o = new JSONObject(value == null ? "null" : value);
                id = o.optString("id", "");
                title = o.optString("title", "");
                artist = o.optString("artist", "");
            } catch (Exception ignored) {
            }
            if (id.isEmpty()) {
                toast("Сначала включите песню");
            } else {
                win.showDownload(id, title, artist);
            }
        });
    }

    boolean isDetubeInstalled() {
        try {
            getPackageManager().getPackageInfo(DETUBE_PKG, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    void openDetube() {
        try {
            startActivity(getPackageManager().getLaunchIntentForPackage(DETUBE_PKG));
        } catch (Exception e) {
            toast("DeTube не найден");
        }
    }

    // ------------------------------------------------------------------ engine / strategies

    private static Bypass.Preset defaultPreset() {
        return RemoteStrategies.defaultPreset();
    }

    private void startEngine(final boolean first) {
        RemoteStrategies.refreshRemoteAsync(this);
        new Thread(() -> {
            final boolean vpn = VpnUtil.isVpnActive(MainActivity.this);
            runOnUiThread(() -> applyVpnRoute(vpn, first));
        }, "dm-engine").start();
    }

    private void applyVpnRoute(boolean vpn, final boolean load) {
        if (!load && !engineRoutedOnce) return;
        if (vpn) {
            if (vpnRouted) return;
            vpnRouted = true;
            statusColor = COLOR_OK;
            updateFabDot();
            Bypass.stop();
            Bypass.clearProxy(() -> {
                if (load) loadHome();
                else reload();
            });
            if (!vpnWarnedThisSession) {
                vpnWarnedThisSession = true;
                toast("Активен системный VPN — соединение напрямую");
            }
        } else {
            if (!load && !vpnRouted) return;
            vpnRouted = false;
            onNoVpn(load);
        }
        engineRoutedOnce = true;
    }

    private boolean userOnAuto() {
        try {
            String id = getSharedPreferences("dm", 0).getString("preset_id", null);
            return id == null || id.isEmpty() || "vela_auto".equals(id);
        } catch (Throwable t) {
            return true;
        }
    }

    private void onNoVpn(final boolean load) {
        updateFabDot();
        new Thread(() -> {
            boolean ok = false;
            // 1) Fast path: the strategy remembered for this network + time slot, started manually.
            if (userOnAuto() && !VpnUtil.isVpnActive(this)) {
                try {
                    String method = TimeStrategy.recallMethod(MainActivity.this);
                    if (method != null) {
                        String args = TimeStrategy.argsForMethod(defaultPreset().getArgs(), method, true);
                        if (Bypass.restart(MainActivity.this, args, "Проверенная: " + method) && Bypass.probeOk()) {
                            ok = true;
                            TimeStrategy.methodWorked(MainActivity.this);
                        } else {
                            TimeStrategy.methodFailed(MainActivity.this);
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            // 2) Normal path: saved preset (autopilot) + optimizer when the probe is weak.
            if (!ok) {
                Bypass.Preset preset = savedPreset();
                if (preset != null) {
                    boolean started = Bypass.restart(MainActivity.this, preset.getArgs(), preset.getLabel());
                    WebReload.onStrategyChanged(MainActivity.this, started);
                    if (!started || !Bypass.probeOk()) {
                        AutoStrategy.runOptimizer(MainActivity.this);
                    }
                }
            }
            Bypass.applyProxy(() -> {
                if (load) loadHome();
                else reload();
            });
        }, "dm-prepare").start();
    }

    String getCustomArgs() {
        String s = getSharedPreferences("dm", 0).getString("custom_args", null);
        return s == null ? "" : s.trim();
    }

    private Bypass.Preset savedPreset() {
        String id = getSharedPreferences("dm", 0).getString("preset_id", null);
        if (id == null) return defaultPreset();
        if (Bypass.DIRECT.equals(id)) return new Bypass.Preset(Bypass.DIRECT, "Прямое соединение", Bypass.DIRECT);
        if (RemoteStrategies.CUSTOM_ID.equals(id)) {
            String args = getCustomArgs();
            if (!args.isEmpty()) return new Bypass.Preset(RemoteStrategies.CUSTOM_ID, "Свои флаги", args);
        }
        List<Bypass.Preset> list = RemoteStrategies.load(this);
        if (list.isEmpty()) return null;
        Bypass.Preset found = RemoteStrategies.findById(id);
        return found != null ? found : list.get(0);
    }

    String currentStrategyText() {
        if (vpnRouted) return "VPN напрямую";
        return Bypass.isAlive() ? Bypass.getStatusText() : "Прямое соединение";
    }

    void useDirectConnection() {
        getSharedPreferences("dm", 0).edit().putString("preset_id", Bypass.DIRECT).apply();
        Bypass.stop();
        statusColor = COLOR_WARN;
        updateFabDot();
        toast("Прямое соединение");
        Bypass.clearProxy(this::reload);
    }

    void useCustomArgs(String args) {
        if (args == null || args.trim().isEmpty()) {
            toast("Введите флаги");
            return;
        }
        Bypass.Preset preset = new Bypass.Preset(RemoteStrategies.CUSTOM_ID, "Свои флаги", args.trim());
        getSharedPreferences("dm", 0).edit().putString("custom_args", args.trim()).putString("preset_id", RemoteStrategies.CUSTOM_ID).apply();
        applyPreset(preset);
    }

    void useStrategy(Bypass.Preset preset) {
        getSharedPreferences("dm", 0).edit().putString("preset_id", preset.getId()).remove("custom_args").apply();
        applyPreset(preset);
    }

    private void applyPreset(final Bypass.Preset preset) {
        statusColor = COLOR_WARN;
        updateFabDot();
        toast("Запуск " + preset.getLabel() + "…");
        new Thread(() -> {
            final boolean started = Bypass.restart(MainActivity.this, preset.getArgs(), preset.getLabel());
            WebReload.onStrategyChanged(MainActivity.this, started);
            runOnUiThread(() -> onStrategyRestarted(started, preset));
        }, "dm-restart").start();
    }

    private void onStrategyRestarted(boolean started, Bypass.Preset preset) {
        if (isDestroyed() || isFinishing()) return;
        statusColor = started ? COLOR_OK : COLOR_DANGER;
        updateFabDot();
        if (started) {
            toast(preset.getLabel() + " — готово");
            TimeStrategy.onUserPicked(this, preset.getArgs(), preset.getLabel(), userOnAuto());
        } else {
            String err = Bypass.getLastError();
            toast("Ошибка запуска: " + (err == null ? "VelaMirel" : err));
        }
        Bypass.applyProxy(this::reload);
    }

    void autoFindStrategy() {
        statusColor = COLOR_WARN;
        updateFabDot();
        toast("Ищу рабочую стратегию…");
        new Thread(() -> {
            AutoStrategy.runOptimizer(MainActivity.this);
            runOnUiThread(this::onAutoFindDone);
        }, "dm-autofind").start();
    }

    private void onAutoFindDone() {
        statusColor = Bypass.isAlive() ? COLOR_OK : COLOR_DANGER;
        updateFabDot();
        toast(currentStrategyText() + " — готово");
        Bypass.applyProxy(this::reload);
    }

    private void onMainFrameError() {
        statusColor = COLOR_DANGER;
        updateFabDot();
        if (System.currentTimeMillis() - lastLoaded < 4000) failAttempts++;
        List<Bypass.Preset> list = RemoteStrategies.load(this);
        if (list.isEmpty() || failAttempts > list.size() || vpnRouted) {
            toast("Сайт недоступен — попробуйте другую стратегию (меню)");
            return;
        }
        toast("Ошибка сети — подбираю рабочую стратегию…");
        new Thread(() -> {
            final boolean rotated = AutoStrategy.rotateNext(MainActivity.this);
            runOnUiThread(() -> {
                if (rotated) {
                    statusColor = COLOR_OK;
                    updateFabDot();
                    reload();
                }
            });
        }, "dm-rotate").start();
        WebReload.scheduleReload(this);
    }

}
