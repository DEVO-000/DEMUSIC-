package app.demusic;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;

import androidx.core.content.FileProvider;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.lang.ref.WeakReference;
import java.security.MessageDigest;
import java.util.concurrent.atomic.AtomicBoolean;

/** In-app updates: update.json on GitHub → download → system installer. */
public final class AppUpdate {
    private static final long AUTO_CHECK_INTERVAL_MS = 6L * 3600 * 1000;
    public static final String GITHUB_REPO = "DEVO-000/DEMUSIC-";
    public static final String UPDATES_DIR = "updates";
    private static final String[] FEED_URLS = {
            "https://raw.githubusercontent.com/DEVO-000/DEMUSIC-/main/update.json",
            "https://cdn.jsdelivr.net/gh/DEVO-000/DEMUSIC-@main/update.json"
    };
    private static final AtomicBoolean CHECKING = new AtomicBoolean(false);
    private static volatile Info available;
    private static volatile WeakReference<Activity> activityRef = new WeakReference<>(null);
    private static volatile long lastAutoCheckAt = 0;

    private AppUpdate() {
    }

    static final class Info {
        int versionCode;
        String versionName = "";
        String apkUrl = "";
        String notes = "";
        String sha256 = "";
        java.util.ArrayList<String> notesList = new java.util.ArrayList<>();

