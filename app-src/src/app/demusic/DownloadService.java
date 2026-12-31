package app.demusic;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.IBinder;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Download queue (up to 3 parallel jobs) with a progress notification.
 * Sources, in order of preference: yt-dlp (maintained extractor) → the audio stream the player itself
 * is playing → public InnerTube clients. Each HTTP download tries the bypass engine first, then direct.
 */
public class DownloadService extends Service {
    static final int KIND_AUDIO = 0;
    static final int KIND_VIDEO = 1;
    static final int KIND_STREAM = 2;
    private static final String ACTION_CANCEL = "demusic.CANCEL";
    private static final String ACTION_CANCEL_ALL = "demusic.CANCEL_ALL";
    private static final String ACTION_ENQUEUE = "demusic.ENQUEUE";
    static final String ACTION_INSTALL = "demusic.INSTALL";
    private static final String CHANNEL = "dm_dl";
    private static final String IT_KEY = "AIzaSyA8eiZmM1FaDVjRy-df2KTyQ_vz_yYM39w";
    private static final int PI_FLAGS = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
    private static final long PROGRESS_INTERVAL_MS = 500;
    private static final int STATE_QUEUED = 0;
    private static final int STATE_RUNNING = 1;
    private static final int STATE_DONE = 2;
    private static final int STATE_ERROR = 3;
    private static final int STATE_CANCELLED = 4;
    private static final int SUMMARY_ID = 77;
    private static final int WORKERS = 3;
    private static final String[] PIPED = {"https://pipedapi.adminforge.de", "https://api.piped.private.coffee", "https://pipedapi.reallyaweso.me", "https://pipedapi.kavin.rocks"};
    private static final String[] INVIDIOUS = {"https://inv.nadeko.net", "https://invidious.nerdvpn.de", "https://yewtu.be", "https://iv.melmac.space"};
    private static final AtomicInteger ACTIVE_TOTAL = new AtomicInteger();
    private static final AtomicInteger NEXT_ID = new AtomicInteger(1);
    private static volatile ServiceInstance current;
    private final ArrayDeque<Job> queue = new ArrayDeque<>();
    private final ArrayList<Job> jobs = new ArrayList<>();
    private final Object lock = new Object();

    interface ServiceInstance {
        void cancel(int id);
    }

    public static class Fmt {
        public final String label;
        public final String sub;
        public final String url;
        public final long bitrate;
        public final String ext;
        public final int kind;

        public Fmt(String label, String sub, String url, long bitrate, String ext, int kind) {
            this.label = label;
            this.sub = sub == null ? "" : sub;
            this.url = url;
            this.bitrate = bitrate;
            this.ext = ext;
            this.kind = kind;
        }

        public Fmt(String label, String url, long bitrate, String ext, int kind) {
            this(label, "", url, bitrate, ext, kind);
        }
    }

    /** Live state of one download, read by the download window (and copied into a report). */
    static final class Status {
        static final int KEEP = 30;
        volatile String line = "в очереди";
        volatile int pct = -1;
        volatile Boolean ok;
        final ArrayList<String> log = new ArrayList<>();
        final ArrayDeque<String> tail = new ArrayDeque<>();
        final long t0 = System.currentTimeMillis();

        /** Last output lines of the download engine (for the report). */
        void engine(String line) {
            if (line == null) return;
            String t = line.trim();
            if (t.isEmpty() || t.length() > 160) return;
            synchronized (tail) {
                tail.addLast(t);
                while (tail.size() > 14) tail.removeFirst();
            }
        }

        void step(String text) {
            line = text;
            synchronized (log) {
                log.add(((System.currentTimeMillis() - t0) / 1000) + " с — " + text);
            }
        }
    }

    private static final java.util.concurrent.ConcurrentHashMap<Integer, Status> STATUSES = new java.util.concurrent.ConcurrentHashMap<>();

    static Status status(int id) {
        return STATUSES.get(id);
    }

    private static Status newStatus(int id) {
        Status st = new Status();
        STATUSES.put(id, st);
        if (STATUSES.size() > Status.KEEP) {
            java.util.ArrayList<Integer> keys = new java.util.ArrayList<>(STATUSES.keySet());
            java.util.Collections.sort(keys);
            for (int i = 0; i < keys.size() - Status.KEEP; i++) STATUSES.remove(keys.get(i));
        }
        return st;
    }

    private static void step(Job job, String text) {
        Status st = job.status;
        if (st == null) st = job.status = newStatus(job.id);
        st.step(text);
    }

    static final class Job {
        final int id;
        volatile String url;
        volatile String name;
        volatile String name2;
        final boolean isUpdate;
        volatile String videoId = "";
        volatile String ext = "";
        volatile int kind = KIND_STREAM;
        volatile int state = STATE_QUEUED;
        volatile boolean cancelled;
        volatile long done;
        volatile long total = -1;
        volatile long startedAt;
        volatile long lastNotify;
        volatile boolean ownNotified;
        volatile String title = "";
        volatile String artist = "";
        volatile File part;
        volatile File part2;
        volatile File result;
        volatile String savedTo;
        volatile String stage = "";      // "" downloading, "convert" encoding to MP3
        volatile Status status;
        volatile String error;
        volatile Thread worker;
        boolean counted;

        Job(int id, String url, String name, boolean isUpdate) {
            this.id = id;
            this.url = url;
            this.name = name;
            this.isUpdate = isUpdate;
        }

