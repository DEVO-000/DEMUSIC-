package app.demusic;

import android.content.Context;

/* JADX INFO: loaded from: classes2.dex */
public final class DmApp {

    /* JADX INFO: renamed from: app, reason: collision with root package name */
    private static volatile Context f3app;

    private DmApp() {
    }

    public static void set(Context context) {
        if (context != null) {
            f3app = context.getApplicationContext();
        }
    }

    public static Context get() {
        return f3app;
    }
}