        static Info parse(String json) {
            if (json == null || json.length() == 0) return null;
            try {
                JSONObject o = new JSONObject(json);
                int code = o.optInt("versionCode", -1);
                String url = o.optString("apkUrl", "");
                if (code <= 0 || !(url.startsWith("https://") || url.startsWith("http://"))) return null;
                Info info = new Info();
                info.versionCode = code;
                info.versionName = o.optString("versionName", "");
                info.apkUrl = url;
                info.notes = o.optString("notes", "");
                info.sha256 = o.optString("sha256", "");
                // the update window shows a list; lines starting with '#' are headers
                org.json.JSONArray arr = o.optJSONArray("notesList");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        String line = arr.optString(i, "");
                        if (!line.isEmpty()) info.notesList.add(line);
                    }
                } else if (!info.notes.isEmpty()) {
                    for (String line : info.notes.split("\\n")) {
                        String t = line.trim();
                        if (!t.isEmpty()) info.notesList.add(t.startsWith("•") ? t.substring(1).trim() : t);
                    }
                }
                return info;
            } catch (Throwable th) {
                return null;
            }
        }
    }

    public static int currentVersionCode(Context context) {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionCode;
        } catch (Throwable th) {
            return 0;
        }
    }

    public static String currentVersionName(Context context) {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (Throwable th) {
            return "?";
        }
    }

    public static void scheduleStartupCheck(Activity activity) {
        if (activity != null) activityRef = new WeakReference<>(activity);
        long now = System.currentTimeMillis();
        if (now - lastAutoCheckAt < AUTO_CHECK_INTERVAL_MS) return;
        lastAutoCheckAt = now;
        new Thread(() -> runCheck(false), "demusic-update-check").start();
    }

    public static void checkNow(Activity activity) {
        if (activity != null) activityRef = new WeakReference<>(activity);
        DlHelper.infoToast(activity, "Проверяю обновления…");
        new Thread(() -> runCheck(true), "demusic-update-check").start();
    }

    private static void runCheck(boolean manual) {
        Activity activity = activityRef.get();
        if (activity == null) return;
        Context app = activity.getApplicationContext();
        if (!CHECKING.compareAndSet(false, true)) return;
        try {
            Info info = null;
            for (String url : FEED_URLS) {
                try {
                    byte[] bytes = DmNet.getBytes(url, null, 256 * 1024);
                    info = Info.parse(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
                } catch (Throwable th) {
                    DlHelper.noteError(th);
                }
                if (info != null) break;
            }
            int current = currentVersionCode(app);
            if (info != null && info.versionCode > current) {
                available = info;
                final Info found = info;
                Activity a = activityRef.get();
                if (a != null && !a.isFinishing()) {
                    a.runOnUiThread(() -> showDialog(a, found));
                } else {
                    DlHelper.infoToast(app, "Доступно обновление " + info.versionName + " — откройте меню");
                }
            } else if (manual) {
                available = null;
                DlHelper.infoToast(app, info == null ? "Не удалось проверить обновления (сервер обновлений недоступен)" : "У вас последняя версия (" + currentVersionName(app) + ")");
            }
        } finally {
            CHECKING.set(false);
        }
    }

    /** The update window: the HTML card (with the globe) shown on top of the app. */
    private static void showDialog(final Activity activity, final Info info) {
        try {
            UpdateWindow.show(activity, info);
        } catch (Throwable th) {
            DlHelper.noteError(th);
            DlHelper.infoToast(activity, "Доступно обновление " + info.versionName);
        }
    }

    static String apkName(Info info) {
        String v = info.versionName == null || info.versionName.length() == 0 ? String.valueOf(info.versionCode) : info.versionName;
        return ("DEMUSIC-" + v + ".apk").replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    public static String menuSubtitle(Context context) {
        File pending = pendingApk(context);
        if (pending != null) return "Скачано: " + pending.getName() + " — нажмите, чтобы установить";
        Info info = available;
        if (info != null) return "Доступна версия " + info.versionName;
        return "Автопроверка при запуске · текущая " + currentVersionName(context);
    }

    public static boolean isAvailable() {
        return available != null;
    }

    static File pendingApk(Context context) {
        try {
            File[] files = new File(context.getCacheDir(), UPDATES_DIR).listFiles();
            if (files == null) return null;
            File best = null;
            for (File f : files) {
                if (!f.getName().endsWith(".apk")) continue;
                if (f.length() < 100000 || !isNewer(context, f)) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                } else if (best == null || f.lastModified() > best.lastModified()) {
                    best = f;
                }
            }
            return best;
        } catch (Throwable th) {
            return null;
        }
    }

    private static boolean isNewer(Context context, File file) {
        try {
            PackageManager pm = context.getPackageManager();
            if (pm == null) return true;
            PackageInfo info = pm.getPackageArchiveInfo(file.getAbsolutePath(), 0);
            return info == null || info.versionCode > currentVersionCode(context);
        } catch (Throwable th) {
            return true;
        }
    }

    static boolean promptInstallPending(final Activity activity) {
        final File pending = activity == null ? null : pendingApk(activity);
        if (pending == null) return false;
        try {
            new AlertDialog.Builder(activity)
                    .setTitle("Обновление уже скачано")
                    .setMessage("Файл " + pending.getName() + " скачан ранее. Установить его сейчас?")
                    .setPositiveButton("Установить", (dialog, which) -> install(activity, pending))
                    .setNegativeButton("Проверить заново", (dialog, which) -> {
                        //noinspection ResultOfMethodCallIgnored
                        pending.delete();
                        checkNow(activity);
                    })
                    .setNeutralButton("Позже", null)
                    .setCancelable(true)
                    .show();
            return true;
        } catch (Throwable th) {
            return false;
        }
    }

    public static void install(Context context, File file) {
        Context app = context.getApplicationContext();
        if (file == null || !file.exists()) {
            DlHelper.infoToast(app, "Файл обновления не найден");
            return;
        }
        if (!verifySha(file)) {
            DlHelper.infoToast(app, "Файл обновления повреждён — скачайте заново");
            //noinspection ResultOfMethodCallIgnored
            file.delete();
            return;
        }
        if (Build.VERSION.SDK_INT >= 26 && !app.getPackageManager().canRequestPackageInstalls()) {
            try {
                Intent i = new Intent("android.settings.MANAGE_UNKNOWN_APP_SOURCES", Uri.parse("package:" + app.getPackageName()));
                i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                app.startActivity(i);
                DlHelper.infoToast(app, "Разрешите установку из неизвестных источников, затем нажмите «Установить» ещё раз");
            } catch (Throwable th) {
                DlHelper.infoToast(app, "Не удалось открыть настройки установки");
            }
            return;
        }
        try {
            Uri uri = FileProvider.getUriForFile(app, app.getPackageName() + ".fileprovider", file);
            Intent i = new Intent(Intent.ACTION_INSTALL_PACKAGE);
            i.setData(uri);
            i.setFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            app.startActivity(i);
        } catch (Throwable th) {
            DlHelper.infoToast(app, "Не удалось открыть установщик: " + DlHelper.text(th));
        }
    }

    private static boolean verifySha(File file) {
        String expected = available == null ? "" : available.sha256;
        if (expected == null || expected.length() != 64) return true;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (FileInputStream fis = new FileInputStream(file)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = fis.read(buf)) >= 0) md.update(buf, 0, n);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b));
            return sb.toString().equalsIgnoreCase(expected);
        } catch (Throwable th) {
            return true;
        }
    }

    static void showCrashLog(final Activity activity) {
        try {
            final String log = DlHelper.readCrashLog(activity);
            new AlertDialog.Builder(activity)
                    .setTitle("Журнал ошибок")
                    .setMessage(log)
                    .setPositiveButton("OK", null)
                    .setNeutralButton("Копировать", (dialog, which) -> {
                        try {
                            ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("DEMUSIC crash log", log));
                        } catch (Throwable ignored) {
                        }
                    })
                    .setCancelable(true)
                    .show();
        } catch (Throwable th) {
            DlHelper.infoToast(activity, "Не удалось открыть журнал");
        }
    }
}