        int notifId() {
            return (id % 100000) + 1000;
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ------------------------------------------------------------------ entry points

    public static void download(Context context, String url, String name) {
        download(context, url, name, "", KIND_STREAM);
    }

    public static void download(Context context, String url, String name, String videoId) {
        download(context, url, name, videoId, KIND_STREAM);
    }

    /** @return job id, or -1 */
    public static int download(Context context, String url, String name, String videoId, int kind) {
        return enqueue(context, url, name, false, videoId, kind, "", "");
    }

    /** Same, plus the track's title/artist (used for the file name and the MP3 tags). */
    public static int download(Context context, String url, String name, String videoId, int kind, String title, String artist) {
        return enqueue(context, url, name, false, videoId, kind, title == null ? "" : title, artist == null ? "" : artist);
    }

    public static void enqueueUpdate(Context context, String url, String name) {
        enqueue(context, url, name, true, "", KIND_STREAM, "", "");
    }

    private static int enqueue(Context context, String url, String name, boolean update, String videoId, int kind, String title, String artist) {
        Context app = context.getApplicationContext();
        if (name == null) name = "";
        final int id = NEXT_ID.getAndIncrement();
        final Status st = newStatus(id);
        st.step(update ? "обновление в очереди" : "в очереди");
        if (url == null || (!url.startsWith("http://") && !url.startsWith("https://") && !YtEngine.isYtdlp(url) && !isTrack(url))) {
            st.step("ошибка: некорректная ссылка");
            st.ok = false;
            DlHelper.errorToast(app, name, new Exception("некорректная ссылка"));
            return id;
        }
        try {
            Intent i = new Intent(app, DownloadService.class);
            i.setAction(ACTION_ENQUEUE);
            i.putExtra("id", id);
            i.putExtra("url", url);
            i.putExtra("name", name);
            i.putExtra("update", update);
            i.putExtra("videoId", videoId == null ? "" : videoId);
            i.putExtra("kind", kind);
            i.putExtra("title", title);
            i.putExtra("artist", artist);
            boolean started;
            try {
                if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(i);
                else app.startService(i);
                started = true;
            } catch (Throwable th) {
                try {
                    app.startService(i);
                    started = true;
                } catch (Throwable th2) {
                    started = false;
                }
            }
            if (started) {
                DlHelper.resultToastRunning(app, update ? "обновление " + name : name);
                if (!YtEngine.isYtdlp(url) || Bypass.isAlive()) Bypass.ensureRunning(app);
            } else {
                st.step("ошибка: не удалось запустить сервис загрузки");
                st.ok = false;
                DlHelper.errorToast(app, name, new Exception("не удалось запустить сервис загрузки"));
            }
        } catch (Throwable th) {
            st.step("ошибка запуска: " + DlHelper.text(th));
            st.ok = false;
            DlHelper.errorToast(app, name, th);
        }
        return id;
    }

    public static void cancel(Context context, int id) {
        ServiceInstance s = current;
        if (s != null) {
            try {
                s.cancel(id);
                return;
            } catch (Throwable ignored) {
            }
        }
        try {
            Intent i = new Intent(context.getApplicationContext(), DownloadService.class);
            i.setAction(ACTION_CANCEL);
            i.putExtra("id", id);
            context.startService(i);
        } catch (Throwable ignored) {
        }
    }

    public static boolean needsBypass() {
        return ACTIVE_TOTAL.get() > 0;
    }

    public static int activeCount() {
        return ACTIVE_TOTAL.get();
    }

    // ------------------------------------------------------------------ service lifecycle

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        synchronized (lock) {
            if (current == null) {
                final DownloadService svc = this;
                current = svc::cancelJob;
            }
        }
        if (intent == null || action == null) {
            if (jobs.isEmpty()) stopCleanly();
            return START_NOT_STICKY;
        }
        switch (action) {
            case ACTION_INSTALL: {
                String path = intent.getStringExtra("path");
                if (path != null) AppUpdate.install(this, new File(path));
                if (jobs.isEmpty()) stopCleanly();
                return START_NOT_STICKY;
            }
            case ACTION_CANCEL_ALL: {
                int[] ids;
                synchronized (lock) {
                    ids = new int[jobs.size()];
                    for (int i = 0; i < ids.length; i++) ids[i] = jobs.get(i).id;
                }
                for (int id : ids) cancelJob(id);
                return START_NOT_STICKY;
            }
            case ACTION_CANCEL:
                cancelJob(intent.getIntExtra("id", -1));
                return START_NOT_STICKY;
            case ACTION_ENQUEUE:
                break;
            default:
                if (jobs.isEmpty()) stopCleanly();
                return START_NOT_STICKY;
        }
        int wantedId = intent.getIntExtra("id", -1);
        Job job = new Job(wantedId >= 0 ? wantedId : NEXT_ID.getAndIncrement(), intent.getStringExtra("url"), intent.getStringExtra("name"), intent.getBooleanExtra("update", false));
        job.status = STATUSES.containsKey(job.id) ? STATUSES.get(job.id) : newStatus(job.id);
        step(job, "запуск");
        job.videoId = intent.getStringExtra("videoId");
        if (job.videoId == null) job.videoId = "";
        job.kind = intent.getIntExtra("kind", KIND_STREAM);
        job.title = intent.getStringExtra("title");
        if (job.title == null) job.title = "";
        job.artist = intent.getStringExtra("artist");
        if (job.artist == null) job.artist = "";
        if (job.videoId.isEmpty() && job.url != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("[?&]id=([A-Za-z0-9_-]{11})").matcher(job.url);
            if (m.find()) job.videoId = m.group(1);
        }
        int dot = job.name == null ? -1 : job.name.lastIndexOf('.');
        if (dot >= 0 && dot < job.name.length() - 1) job.ext = job.name.substring(dot + 1).toLowerCase(Locale.US);
        synchronized (lock) {
            jobs.add(job);
            queue.add(job);
        }
        job.counted = true;
        ACTIVE_TOTAL.incrementAndGet();
        goForeground(buildSummary("Скачивание", summaryText(), 0, 0, true));
        startWorkers();
        Bypass.onHolderStateChanged();
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        synchronized (lock) {
            current = null;
        }
        super.onDestroy();
    }

