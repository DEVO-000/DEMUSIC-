package app.demusic;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import androidx.core.view.ViewCompat;

/* JADX INFO: loaded from: classes2.dex */
public class SplashActivity extends Activity {
    private static final long SPLASH_MS = 2600;
    private boolean gone = false;
    private WebView web;

    @Override // android.app.Activity
    protected void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        WebView webView = new WebView(this);
        this.web = webView;
        webView.setBackgroundColor(ViewCompat.MEASURED_STATE_MASK);
        webView.getSettings().setJavaScriptEnabled(true);
        setContentView(webView);
        webView.loadUrl("file:///android_asset/splash.html");
        webView.setOnTouchListener(new View.OnTouchListener() { // from class: app.demusic.SplashActivity.1
            @Override // android.view.View.OnTouchListener
            public boolean onTouch(View view, MotionEvent motionEvent) {
                if (motionEvent.getAction() == 1) {
                    SplashActivity.this.go();
                    return false;
                }
                return false;
            }
        });
        webView.postDelayed(new Runnable() { // from class: app.demusic.SplashActivity.2
            @Override // java.lang.Runnable
            public void run() {
                SplashActivity.this.go();
            }
        }, SPLASH_MS);
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void go() {
        if (this.gone || isFinishing()) {
            return;
        }
        this.gone = true;
        try {
            startActivity(new Intent(this, (Class<?>) MainActivity.class));
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        } catch (Throwable th) {
        }
        finish();
    }

    @Override // android.app.Activity
    protected void onDestroy() {
        WebView webView = this.web;
        this.web = null;
        if (webView != null) {
            try {
                webView.stopLoading();
                if (webView.getParent() instanceof ViewGroup) {
                    ((ViewGroup) webView.getParent()).removeView(webView);
                }
                webView.destroy();
            } catch (Throwable th) {
            }
        }
        super.onDestroy();
    }
}
