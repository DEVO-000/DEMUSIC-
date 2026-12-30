package app.demusic;

/* JADX INFO: loaded from: classes2.dex */
public final class MenuActions {
    private MenuActions() {
    }

    public static final class UpdateCheck implements Runnable {
        private final MainActivity act;
        private final DmWindow win;

        public UpdateCheck(DmWindow dmWindow, MainActivity mainActivity) {
            this.win = dmWindow;
            this.act = mainActivity;
        }

        @Override // java.lang.Runnable
        public void run() {
            try {
                if (this.win != null) {
                    this.win.close();
                }
                if (this.act != null && AppUpdate.promptInstallPending(this.act)) {
                    return;
                }
                AppUpdate.checkNow(this.act);
            } catch (Throwable th) {
                DlHelper.infoToast(this.act, "Не удалось проверить обновления");
            }
        }
    }

    public static final class Guide implements Runnable {
        private final MainActivity act;
        private final DmWindow win;

        public Guide(DmWindow dmWindow, MainActivity mainActivity) {
            this.win = dmWindow;
            this.act = mainActivity;
        }

        @Override // java.lang.Runnable
        public void run() {
            try {
                if (this.win != null) {
                    this.win.close();
                }
                Onboarding.showGuide(this.act);
            } catch (Throwable th) {
                DlHelper.infoToast(this.act, "Не удалось открыть инструкцию");
            }
        }
    }

    public static final class CrashLog implements Runnable {
        private final MainActivity act;
        private final DmWindow win;

        public CrashLog(DmWindow dmWindow, MainActivity mainActivity) {
            this.win = dmWindow;
            this.act = mainActivity;
        }

        @Override // java.lang.Runnable
        public void run() {
            try {
                if (this.win != null) {
                    this.win.close();
                }
                AppUpdate.showCrashLog(this.act);
            } catch (Throwable th) {
                DlHelper.infoToast(this.act, "Не удалось открыть журнал");
            }
        }
    }
}
