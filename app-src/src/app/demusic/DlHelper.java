package app.demusic;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.widget.Toast;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.RandomAccessFile;
import java.io.StringWriter;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/* JADX INFO: loaded from: classes2.dex */
public final class DlHelper {
    private static final String LOG_NAME = "demusic_crash.txt";
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static volatile String lastError = "";

    private DlHelper() {
    }

    public static void noteError(Throwable th) {
        if (th != null) {
            try {
                lastError = text(th);
            } catch (Throwable th2) {
            }
        }
    }

    public static String text(Throwable th) {
        if (th == null) {
            return "";
        }
        try {
            String simpleName = th.getClass().getSimpleName();
            String message = th.getMessage();
            if (message != null && !message.isEmpty()) {
                if (message.length() > 160) {
                    message = message.substring(0, 160) + "…";
                }
                return simpleName + ": " + message;
            }
            return simpleName;
        } catch (Throwable th2) {
            return "ошибка";
        }
    }

    private static void toast(Context context, final String str) {
        if (context == null || str == null) {
            return;
        }
        final Context applicationContext = context.getApplicationContext();
        UI.post(new Runnable() { // from class: app.demusic.DlHelper.1
            @Override // java.lang.Runnable
            public void run() {
                try {
                    Toast.makeText(applicationContext, str, 1).show();
                } catch (Throwable th) {
                }
            }
        });
    }

    public static void resultToast(Context context, String str, int i) {
        if (str == null) {
            str = "";
        }
        try {
            if (str.length() > 60) {
                str = str.substring(0, 60) + "…";
            }
            if (i == 1) {
                lastError = "";
                toast(context, "Скачано: " + str);
                return;
            }
            String str2 = lastError;
            lastError = "";
            String str3 = "Ошибка скачивания: " + str;
            if (!str2.isEmpty()) {
                str3 = str3 + "\n" + str2;
            }
            toast(context, str3);
        } catch (Throwable th) {
        }
    }

    public static void resultToastRunning(Context context, String str) {
        if (str == null) {
            str = "";
        }
        if (str.length() > 60) {
            str = str.substring(0, 60) + "…";
        }
        toast(context, "Скачиваем: " + str);
    }

    public static void infoToast(Context context, String str) {
        if (str == null || context == null) {
            return;
        }
        toast(context, str);
    }

    public static String lastErrorText() {
        String str = lastError;
        return str == null ? "" : str;
    }

    private static File crashLogFile(Context context) {
        File externalFilesDir = context.getExternalFilesDir(null);
        if (externalFilesDir == null) {
            externalFilesDir = context.getFilesDir();
        }
        return new File(externalFilesDir, LOG_NAME);
    }

    public static String crashLogSummary(Context context) {
        try {
            File fileCrashLogFile = crashLogFile(context);
            if (fileCrashLogFile.exists() && fileCrashLogFile.length() != 0) {
                String fileTail = readFileTail(fileCrashLogFile, 4000);
                int iIndexOf = fileTail.indexOf("=== ");
                if (iIndexOf >= 0) {
                    int iIndexOf2 = fileTail.indexOf(10, iIndexOf);
                    return "Есть записи: " + (iIndexOf2 > iIndexOf ? fileTail.substring(iIndexOf + 4, Math.min(iIndexOf2, iIndexOf + 60)) : "…");
                }
                return "Есть записи";
            }
            return "Падений не зафиксировано";
        } catch (Throwable th) {
            return "Журнал недоступен";
        }
    }

    public static String readCrashLog(Context context) {
        try {
            File fileCrashLogFile = crashLogFile(context);
            if (fileCrashLogFile.exists() && fileCrashLogFile.length() != 0) {
                String fileTail = readFileTail(fileCrashLogFile, 8000);
                return fileTail.length() == 0 ? "Журнал пуст." : fileTail;
            }
            return "Журнал пуст: падений не зафиксировано.";
        } catch (Throwable th) {
            return "Не удалось прочитать журнал.";
        }
    }

    private static String readFileTail(File file, int i) throws Exception {
        int iIndexOf;
        RandomAccessFile randomAccessFile = new RandomAccessFile(file, "r");
        try {
            long length = randomAccessFile.length();
            int iMin = (int) Math.min(length, ((long) i) * 4);
            byte[] bArr = new byte[iMin];
            long j = iMin;
            randomAccessFile.seek(length - j);
            int i2 = 0;
            while (i2 < iMin) {
                int i3 = randomAccessFile.read(bArr, i2, iMin - i2);
                if (i3 < 0) {
                    break;
                }
                i2 += i3;
            }
            String str = new String(bArr, 0, i2, StandardCharsets.UTF_8);
            if (str.length() > i) {
                str = str.substring(str.length() - i);
            }
            if (j < length && (iIndexOf = str.indexOf(10)) >= 0 && iIndexOf < 200) {
                str = str.substring(iIndexOf + 1);
            }
            return str;
        } finally {
            randomAccessFile.close();
        }
    }

    public static void errorToast(Context context, String str, Throwable th) {
        if (str == null) {
            str = "";
        }
        try {
            if (str.length() > 60) {
                str = str.substring(0, 60) + "…";
            }
            toast(context, "Ошибка скачивания: " + str + "\n" + text(th));
        } catch (Throwable th2) {
        }
    }