    private void goForeground(Notification n) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                try {
                    startForeground(SUMMARY_ID, n, 1 /* FOREGROUND_SERVICE_TYPE_DATA_SYNC */);
                } catch (Throwable th) {
                    startForeground(SUMMARY_ID, n);
                }
            } else {
                startForeground(SUMMARY_ID, n);
            }
        } catch (Throwable th) {
            DlHelper.noteError(th);
            try {
                NotificationManager nm = nm();
                if (nm != null) nm.notify(SUMMARY_ID, n);
            } catch (Throwable ignored) {
            }
        }
    }

    private int runningCountLocked() {
        int c = 0;
        for (Job j : jobs) if (j.state == STATE_RUNNING) c++;
        return c;
    }

    private int pendingCountLocked() {
        int c = 0;
        for (Job j : jobs) if (j.state == STATE_QUEUED || j.state == STATE_RUNNING) c++;
        return c;
    }

    private int pendingCount() {
        synchronized (lock) {
            return pendingCountLocked();
        }
    }

    private void startWorkers() {
        synchronized (lock) {
            while (runningCountLocked() < WORKERS && !queue.isEmpty()) {
                final Job job = queue.poll();
                if (job == null || job.cancelled) continue;
                job.state = STATE_RUNNING;
                job.startedAt = System.currentTimeMillis();
                Thread t = new Thread(() -> runJob(job), "dm-dl-" + job.id);
                job.worker = t;
                t.setPriority(Thread.NORM_PRIORITY - 1);
                t.start();
            }
        }
    }

    private void runJob(Job job) {
        int outcome;
        try {
            if (job.isUpdate) outcome = downloadUpdate(job);
            else if (YtEngine.isYtdlp(job.url)) outcome = downloadViaYtdlp(job);
            else if (isTrack(job.url)) outcome = downloadTrack(job);
            else outcome = downloadStream(job);
        } catch (Throwable th) {
            DlHelper.noteError(th);
            job.error = DlHelper.text(th);
            outcome = STATE_ERROR;
        }
        if (job.cancelled) outcome = STATE_CANCELLED;
        if (job.status != null) {
            if (outcome == STATE_DONE) {
                job.status.ok = true;
                job.status.step("готово: " + (job.name2 != null ? job.name2 : job.name) + (job.savedTo == null ? "" : " → " + job.savedTo));
            } else if (outcome == STATE_CANCELLED) {
                job.status.ok = false;
                job.status.step("отменено");
            } else {
                job.status.ok = false;
                String e = job.error == null ? DlHelper.lastErrorText() : job.error;
                job.status.step("ошибка: " + (e == null || e.isEmpty() ? "неизвестная" : e));
            }
        }
        boolean idle;
        synchronized (lock) {
            job.state = outcome;
            queue.remove(job);
            if (outcome == STATE_DONE || outcome == STATE_ERROR) jobs.remove(job);
            idle = pendingCountLocked() == 0;
            release(job);
        }
        if (outcome == STATE_CANCELLED) {
            try {
                nm().cancel(job.notifId());
            } catch (Throwable ignored) {
            }
        } else {
            notifyFinal(job, outcome);
            DlHelper.resultToast(this, job.name2 != null ? job.name2 : job.name, outcome == STATE_DONE ? 1 : 2);
        }
        if (idle) stopCleanly();
        else updateSummary(true);
        if (outcome == STATE_DONE && job.isUpdate && job.result != null) AppUpdate.install(this, job.result);
        startWorkers();
        Bypass.onHolderStateChanged();
    }

    private void cancelJob(int id) {
        if (id < 0) return;
        Job job;
        synchronized (lock) {
            job = null;
            for (Job j : jobs) {
                if (j.id == id) {
                    job = j;
                    break;
                }
            }
            if (job == null) return;
            job.cancelled = true;
            job.state = STATE_CANCELLED;
            if (job.status != null) {
                job.status.ok = false;
                job.status.step("отменено");
            }
            jobs.remove(job);
            queue.remove(job);
            release(job);
            if (YtEngine.isYtdlp(job.url)) YtEngine.cancel(String.valueOf(job.id));
            Thread t = job.worker;
            if (t != null) {
                try {
                    t.interrupt();
                } catch (Throwable ignored) {
                }
            }
            File part = job.part;
            if (part != null) {
                try {
                    //noinspection ResultOfMethodCallIgnored
                    part.delete();
                } catch (Throwable ignored) {
                }
            }
            File part2 = job.part2;
            if (part2 != null) {
                try {
                    //noinspection ResultOfMethodCallIgnored
                    part2.delete();
                } catch (Throwable ignored) {
                }
            }
            try {
                nm().cancel(job.notifId());
            } catch (Throwable ignored) {
            }
            DlHelper.infoToast(this, "Отменено: " + job.name);
            if (pendingCountLocked() == 0) stopCleanly();
            else updateSummary(true);
            Bypass.onHolderStateChanged();
        }
    }

    private void release(Job job) {
        if (job.counted) {
            job.counted = false;
            ACTIVE_TOTAL.decrementAndGet();
        }
    }

    private NotificationManager nm() {
        return (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
    }

    private void stopCleanly() {
        synchronized (lock) {
            if (pendingCountLocked() > 0) return;
            try {
                stopForeground(true);
            } catch (Throwable ignored) {
            }
            try {
                nm().cancel(SUMMARY_ID);
            } catch (Throwable ignored) {
            }
            current = null;
            try {
                stopSelf();
            } catch (Throwable ignored) {
            }
        }
    }

    // ------------------------------------------------------------------ download strategies

    /** App update APK: plain HTTP with resume. */
    private int downloadUpdate(Job job) {
        File dir = new File(getCacheDir(), AppUpdate.UPDATES_DIR);
        if (!dir.exists()) dir.mkdirs();
        File part = new File(dir, "download." + job.id + ".part");
        job.part = part;
        try {
            boolean complete = DmNet.download(job.url, part, null, () -> job.cancelled, (done, total) -> {
                job.done = done;
                job.total = total;
                notifyProgress(job);
            }, 6);
            if (!complete || job.cancelled) {
                part.delete();
                return STATE_CANCELLED;
            }
            File target = new File(dir, sanitizeFile(job.name));
            if (target.exists() && !target.delete()) target = new File(dir, job.id + "_" + sanitizeFile(job.name));
            if (!part.renameTo(target)) {
                try (FileOutputStream fos = new FileOutputStream(target)) {
                    DmNet.copy(part, fos);
                }
                part.delete();
            }
            job.result = target;
            job.error = null;
            return STATE_DONE;
        } catch (Throwable th) {
            DlHelper.noteError(th);
            job.error = DlHelper.text(th);
            part.delete();
            return STATE_ERROR;
        }
    }

    private void ytdlpProgress(Job job, Float fraction, String line) {
        if (job.cancelled) return;
        try {
            if (job.status != null) job.status.engine(line);
            long totalBytes = YtEngine.parseTotalBytes(line);
            if (totalBytes > 0 && fraction != null && fraction >= 0f && fraction <= 1f) {
                job.total = totalBytes;
                job.done = (long) (totalBytes * fraction);
                if (job.status != null) job.status.line = "Скачано " + human(job.done) + " из " + human(totalBytes);
            }
            notifyProgress(job);
        } catch (Throwable ignored) {
        }
    }

    /**
     * yt-dlp. The owner's recipe (best audio m4a) goes directly first, exactly like the script that works for
     * them, and only then through the bypass engine; other specs use the engine first.
     */
    private int downloadViaYtdlp(Job job) {
        String jid = String.valueOf(job.id);
        File file = null;
        boolean best = (YtEngine.SCHEME + YtEngine.BEST).equals(job.url);
        boolean directFirst = best;
        try {
            step(job, best ? "Запускаем движок yt-dlp (первый запуск — до минуты)…" : "Запускаем yt-dlp…");
            step(job, directFirst ? "Качаем звук напрямую…" : "Качаем через обход блокировок…");
            try {
                file = YtEngine.download(this, jid, job.videoId, job.url, (fraction, eta, line) -> ytdlpProgress(job, fraction, line), directFirst);
            } catch (Throwable first) {
                DlHelper.noteError(first);
                step(job, "Не вышло (" + DlHelper.text(first) + ") — пробуем " + (directFirst ? "через обход блокировок" : "напрямую"));
                if (job.cancelled) return STATE_CANCELLED;
                file = YtEngine.download(this, jid, job.videoId, job.url, (fraction, eta, line) -> ytdlpProgress(job, fraction, line), !directFirst);
            }
            job.part = file;
            step(job, "Файл получен (" + human(file.length()) + ")");
            String ext = file.getName().contains(".") ? file.getName().substring(file.getName().lastIndexOf('.') + 1) : "";
            if (best) {
                // yt-dlp named it "<artist or uploader> - <title>.<ext>"
                String base = file.getName();
                int dot = base.lastIndexOf('.');
                job.name2 = sanitizeFile(dot > 0 ? base.substring(0, dot) : base) + "." + (ext.isEmpty() ? "m4a" : ext);
                job.artist = "";
                job.title = job.name2;
            } else if (!ext.isEmpty()) {
                String base = job.name2 != null ? job.name2 : job.name;
                int dot = base.lastIndexOf('.');
                job.name2 = (dot > 0 ? base.substring(0, dot) : base) + "." + ext;
            }
            if (job.cancelled) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
                return STATE_CANCELLED;
            }
            step(job, "Сохраняем " + job.name2 + "…");
            int saved = saveFile(job.name2 != null ? job.name2 : job.name, file);
            //noinspection ResultOfMethodCallIgnored
            file.delete();
            if (saved == 1 || saved == 3) {
                job.savedTo = saved == 1 ? "Музыка/DEMUSIC+" : "Android/data/app.demusic/files/Music/DEMUSIC+";
                step(job, "Сохранено в " + job.savedTo);
                job.error = null;
                return STATE_DONE;
            }
            job.error = DlHelper.lastErrorText();
            step(job, "Сохранить не удалось: " + job.error);
            return STATE_ERROR;
        } catch (Throwable th) {
            DlHelper.noteError(th);
            job.error = DlHelper.text(th);
            step(job, "ошибка: " + DlHelper.text(th));
            if (file != null) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
            YtEngine.cancel(jid);
            return job.cancelled ? STATE_CANCELLED : STATE_ERROR;
        }
    }

    /** A stream URL (from the player or an API): HTTP download, re-resolving the URL once if it expired. */
    private int downloadStream(Job job) {
        File dir = new File(getCacheDir(), "dl");
        if (!dir.exists()) dir.mkdirs();
        File part = new File(dir, sanitizeFile(job.name) + "." + job.id + ".part");
        job.part = part;
        try {
            boolean complete;
            try {
                complete = DmNet.download(job.url, part, streamHeaders(), () -> job.cancelled, (done, total) -> {
                    job.done = done;
                    job.total = total;
                    notifyProgress(job);
                }, 5);
            } catch (DmNet.HttpException e) {
                if ((e.code == 403 || e.code == 404 || e.code == 410) && !job.cancelled) {
                    String fresh = resolveFresh(job);
                    if (fresh != null) {
                        job.error = null;
                        job.url = fresh;
                        //noinspection ResultOfMethodCallIgnored
                        part.delete();
                        job.total = -1;
                        job.done = 0;
                        complete = DmNet.download(job.url, part, streamHeaders(), () -> job.cancelled, (done, total) -> {
                            job.done = done;
                            job.total = total;
                            notifyProgress(job);
                        }, 5);
                    } else {
                        job.error = "сервер отклонил ссылку (HTTP " + e.code + ") — попробуйте ещё раз";
                        return STATE_ERROR;
                    }
                } else {
                    job.error = "HTTP " + e.code;
                    return STATE_ERROR;
                }
            }
            if (!complete || job.cancelled) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
                return STATE_CANCELLED;
            }
            int saved = saveFile(job.name2 != null ? job.name2 : job.name, part);
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            job.error = saved == 1 ? null : DlHelper.lastErrorText();
            return saved == 1 ? STATE_DONE : STATE_ERROR;
        } catch (Throwable th) {
            DlHelper.noteError(th);
            job.error = DlHelper.text(th);
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            return STATE_ERROR;
        }
    }

    private static java.util.Map<String, String> streamHeaders() {
        java.util.Map<String, String> h = new java.util.LinkedHashMap<>();
        h.put("Referer", "https://www.youtube.com/");
        return h;
    }

    private String resolveFresh(Job job) {
        if (job.videoId.isEmpty()) return null;
        try {
            List<Fmt> formats = getFormats(job.videoId, true);
            Fmt same = null;
            Fmt any = null;
            for (Fmt f : formats) {
                if (f.url == null || f.url.isEmpty() || f.url.equals(job.url)) continue;
                if (f.ext.equalsIgnoreCase(job.ext) && same == null) same = f;
                if (any == null) any = f;
            }
            Fmt pick = same != null ? same : any;
            if (pick == null) return null;
            String base = job.name2 != null ? job.name2 : job.name;
            int dot = base.lastIndexOf('.');
            job.name2 = (dot > 0 ? base.substring(0, dot) : base) + "." + pick.ext;
            job.ext = pick.ext;
            return pick.url;
        } catch (Throwable th) {
            DlHelper.noteError(th);
            return null;
        }
    }

    // ------------------------------------------------------------------ YoutubeToMP3-style track download (no yt-dlp)

    static boolean isTrack(String url) {
        return url != null && url.startsWith("track:");
    }

    /** "track:<videoId>:<mp3|m4a>" -> {videoId, format} */
    static String[] trackParts(String url) {
        String[] p = url.substring(6).split(":");
        String vid = p.length > 0 ? p[0] : "";
        String fmt = p.length > 1 ? p[1] : "mp3";
        return new String[]{vid, fmt};
    }

    static volatile AudioSource lastPage;

    // ---- page-side download: the bytes arrive from the WebView through the bridge (same path as playback)

    static final class PageDl {
        final File part;
        volatile boolean done;
        volatile boolean ok;
        volatile String err = "";
        volatile long total = -1;
        volatile long bytes;
        volatile Runnable onChunk;

        PageDl(File part) {
            this.part = part;
        }
    }

    private static final java.util.concurrent.ConcurrentHashMap<Integer, PageDl> PAGE_DLS = new java.util.concurrent.ConcurrentHashMap<>();

    static PageDl pageDl(int id, File part) {
        PageDl d = new PageDl(part);
        PAGE_DLS.put(id, d);
        return d;
    }

    static void pageStart(int id, long len) {
        PageDl d = PAGE_DLS.get(id);
        if (d != null) d.total = len;
    }

    static void pageChunk(int id, int idx, byte[] b) {
        PageDl d = PAGE_DLS.get(id);
        if (d == null || b == null) return;
        synchronized (d) {
            if (d.done) return;
            try (FileOutputStream fos = new FileOutputStream(d.part, true)) {
                fos.write(b);
            } catch (IOException e) {
                d.ok = false;
                d.err = "не удалось записать файл: " + e.getMessage();
                d.done = true;
                return;
            }
            d.bytes += b.length;
            Runnable r = d.onChunk;
            if (r != null) r.run();
        }
    }

    static void pageDone(int id, boolean ok, String err) {
        PageDl d = PAGE_DLS.get(id);
        if (d != null) {
            d.ok = ok;
            d.err = err == null ? "" : err;
            d.done = true;
        }
    }

    /** Downloads {@code url} inside the page; blocks until the page reports completion. */
    private boolean pageFetch(Job job, String url) throws Exception {
        File part = job.part;
        //noinspection ResultOfMethodCallIgnored
        part.delete();
        final PageDl d = pageDl(job.id, part);
        d.onChunk = () -> {
            job.done = d.bytes;
            job.total = d.total;
            notifyProgress(job);
        };
        try {
            MainActivity.pageFetchStart(job.id, url);
            return pageWait(job, d, part);
        } finally {
            PAGE_DLS.remove(job.id);
        }
    }

    /** Hands the sound the player has already played (recorded by the page) to the job; no network needed. */
    private boolean pageRecord(Job job, String vid) throws Exception {
        File part = job.part;
        //noinspection ResultOfMethodCallIgnored
        part.delete();
        final PageDl d = pageDl(job.id, part);
        d.onChunk = () -> {
            job.done = d.bytes;
            job.total = d.total;
            notifyProgress(job);
        };
        try {
            MainActivity.pageRecSend(job.id, vid);
            return pageWait(job, d, part);
        } finally {
            PAGE_DLS.remove(job.id);
        }
    }

    private boolean pageWait(Job job, PageDl d, File part) throws Exception {
        {
            long deadline = System.currentTimeMillis() + 20 * 60 * 1000L;
            while (!d.done) {
                if (job.cancelled) return false;
                if (System.currentTimeMillis() > deadline) {
                    job.error = "страница слишком долго отдаёт файл";
                    return false;
                }
                Thread.sleep(120L);
            }
            if (!d.ok) throw new IOException(d.err);
            return part.length() > 1000;
        }
    }

    // ---- where the audio streams come from

    /** Audio streams of a video known to the page (player / captured / site API) — the same ones playback uses. */
    static final class AudioSource {
        final List<YtDirect.Stream> audio = new ArrayList<>();
        String captured = "";
        String title = "";
        String artist = "";
        boolean page;
        String videoId = "";
    }

    private static AudioSource pageSource(String vid, boolean currentOnly) {
        if (vid == null || vid.isEmpty()) return null;
        org.json.JSONObject o = null;
        try {
            o = MainActivity.pageStreamsInfo(vid, 2500L);
            boolean empty = o == null || (o.optJSONArray("audio") == null && o.optString("captured", "").isEmpty());
            if (empty && !currentOnly) o = MainActivity.pageResolve(vid, 12000L);
        } catch (Throwable th) {
            DlHelper.noteError(th);
        }
        if (o == null) return null;
        AudioSource src = new AudioSource();
        src.page = true;
        src.title = o.optString("title", "");
        src.artist = o.optString("artist", "");
        src.captured = o.optString("captured", "");
        JSONArray arr = o.optJSONArray("audio");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject f = arr.optJSONObject(i);
                if (f == null) continue;
                String url = f.optString("url", "");
                if (url.isEmpty()) continue;
                boolean aac = f.optString("mime", "").contains("mp4");
                src.audio.add(new YtDirect.Stream(f.optInt("itag", 0), url, aac ? "m4a" : "webm", f.optLong("bitrate", 0L), f.optLong("len", 0L)));
            }
        }
        return src;
    }

    /** Page (current video) -> site API from the page -> native InnerTube clients. */
    private static AudioSource acquire(String vid, boolean allowPage) throws Exception {
        AudioSource src = allowPage ? pageSource(vid, false) : null;
        if (src != null && (!src.audio.isEmpty() || !src.captured.isEmpty())) return src;
        YtDirect.Info info = YtDirect.resolve(vid, true);
        AudioSource n = new AudioSource();
        n.audio.addAll(info.audio);
        n.title = info.title;
        n.artist = info.author;
        return n;
    }

    private static YtDirect.Stream pick(AudioSource src, boolean mp3) {
        YtDirect.Stream bestAac = null, bestAny = null, captured = null;
        for (YtDirect.Stream s : src.audio) {
            if (s.itag == 0) captured = s;
            else if (s.aac()) { if (bestAac == null || s.bitrate > bestAac.bitrate) bestAac = s; }
            else if (bestAny == null || s.bitrate > bestAny.bitrate) bestAny = s;
        }
        if (captured == null && !src.captured.isEmpty()) captured = new YtDirect.Stream(0, src.captured, src.captured.contains("mime=audio%2Fmp4") ? "m4a" : "webm", 0L, 0L);
        if (mp3) return bestAac != null ? bestAac : bestAny != null ? bestAny : captured;
        if (bestAac != null) return bestAac;
        return captured != null && captured.aac() ? captured : null;
    }

    private static String describe(Throwable th) {
        return th == null ? "" : th.getMessage() == null ? th.toString() : th.getMessage();
    }

    /**
     * Downloads the song's sound and makes an MP3 (or keeps AAC as M4A). Ways, in order:
     * 1. the sound the player has already played — recorded by the page, no request to YouTube at all;
     * 2. the stream URL the page knows, fetched inside the page (the same channel as playback);
     * 3. the InnerTube clients of the app (YoutubeExplode recipe), fetched by the app's HTTP client;
     * 4. yt-dlp. If MP3 encoding fails, the original sound is saved instead of nothing.
     */
    private int downloadTrack(Job job) {
        String[] tp = trackParts(job.url);
        String vid = tp[0];
        boolean mp3 = !"m4a".equals(tp[1]);
        File dir = new File(getCacheDir(), "dl");
        if (!dir.exists()) dir.mkdirs();
        File part = new File(dir, "track." + job.id + ".part");
        job.part = part;
        File out = new File(dir, "track." + job.id + (mp3 ? ".mp3" : ".m4a"));
        job.part2 = out;
        try {
            String lastErr = "";
            boolean complete = false;
            String rawExt = "";
            // 1. the recording of the player
            try {
                step(job, "Ищем запись звука в плеере…");
                org.json.JSONObject rec = MainActivity.pageRecInfo(vid);
                if (rec != null && rec.optLong("bytes", 0) > 150000 && rec.optBoolean("same", true) && rec.optDouble("start0", 1e9) <= 1.5) {
                    long bytes = rec.optLong("bytes", 0);
                    double dur = rec.optDouble("dur", 0), end = rec.optDouble("end", 0);
                    if (dur > 0 && end < dur - 1.5 && !(job.title == null || job.title.isEmpty())) {
                        step(job, "Плеер ещё буферизует песню (" + human(bytes) + ") — ждём");
                        long until = System.currentTimeMillis() + 45000L;
                        while (System.currentTimeMillis() < until && !job.cancelled) {
                            Thread.sleep(2500L);
                            org.json.JSONObject again = MainActivity.pageRecInfo(vid);
                            if (again == null) break;
                            bytes = again.optLong("bytes", 0);
                            end = again.optDouble("end", 0);
                            if (end >= again.optDouble("dur", 0) - 1.5) break;
                        }
                    }
                    step(job, "Забираем записанный звук из плеера (" + human(bytes) + ")…");
                    String mime = rec.optString("mime", "");
                    rawExt = mime.contains("webm") ? "webm" : mime.startsWith("video/") ? "mp4" : "m4a";
                    complete = pageRecord(job, vid);
                    if (complete) step(job, "Запись получена (" + human(part.length()) + ")");
                    else lastErr = job.error == null ? "страница не отдала запись" : job.error;
                } else {
                    step(job, rec == null ? "Записи в плеере нет — ищем ссылку на звук" : "Запись неполная (" + human(rec.optLong("bytes", 0)) + ") — ищем ссылку на звук");
                }
            } catch (Throwable th) {
                DlHelper.noteError(th);
                lastErr = "запись: " + describe(th);
                step(job, "Запись не удалась: " + describe(th));
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }
            // 2-4. stream URLs
            YtDirect.Stream stream = null;
            if (!complete) {
                rawExt = "";
                for (int attempt = 1; !complete && attempt <= 3; attempt++) {
                    if (job.cancelled) return STATE_CANCELLED;
                    AudioSource src = null;
                    try {
                        if (attempt == 1 && lastPage != null && vid.equals(lastPage.videoId)) {
                            src = lastPage;
                        } else {
                            src = acquire(vid, true);
                        }
                    } catch (Throwable th) {
                        DlHelper.noteError(th);
                        lastErr = describe(th);
                    }
                    if (src == null) {
                        try {
                            src = acquire(vid, false);
                        } catch (Throwable th) {
                            DlHelper.noteError(th);
                            lastErr = describe(th);
                            if (th instanceof YtDirect.Unplayable) {
                                step(job, "YouTube не отдаёт эту песню: " + describe(th));
                            }
                        }
                    }
                    if (src == null) continue;
                    stream = pick(src, mp3);
                    if (stream == null) {
                        if (!mp3) {
                            step(job, "У этой песни нет звука в формате AAC — скачайте MP3");
                            job.error = "У этой песни нет звука в формате AAC — скачайте MP3";
                            return STATE_ERROR;
                        }
                        lastErr = "нет звукового потока";
                        continue;
                    }
                    if ((job.title == null || job.title.isEmpty()) && !src.title.isEmpty()) job.title = src.title;
                    if ((job.artist == null || job.artist.isEmpty()) && !src.artist.isEmpty()) job.artist = src.artist;
                    rawExt = stream.aac() ? "m4a" : "webm";
                    boolean viaPageFirst = src.page;
                    for (int route = 0; route < 2 && !complete; route++) {
                        boolean usePage = viaPageFirst ? route == 0 : route == 1;
                        if (job.cancelled) return STATE_CANCELLED;
                        try {
                            if (usePage) {
                                step(job, "Качаем звук через страницу (попытка " + attempt + ")…");
                                complete = pageFetch(job, stream.url);
                                if (!complete) lastErr = job.error == null ? "страница не отдала файл" : job.error;
                            } else {
                                step(job, "Качаем звук приложением (попытка " + attempt + ")…");
                                final long expected = stream.contentLength > 0 ? stream.contentLength : -1L;
                                complete = DmNet.download(stream.url, part, YtDirect.streamHeaders(), () -> job.cancelled, (done, total) -> {
                                    job.done = done;
                                    job.total = total > 0 ? total : expected;
                                    notifyProgress(job);
                                }, 4);
                            }
                        } catch (DmNet.HttpException e) {
                            DlHelper.noteError(e);
                            lastErr = "HTTP " + e.code;
                            step(job, "Сервер отказал: HTTP " + e.code);
                            //noinspection ResultOfMethodCallIgnored
                            part.delete();
                            job.done = 0;
                            job.total = -1;
                        } catch (Exception e) {
                            DlHelper.noteError(e);
                            lastErr = describe(e);
                            step(job, "Не вышло: " + describe(e));
                            //noinspection ResultOfMethodCallIgnored
                            part.delete();
                            job.done = 0;
                            job.total = -1;
                        }
                    }
                }
            }
            if (!complete || job.cancelled) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
                if (!job.cancelled) step(job, "Звук получить не удалось: " + lastErr);
                job.error = job.cancelled ? null : "Не удалось скачать звук: " + lastErr;
                return job.cancelled ? STATE_CANCELLED : STATE_ERROR;
            }
            if ((job.title == null || job.title.isEmpty()) && lastPage != null && vid.equals(lastPage.videoId)) job.title = lastPage.title;
            if ((job.artist == null || job.artist.isEmpty()) && lastPage != null && vid.equals(lastPage.videoId)) job.artist = lastPage.artist;
            job.name2 = fileName(job.artist, job.title, vid, mp3 ? "mp3" : (rawExt.isEmpty() ? "m4a" : rawExt));
            // MP3 with tags; if the encoder fails, keep the original sound instead of nothing
            job.error = null;
            File result = out;
            boolean raw = !mp3;
            if (mp3) {
                job.stage = "convert";
                job.startedAt = System.currentTimeMillis();
                job.total = part.length() * 1000L;
                step(job, "Кодируем MP3 (" + human(part.length()) + " звука)…");
                byte[] cover = null;
                try {
                    cover = coverBytes(vid);
                } catch (Throwable th) {
                    DlHelper.noteError(th);
                }
                notifyProgress(job);
                try {
                    AudioConvert.toMp3(part, out, job.title, job.artist, cover, 192, fraction -> {
                        job.done = (long) (fraction * job.total);
                        notifyProgress(job);
                    }, () -> job.cancelled);
                    step(job, "MP3 готов");
                } catch (Throwable th) {
                    DlHelper.noteError(th);
                    if (job.cancelled) return STATE_CANCELLED;
                    //noinspection ResultOfMethodCallIgnored
                    out.delete();
                    raw = true;
                    step(job, "Кодирование MP3 не удалось (" + describe(th) + ") — сохраняем оригинальный звук");
                }
            } else {
                AudioConvert.copy(part, out);
            }
            if (raw) {
                String ext = rawExt.isEmpty() ? "m4a" : rawExt;
                File rawOut = new File(dir, "track." + job.id + "." + ext);
                if (!part.renameTo(rawOut)) AudioConvert.copy(part, rawOut);
                result = rawOut;
                int dot = job.name2.lastIndexOf('.');
                job.name2 = (dot > 0 ? job.name2.substring(0, dot) : job.name2) + "." + ext;
            }
            if (job.cancelled) {
                //noinspection ResultOfMethodCallIgnored
                result.delete();
                return STATE_CANCELLED;
            }
            job.stage = "";
            job.done = job.total;
            step(job, "Сохраняем " + job.name2 + "…");
            int saved = saveFile(job.name2, result);
            //noinspection ResultOfMethodCallIgnored
            result.delete();
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            job.part = null;
            job.part2 = null;
            job.result = null;
            if (saved == 1 || saved == 3) {
                job.error = null;
                job.savedTo = saved == 1 ? "Музыка/DEMUSIC+" : "Android/data/app.demusic/files/Music/DEMUSIC+";
                step(job, "Сохранено в " + job.savedTo);
                return STATE_DONE;
            }
            String e = DlHelper.lastErrorText();
            job.error = (e == null || e.isEmpty() ? "не удалось сохранить файл" : e);
            step(job, "Сохранить не удалось: " + job.error);
            return STATE_ERROR;
        } catch (Throwable th) {
            DlHelper.noteError(th);
            job.error = DlHelper.text(th);
            step(job, "ошибка: " + DlHelper.text(th));
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            //noinspection ResultOfMethodCallIgnored
            out.delete();
            return job.cancelled ? STATE_CANCELLED : STATE_ERROR;
        } finally {
            job.stage = "";
        }
    }

    private static byte[] coverBytes(String vid) {
        if (vid == null || vid.isEmpty()) return null;
        String[] urls = {YtDirect.coverUrl(vid), YtDirect.coverFallbackUrl(vid)};
        for (String u : urls) {
            if (u == null || u.isEmpty()) continue;
            try {
                byte[] b = DmNet.getBytes(u, null, 8 * 1024 * 1024);
                if (b != null && b.length > 200) return b;
            } catch (Throwable th) {
                DlHelper.noteError(th);
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ format discovery

    /** The two choices that need no lookup: shown at once. */
    public static List<Fmt> quickFormats(String videoId) {
        ArrayList<Fmt> out = new ArrayList<>();
        if (videoId == null || videoId.length() < 6) return out;
        // the recipe the owner confirmed working: yt-dlp, bestaudio m4a, no conversion
        out.add(new Fmt("Скачать песню", "Лучший звук в M4A · проверенный способ", SCHEME_BEST, 0, "m4a", KIND_AUDIO));
        // the sound the player already played, as MP3 with tags
        out.add(new Fmt("Скачать в MP3", "192 кбит/с · с обложкой и названием", "track:" + videoId + ":mp3", 192000L, "mp3", KIND_AUDIO));
        return out;
    }

    /** Further choices that need a lookup (the page, the InnerTube clients) — may take a few seconds. */
    public static List<Fmt> extraFormats(String videoId) {
        ArrayList<Fmt> out = new ArrayList<>();
        if (videoId == null || videoId.length() < 6) return out;
        AudioSource page = null;
        try {
            page = pageSource(videoId, false);
        } catch (Throwable th) {
            DlHelper.noteError(th);
        }
        if (page == null || (page.audio.isEmpty() && page.captured.isEmpty())) page = null;
        YtDirect.Info info = null;
        if (page == null) {
            try {
                info = YtDirect.resolve(videoId, true);
            } catch (Throwable th) {
                DlHelper.noteError(th);
            }
        }
        AudioSource src = page;
        if (src == null && info != null && !info.audio.isEmpty()) {
            src = new AudioSource();
            src.audio.addAll(info.audio);
            src.title = info.title;
            src.artist = info.author;
        }
        if (src != null) {
            src.videoId = videoId;
            lastPage = src;
            YtDirect.Stream aac = pick(src, false);
            if (aac != null) {
                out.add(new Fmt("M4A без перекодирования", "Оригинальный звук AAC" + (aac.bitrate > 0 ? ", " + ((aac.bitrate + 500) / 1000) + " кбит/с" : ""),
                        "track:" + videoId + ":m4a", aac.bitrate, "m4a", KIND_AUDIO));
            }
        }
        return out;
    }

    public static List<Fmt> getFormats(String videoId) {
        ArrayList<Fmt> out = new ArrayList<>(quickFormats(videoId));
        out.addAll(extraFormats(videoId));
        return out;
    }

    static final String SCHEME_BEST = YtEngine.SCHEME + YtEngine.BEST;

    /** Fallbacks when the direct clients are refused: player stream, InnerTube clients, Piped, Invidious. */
    static List<Fmt> getFormats(String videoId, boolean skipPlayerStream) {
        ArrayList<Fmt> out = new ArrayList<>();
        if (videoId == null || videoId.length() < 6) return out;
        if (!skipPlayerStream) {
            try {
                String s = MainActivity.dmStreamFor(videoId);
                if (s != null && s.startsWith("http")) {
                    out.add(new Fmt("Аудио из плеера (тот же поток, что играет сейчас)", s, 0, s.contains("mime=audio%2Fwebm") ? "webm" : "m4a", KIND_STREAM));
                }
            } catch (Throwable ignored) {
            }
        }
        if (out.isEmpty()) {
            try {
                out.addAll(innerTube(videoId, "ANDROID_VR", "1.60.19", "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip", 32, "Quest 3"));
            } catch (Throwable ignored) {
            }
        }
        if (out.isEmpty()) {
            try {
                out.addAll(innerTube(videoId, "ANDROID", "20.10.38", "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip", 34, null));
            } catch (Throwable ignored) {
            }
        }
        if (out.isEmpty()) {
            for (String host : PIPED) {
                try {
                    out.addAll(pipedAudio(host, videoId));
                    if (!out.isEmpty()) break;
                } catch (Throwable ignored) {
                }
            }
        }
        if (out.isEmpty()) {
            for (String host : INVIDIOUS) {
                try {
                    out.addAll(invidiousAudio(host, videoId));
                    if (!out.isEmpty()) break;
                } catch (Throwable ignored) {
                }
            }
        }
        out.sort((a, b) -> Long.compare(b.bitrate, a.bitrate));
        return out;
    }

    private static List<Fmt> innerTube(String videoId, String clientName, String clientVersion, String ua, int sdk, String model) throws Exception {
        ArrayList<Fmt> out = new ArrayList<>();
        JSONObject client = new JSONObject();
        client.put("clientName", clientName);
        client.put("clientVersion", clientVersion);
        client.put("androidSdkVersion", sdk);
        client.put("hl", "ru");
        if (model != null) client.put("deviceModel", model);
        JSONObject body = new JSONObject();
        body.put("context", new JSONObject().put("client", client));
        body.put("videoId", videoId);
        body.put("contentCheckOk", true);
        body.put("racyCheckOk", true);
        java.util.Map<String, String> headers = new java.util.LinkedHashMap<>();
        headers.put("User-Agent", ua);
        headers.put("X-YouTube-Client-Name", clientName.equals("ANDROID_VR") ? "28" : "3");
        headers.put("X-YouTube-Client-Version", clientVersion);
        byte[] resp = DmNet.postBytes("https://www.youtube.com/youtubei/v1/player?key=" + IT_KEY + "&prettyPrint=false", body.toString().getBytes(StandardCharsets.UTF_8), "application/json", headers, 4 * 1024 * 1024);
        JSONObject root = new JSONObject(new String(resp, StandardCharsets.UTF_8));
        JSONObject status = root.optJSONObject("playabilityStatus");
        if (status == null || !"OK".equals(status.optString("status"))) return out;
        JSONObject sd = root.optJSONObject("streamingData");
        JSONArray arr = sd == null ? null : sd.optJSONArray("adaptiveFormats");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject f = arr.getJSONObject(i);
            String mime = f.optString("mimeType", "");
            String url = f.optString("url", "");
            if (!url.isEmpty() && mime.startsWith("audio/")) {
                long br = f.optLong("averageBitrate", f.optLong("bitrate", 0L));
                long kbps = br > 0 ? (br + 500) / 1000 : 0;
                out.add(new Fmt(clientName + (kbps > 0 ? " · " + kbps + " кбит/с" : ""), url, br, mime.contains("mp4") ? "m4a" : "webm", KIND_STREAM));
            }
        }
        return out;
    }

    private static List<Fmt> pipedAudio(String host, String videoId) throws Exception {
        ArrayList<Fmt> out = new ArrayList<>();
        byte[] resp = DmNet.getBytes(host + "/streams/" + videoId, null, 2 * 1024 * 1024);
        JSONArray arr = new JSONObject(new String(resp, StandardCharsets.UTF_8)).optJSONArray("audioStreams");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject f = arr.getJSONObject(i);
            String url = f.optString("url", "");
            String mime = f.optString("mimeType", "");
            if (!url.isEmpty() && (mime.contains("mp4") || mime.contains("m4a") || mime.contains("opus") || mime.contains("webm"))) {
                out.add(new Fmt("Piped · " + (f.optLong("bitrate", 0) / 1000) + " кбит/с", url, f.optLong("bitrate", 0), mime.contains("mp4") || mime.contains("m4a") ? "m4a" : "webm", KIND_STREAM));
            }
        }
        return out;
    }

    private static List<Fmt> invidiousAudio(String host, String videoId) throws Exception {
        ArrayList<Fmt> out = new ArrayList<>();
        byte[] resp = DmNet.getBytes(host + "/api/v1/videos/" + videoId + "?local=true", null, 2 * 1024 * 1024);
        JSONArray arr = new JSONObject(new String(resp, StandardCharsets.UTF_8)).optJSONArray("adaptiveFormats");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject f = arr.getJSONObject(i);
            String type = f.optString("type", "");
            String url = f.optString("url", "");
            if (!url.isEmpty() && type.startsWith("audio/")) {
                if (url.startsWith("/")) url = host + url;
                out.add(new Fmt("Invidious · " + (f.optLong("bitrate", 0) / 1000) + " кбит/с", url, f.optLong("bitrate", 0), type.contains("mp4") ? "m4a" : "webm", KIND_STREAM));
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ notifications

    private String summaryText() {
        int running = 0;
        int queued = 0;
        synchronized (lock) {
            for (Job j : jobs) {
                if (j.state == STATE_RUNNING) running++;
                else if (j.state == STATE_QUEUED) queued++;
            }
        }
        StringBuilder sb = new StringBuilder();
        if (running > 0) sb.append("Качается: ").append(running);
        if (queued > 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append("В очереди: ").append(queued);
        }
        if (sb.length() == 0) sb.append("Завершение…");
        return sb.toString();
    }

    private void updateSummary(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastSummaryAt < PROGRESS_INTERVAL_MS) return;
        lastSummaryAt = now;
        long done = 0, total = 0;
        synchronized (lock) {
            for (Job j : jobs) {
                if (j.state == STATE_RUNNING && j.total > 0) {
                    done += j.done;
                    total += j.total;
                }
            }
        }
        int pending = pendingCount();
        try {
            NotificationManager nm = nm();
            if (nm == null) return;
            ensureChannel(nm);
            int pct = percent(done, total);
            String title = total > 0 ? "Скачивание · " + pct + "%" : "Скачивание";
            Notification.Builder b = base();
            b.setContentTitle(title).setContentText(summaryText());
            if (total <= 0) {
                b.setProgress(0, 0, true);
            } else {
                b.setSubText("Осталось " + human(Math.max(0, total - done)));
                b.setProgress(100, pct, false);
            }
            b.setOngoing(pending > 0);
            if (pending > 1) {
                b.addAction(new Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "Отменить всё", cancelAllPending()).build());
            }
            nm.notify(SUMMARY_ID, buildSafe(b, title, summaryText()));
        } catch (Throwable ignored) {
        }
    }

    private long lastSummaryAt;

    private static void ensureChannel(NotificationManager nm) {
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                NotificationChannel ch = new NotificationChannel(CHANNEL, "Скачивание", NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            } catch (Throwable ignored) {
            }
        }
    }

    private Notification.Builder base() {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, CHANNEL);
        else b = new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_dm_wave);
        b.setOnlyAlertOnce(true);
        b.setContentIntent(openAppPending());
        return b;
    }

    private PendingIntent openAppPending() {
        Intent i = new Intent(this, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, 0, i, PI_FLAGS);
    }

    private PendingIntent cancelPending(Job job) {
        Intent i = new Intent(this, DownloadService.class);
        i.setAction(ACTION_CANCEL);
        i.putExtra("id", job.id);
        return PendingIntent.getService(this, job.notifId(), i, PI_FLAGS);
    }

    private PendingIntent cancelAllPending() {
        Intent i = new Intent(this, DownloadService.class);
        i.setAction(ACTION_CANCEL_ALL);
        return PendingIntent.getService(this, SUMMARY_ID, i, PI_FLAGS);
    }

    private PendingIntent installPending(File file) {
        Intent i = new Intent(this, DownloadService.class);
        i.setAction(ACTION_INSTALL);
        i.putExtra("path", file.getAbsolutePath());
        return PendingIntent.getService(this, file.getPath().hashCode(), i, PI_FLAGS);
    }

    private Notification buildSummary(String title, String text, long done, long total, boolean ongoing) {
        NotificationManager nm = nm();
        if (nm != null) ensureChannel(nm);
        Notification.Builder b = base();
        b.setContentTitle(title).setContentText(text).setOngoing(ongoing);
        if (total > 0) b.setProgress(100, percent(done, total), false);
        else if (ongoing) b.setProgress(0, 0, true);
        return buildSafe(b, title, text);
    }

    private Notification buildSafe(Notification.Builder b, String title, String text) {
        try {
            return b.build();
        } catch (Throwable th) {
            Notification.Builder f = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
            f.setSmallIcon(R.drawable.ic_dm_wave);
            f.setContentTitle(title).setContentText(text);
            return f.build();
        }
    }

    private static int percent(long done, long total) {
        if (total <= 0) return 0;
        return (int) Math.min(100L, done * 100 / total);
    }

    private void notifyProgress(Job job) {
        if (job.status != null && job.total > 0) job.status.pct = percent(job.done, job.total);
        long now = System.currentTimeMillis();
        if (now - job.lastNotify < PROGRESS_INTERVAL_MS) return;
        job.lastNotify = now;
        boolean single;
        synchronized (lock) {
            single = pendingCountLocked() == 1 && job.state == STATE_RUNNING;
        }
        try {
            NotificationManager nm = nm();
            if (nm == null) return;
            ensureChannel(nm);
            if (single) {
                if (job.ownNotified) {
                    job.ownNotified = false;
                    nm.cancel(job.notifId());
                }
                nm.notify(SUMMARY_ID, buildProgress(job));
                return;
            }
            job.ownNotified = true;
            nm.notify(job.notifId(), buildProgress(job));
            updateSummary(false);
        } catch (Throwable ignored) {
        }
    }

    private Notification buildProgress(Job job) {
        Notification.Builder b = base();
        long done = job.done;
        long total = job.total;
        int pct = percent(done, total);
        boolean converting = "convert".equals(job.stage);
        b.setContentTitle(converting ? (total > 0 ? "Конвертация в MP3 · " + pct + "%" : "Конвертация в MP3…")
                : total > 0 ? "Скачивание · " + pct + "%" : "Скачивание…");
        b.setContentText(job.name2 != null ? job.name2 : job.name);
        String sub;
        if (converting) {
            sub = "Собираем MP3 с обложкой";
        } else if (total > 0) {
            sub = "Осталось " + human(Math.max(0, total - done));
            long speed = speed(job);
            if (speed > 0) sub = sub + " · " + human(speed) + "/с";
        } else {
            sub = "Скачано " + human(done);
        }
        b.setSubText(sub);
        if (total > 0) b.setProgress(100, pct, false);
        else b.setProgress(0, 0, true);
        b.setOngoing(true).setAutoCancel(false);
        b.addAction(new Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "Отменить", cancelPending(job)).build());
        return buildSafe(b, converting ? "Конвертация" : "Скачивание", job.name);
    }

    private static long speed(Job job) {
        long dt = System.currentTimeMillis() - job.startedAt;
        if (dt < 1500 || job.done <= 0) return 0;
        return job.done * 1000 / dt;
    }

    static String human(long n) {
        if (n < 1024) return n + " Б";
        if (n < 1048576) return String.format(Locale.US, "%.0f КБ", n / 1024.0);
        return String.format(Locale.US, "%.1f МБ", n / 1048576.0);
    }

    private void notifyFinal(Job job, int outcome) {
        try {
            NotificationManager nm = nm();
            if (nm == null) return;
            ensureChannel(nm);
            Notification.Builder b = base();
            if (outcome == STATE_DONE) {
                b.setContentTitle(job.isUpdate ? "Обновление скачано" : "Скачано").setContentText(job.name2 != null ? job.name2 : job.name).setOngoing(false).setAutoCancel(true);
                if (job.isUpdate && job.result != null) b.setContentIntent(installPending(job.result));
            } else {
                String err = job.error == null ? DlHelper.lastErrorText() : job.error;
                b.setContentTitle("Ошибка скачивания").setContentText(job.name + (err == null || err.isEmpty() ? "" : "\n" + err)).setOngoing(false).setAutoCancel(true);
                b.setStyle(new Notification.BigTextStyle().bigText(job.name + "\n" + (err == null ? "" : err)));
            }
            nm.notify(job.notifId(), buildSafe(b, outcome == STATE_DONE ? "Скачано" : "Ошибка скачивания", job.name));
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ saving

    private static String sanitizeFile(String s) {
        if (s == null) return "track.m4a";
        String t = s.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        return t.isEmpty() ? "track.m4a" : t;
    }

    /** @return 1 saved to the shared Music folder, 3 saved to the app's own folder, 2 failed. */
    private int saveFile(String name, File src) {
        String lower = (name == null ? "" : name).toLowerCase(Locale.US);
        boolean isMkv = lower.endsWith(".mkv") || lower.endsWith(".mp4");
        String mime;
        if (isMkv) mime = lower.endsWith(".mp4") ? "video/mp4" : "video/x-matroska";
        else if (lower.endsWith(".mp3")) mime = "audio/mpeg";
        else if (lower.endsWith(".webm") || lower.endsWith(".opus")) mime = "audio/webm";
        else mime = "audio/mp4";
        if (Build.VERSION.SDK_INT >= 29) {
            Uri uri = null;
            try {
                ContentValues cv = new ContentValues();
                cv.put("_display_name", sanitizeFile(name));
                cv.put("mime_type", mime);
                cv.put("is_pending", 1);
                cv.put("relative_path", (isMkv ? Environment.DIRECTORY_DOWNLOADS : Environment.DIRECTORY_MUSIC) + "/DEMUSIC+");
                Uri collection = isMkv ? MediaStore.Downloads.EXTERNAL_CONTENT_URI : MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
                uri = getContentResolver().insert(collection, cv);
                if (uri == null) throw new Exception("MediaStore: insert");
                OutputStream os = getContentResolver().openOutputStream(uri);
                if (os == null) throw new Exception("MediaStore: openOutputStream");
                try {
                    DmNet.copy(src, os);
                    os.flush();
                } finally {
                    os.close();
                }
                ContentValues done = new ContentValues();
                done.put("is_pending", 0);
                getContentResolver().update(uri, done, null, null);
                return 1;
            } catch (Throwable th) {
                DlHelper.noteError(th);
                if (uri != null) {
                    try {
                        getContentResolver().delete(uri, null, null);
                    } catch (Throwable ignored) {
                    }
                }
                // the shared Music folder refused: the file must not be lost, keep it in the app's own music folder
                int fallback = saveToAppFolder(name, src, isMkv);
                return fallback == 1 ? 3 : 2;
            }
        } else {
            try {
                File dir;
                if (checkSelfPermission("android.permission.WRITE_EXTERNAL_STORAGE") == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    dir = new File(Environment.getExternalStoragePublicDirectory(isMkv ? Environment.DIRECTORY_DOWNLOADS : Environment.DIRECTORY_MUSIC), "DEMUSIC+");
                } else {
                    dir = new File(getExternalFilesDir(isMkv ? Environment.DIRECTORY_DOWNLOADS : Environment.DIRECTORY_MUSIC), "DEMUSIC+");
                }
                if (!dir.exists()) dir.mkdirs();
                try (FileOutputStream fos = new FileOutputStream(new File(dir, sanitizeFile(name)))) {
                    DmNet.copy(src, fos);
                }
                return checkSelfPermission("android.permission.WRITE_EXTERNAL_STORAGE") == android.content.pm.PackageManager.PERMISSION_GRANTED ? 1 : 3;
            } catch (Throwable th) {
                DlHelper.noteError(th);
                return 2;
            }
        }
    }

    private int saveToAppFolder(String name, File src, boolean video) {
        try {
            File dir = new File(getExternalFilesDir(video ? Environment.DIRECTORY_DOWNLOADS : Environment.DIRECTORY_MUSIC), "DEMUSIC+");
            if (!dir.exists()) dir.mkdirs();
            try (FileOutputStream fos = new FileOutputStream(new File(dir, sanitizeFile(name)))) {
                DmNet.copy(src, fos);
            }
            return 1;
        } catch (Throwable th) {
            DlHelper.noteError(th);
            return 2;
        }
    }

    public static String fileName(String artist, String title, String videoId, String ext) {
        StringBuilder sb = new StringBuilder();
        if (artist != null && !artist.isEmpty()) sb.append(artist).append(" - ");
        String t = title == null || title.isEmpty() ? videoId : title;
        sb.append(t == null ? "track" : t);
        String s = sb.toString().replaceAll("[\\\\/:*?\"<>|]", "_").replace("..", "_").trim();
        if (s.isEmpty()) s = "track";
        if (s.length() > 120) s = s.substring(0, 120);
        return s + "." + (ext == null || ext.isEmpty() ? "m4a" : ext);
    }
}
