package app.demusic;

import android.app.Activity;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONArray;

/**
 * The update window from assets/dm_update.html (a self-contained card with the WebGL globe),
 * shown as a transparent WebView layer on top of the app. The page calls {@code DmUpdate.install()}
 * for «Обновить» and {@code DmUpdate.closed()} when it hides itself.
 */
final class UpdateWindow {
    private static WebView view;
    private static Activity activity;
    private static AppUpdate.Info shown;

    private UpdateWindow() {
    }

    static boolean isShown() {
        return view != null;
    }

    static void show(final Activity a, final AppUpdate.Info info) {
        if (a == null || info == null) return;
        a.runOnUiThread(() -> showUi(a, info));
    }

    private static void showUi(Activity a, AppUpdate.Info info) {
        dismiss();
        activity = a;
        shown = info;
        WebView w = new WebView(a);
        view = w;
        w.setBackgroundColor(0x00000000);
        w.getSettings().setJavaScriptEnabled(true);
        w.getSettings().setDomStorageEnabled(true);
        w.getSettings().setAllowFileAccess(false);
        w.getSettings().setMediaPlaybackRequiresUserGesture(false);
        w.setHorizontalScrollBarEnabled(false);
        w.setVerticalScrollBarEnabled(false);
        w.addJavascriptInterface(new Bridge(), "DmUpdate");
        w.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView v, String url) {
                JSONArray notes = new JSONArray();
                for (String n : info.notesList) notes.put(n);
                String notesJson = info.notesList.isEmpty() ? "['#Что нового','Исправлены ошибки и улучшена стабильность']" : notes.toString();
                String js = "window.showUpdate(" + org.json.JSONObject.quote(info.versionName) + "," + notesJson + ","
                        + org.json.JSONObject.quote(info.apkUrl) + ");";
                v.evaluateJavascript(js, null);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, android.webkit.WebResourceRequest req) {
                // never navigate away from the card: downloads start natively
                return req != null && req.getUrl() != null && !String.valueOf(req.getUrl()).startsWith("file:///android_asset/");
            }
        });
        FrameLayout root = a.findViewById(android.R.id.content);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -1);
        root.addView(w, lp);
        if (a.getWindow() != null) {
            try {
                int vis = a.getWindow().getDecorView().getSystemUiVisibility();
                a.getWindow().getDecorView().setSystemUiVisibility(vis);
            } catch (Throwable ignored) {
            }
        }
        w.loadUrl("file:///android_asset/dm_update.html");
    }

    static void dismiss() {
        final Activity a = activity;
        final WebView w = view;
        view = null;
        activity = null;
        if (w == null) return;
        if (a == null) return;
        a.runOnUiThread(() -> {
            try {
                w.stopLoading();
                w.loadUrl("about:blank");
            } catch (Throwable ignored) {
            }
            try {
                ViewGroup p = (ViewGroup) w.getParent();
                if (p != null) p.removeView(w);
            } catch (Throwable ignored) {
            }
            try {
                w.destroy();
            } catch (Throwable ignored) {
            }
            // the card may have been shown over the floating button; bring the window flags back
                try {
                    MainActivity m = MainActivity.get();
                    if (m != null) m.applyImmersive();
                } catch (Throwable ignored) {
                }
        });
    }

    /** JS side of the window (window.DmUpdate). */
    private static final class Bridge {
        @JavascriptInterface
        public void install() {
            final Activity a = activity;
            final AppUpdate.Info info = shown;
            if (a == null || info == null) return;
            a.runOnUiThread(() -> {
                try {
                    DownloadService.enqueueUpdate(a.getApplicationContext(), info.apkUrl, AppUpdate.apkName(info));
                } catch (Throwable th) {
                    DlHelper.noteError(th);
                    DlHelper.errorToast(a.getApplicationContext(), "обновление", th);
                }
            });
        }

        @JavascriptInterface
        public void closed() {
            dismiss();
        }

        @JavascriptInterface
        public void haptic() {
            try {
                android.os.Vibrator v = (android.os.Vibrator) activity.getSystemService(Context.VIBRATOR_SERVICE);
                if (v != null) {
                    if (android.os.Build.VERSION.SDK_INT >= 26) {
                        v.vibrate(android.os.VibrationEffect.createWaveform(new long[]{50, 24, 32, 30}, -1));
                    } else {
                        v.vibrate(new long[]{50, 24, 32, 30}, -1);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    }
}