    public static void installCrashLog(final Context context) {
        try {
            final Thread.UncaughtExceptionHandler defaultUncaughtExceptionHandler = Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() { // from class: app.demusic.DlHelper.2
                @Override // java.lang.Thread.UncaughtExceptionHandler
                public void uncaughtException(Thread thread, Throwable th) {
                    try {
                        DlHelper.appendLog(context, DlHelper.header(context, "Java crash") + DlHelper.stack(th));
                    } catch (Throwable th2) {
                    }
                    if (defaultUncaughtExceptionHandler == null || defaultUncaughtExceptionHandler == this) {
                        return;
                    }
                    defaultUncaughtExceptionHandler.uncaughtException(thread, th);
                }
            });
        } catch (Throwable th) {
        }
        recordExits(context);
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static String header(Context context, String str) {
        return "=== " + new Date() + "  Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")  DEMUSIC " + appVersion(context) + "  " + str + "\n";
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static String stack(Throwable th) {
        StringWriter stringWriter = new StringWriter();
        th.printStackTrace(new PrintWriter(stringWriter));
        return stringWriter.toString();
    }

    public static void recordExits(Context context) {
        if (Build.VERSION.SDK_INT < 30) {
            return;
        }
        try {
            ActivityManager activityManager = (ActivityManager) context.getSystemService("activity");
            if (activityManager == null) {
                return;
            }
            SharedPreferences sharedPreferences = context.getSharedPreferences("dm", 0);
            long j = sharedPreferences.getLong("exit_log_ts", 0L);
            List<ApplicationExitInfo> historicalProcessExitReasons = activityManager.getHistoricalProcessExitReasons(context.getPackageName(), 0, 8);
            if (historicalProcessExitReasons == null) {
                return;
            }
            long jMax = j;
            for (ApplicationExitInfo applicationExitInfo : historicalProcessExitReasons) {
                int reason = applicationExitInfo.getReason();
                boolean z = reason == 4 || reason == 5 || reason == 6;
                long timestamp = applicationExitInfo.getTimestamp();
                if (z && timestamp > j) {
                    jMax = Math.max(jMax, timestamp);
                    appendLog(context, "=== " + new Date(timestamp) + "  Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")  DEMUSIC " + appVersion(context) + "  " + reasonName(reason) + "  process=" + applicationExitInfo.getProcessName() + " pss=" + applicationExitInfo.getPss() + "kB\n" + readTrace(applicationExitInfo.getTraceInputStream()) + "\n");
                }
            }
            if (jMax != j) {
                sharedPreferences.edit().putLong("exit_log_ts", jMax).apply();
            }
        } catch (Throwable th) {
        }
    }

    private static String reasonName(int i) {
        if (i == 4) {
            return "Java crash";
        }
        if (i == 5) {
            return "native crash";
        }
        if (i == 6) {
            return "ANR (no response)";
        }
        return "reason " + i;
    }

    private static String readTrace(InputStream in) {
        if (in == null) return "(no trace from system)";
        StringBuilder sb = new StringBuilder();
        try {
            java.io.InputStreamReader r = new java.io.InputStreamReader(in, StandardCharsets.UTF_8);
            char[] buf = new char[8192];
            int n;
            while ((n = r.read(buf)) > 0 && sb.length() < 60000) sb.append(buf, 0, n);
            return sb.toString();
        } catch (Throwable th) {
            return "(trace not readable)";
        } finally {
            try {
                in.close();
            } catch (Throwable ignored) {
            }
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    private static void appendLog(Context context, String str) throws Exception {
        byte[] bytes = str.getBytes(StandardCharsets.UTF_8);
        File dir = context.getExternalFilesDir(null);
        if (dir == null) dir = context.getFilesDir();
        try (FileOutputStream fos = new FileOutputStream(new File(dir, LOG_NAME), true)) {
            fos.write(bytes);
        }
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                Uri uri = findDownload(context);
                if (uri == null) {
                    ContentValues cv = new ContentValues();
                    cv.put("_display_name", LOG_NAME);
                    cv.put("mime_type", "application/octet-stream");
                    cv.put("relative_path", "Download");
                    cv.put("is_pending", 1);
                    uri = context.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                }
                if (uri != null) {
                    OutputStream os = context.getContentResolver().openOutputStream(uri, "wa");
                    if (os != null) {
                        try {
                            os.write(bytes);
                        } finally {
                            os.close();
                        }
                    }
                    ContentValues done = new ContentValues();
                    done.put("is_pending", 0);
                    context.getContentResolver().update(uri, done, null, null);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static Uri findDownload(Context context) {
        android.database.Cursor c = null;
        try {
            c = context.getContentResolver().query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, new String[]{"_id"}, "_display_name = ?", new String[]{LOG_NAME}, null);
            if (c != null && c.moveToFirst()) return ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0));
            return null;
        } catch (Throwable th) {
            return null;
        } finally {
            if (c != null) {
                try {
                    c.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static String appVersion(Context context) {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (Throwable th) {
            return "?";
        }
    }
}
