package app.demusic;

import android.webkit.JavascriptInterface;
import org.json.JSONObject;

/* JADX INFO: loaded from: classes2.dex */
public final class DmExtra {
    private final MainActivity act;

    public DmExtra(MainActivity mainActivity) {
        this.act = mainActivity;
    }

    @JavascriptInterface
    public void playPressed() {
        try {
            PlaybackService.playAttempt();
        } catch (Throwable th) {
        }
    }

    @JavascriptInterface
    public void holdDownload(final String str) {
        if (this.act == null || str == null) {
            return;
        }
        this.act.runOnUiThread(new Runnable() { // from class: app.demusic.DmExtra.1
            @Override // java.lang.Runnable
            public void run() {
                try {
                    JSONObject jSONObject = new JSONObject(str);
                    String strOptString = jSONObject.optString("id", "");
                    if (strOptString.length() >= 6) {
                        String strOptString2 = jSONObject.optString("title", "");
                        String strOptString3 = jSONObject.optString("artist", "");
                        if (DmExtra.this.act.win != null) {
                            DmExtra.this.act.win.showDownload(strOptString, strOptString2, strOptString3);
                        }
                    }
                } catch (Throwable th) {
                    DlHelper.noteError(th);
                }
            }
        });
    }
}
