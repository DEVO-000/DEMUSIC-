package app.demusic;

import android.os.Handler;
import android.os.Looper;
import android.webkit.WebView;

/* JADX INFO: loaded from: classes2.dex */
public final class WebReload {
    private static final long FAILED_WINDOW_MS = 300000;
    private static final int MAX_PENDING = 2;
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static volatile long lastFailedAt = 0;
    private static volatile int pending = 0;

    static /* synthetic */ int access$010() {
        int i = pending;
        pending = i - 1;
        return i;
    }

    private WebReload() {
    }

    public static void onLoaded() {
        lastFailedAt = 0L;
        pending = 0;
    }

    public static void markFailed() {
        lastFailedAt = System.currentTimeMillis();
    }

    public static void scheduleReload(MainActivity mainActivity) {
        markFailed();
        schedule(mainActivity, 9000L);
    }

    public static void onStrategyChanged(MainActivity mainActivity, boolean z) {
        if (!z) {
            return;
        }
        long j = lastFailedAt;
        if (j == 0 || System.currentTimeMillis() - j > FAILED_WINDOW_MS) {
            return;
        }
        schedule(mainActivity, 2500L);
    }

    private static void schedule(final MainActivity mainActivity, long j) {
        if (mainActivity == null || mainActivity.isFinishing() || pending >= 2) {
            return;
        }
        pending++;
        UI.postDelayed(new Runnable() { // from class: app.demusic.WebReload.1
            @Override // java.lang.Runnable
            public void run() {
                WebReload.access$010();
                try {
                    WebView webView = mainActivity.web;
                    if (webView == null || mainActivity.isFinishing() || WebReload.lastFailedAt == 0) {
                        return;
                    }
                    webView.reload();
                } catch (Throwable th) {
                }
            }
        }, j);
    }
}
