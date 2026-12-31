package app.demusic;

import android.content.Context;

import com.yausername.ffmpeg.FFmpeg;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import kotlin.Unit;
import kotlin.jvm.functions.Function3;

/**
 * yt-dlp engine (bundled Python + yt-dlp zipapp, driven by the youtubedl-android library).
 * Format URLs use the pseudo-scheme {@code ytdlp:<spec>} so DownloadService knows to route them here.
 */
public final class YtEngine {
    public static final String SCHEME = "ytdlp:";
    static final String AUDIO = "a:";
    static final String MP3 = "mp3:";
    static final String VIDEO = "v:";
    /** The recipe the owner confirmed working: {@code -f bestaudio[ext=m4a]/bestaudio/best}, no post-processing. */
    static final String BEST = "best:";
    private static final AtomicBoolean INITING = new AtomicBoolean(false);
    private static volatile boolean ready = false;
    private static volatile boolean failed = false;
    private static volatile long lastUpdateCheckAt = 0;
    private static final Pattern PROGRESS_LINE = Pattern.compile("of\\s+(?:~)?([\\d.]+)(K|M|G)iB");

    interface ProgressListener {
        void onProgress(float fraction, long etaSeconds, String line);
    }

    private YtEngine() {
    }

    static boolean ready() {
        return ready;
    }

    /** Non-blocking warm-up at app start: extracts Python / yt-dlp / ffmpeg on first launch. */
    public static void initAsync(Context context) {
        final Context app = context.getApplicationContext();
        new Thread(() -> ensureInit(app), "demusic-ytdlp-init").start();
    }

    static synchronized boolean ensureInit(Context context) {
        refreshYtdlp(context);
        if (ready) return true;
        if (failed) return false;
        if (!INITING.compareAndSet(false, true)) {
            long until = System.currentTimeMillis() + 120000;
            while (System.currentTimeMillis() < until && !ready && !failed) {
                try {
                    Thread.sleep(120L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return ready;
                }
            }
            return ready;
        }
        try {
            YoutubeDL.getInstance().init(context);
            // ffmpeg is not initialised: the download recipe needs no conversion, and unpacking 78 MB
            // on the first launch only delayed the first download
            injectSocks(context);
            ready = true;
            failed = false;
        } catch (Throwable th) {
            DlHelper.noteError(th);
            failed = true;
            ready = false;
        } finally {
            INITING.set(false);
        }
        if (ready) updateAsync(context);
        return ready;
    }

    /** The bundled yt-dlp zipapp has no PySocks; drop our copy next to it so {@code --proxy socks5://} works. */
    static void injectSocks(Context context) {
        try {
            byte[] asset = readAsset(context, "pysocks_socks.py");
            File root = ytdlpRoot(context);
            if (asset == null || root == null || !root.isDirectory()) return;
            ArrayList<File> targets = new ArrayList<>();
            File parent = root.getParentFile();
            ArrayDeque<File> queue = new ArrayDeque<>();
            if (parent != null && parent.isDirectory()) queue.add(parent);
            int guard = 0;
            while (!queue.isEmpty() && guard++ < 400) {
                File[] files = queue.poll().listFiles();
                if (files == null) continue;
                for (File f : files) {
                    if (!f.isDirectory()) continue;
                    String name = f.getName();
                    if ("site-packages".equals(name)) targets.add(new File(f, "socks.py"));
                    else if (!"cache".equals(name) && !"tmp".equals(name)) queue.add(f);
                }
            }
            targets.add(new File(root, "socks.py"));
            if (new File(root, "yt_dlp").isDirectory()) targets.add(new File(root, "yt_dlp" + File.separator + "socks.py"));
            for (File t : targets) {
                File dir = t.getParentFile();
                if (dir != null && dir.isDirectory() && (!t.exists() || t.length() != asset.length)) {
                    try (FileOutputStream fos = new FileOutputStream(t)) {
                        fos.write(asset);
                    }
                }
            }
        } catch (Throwable th) {
            DlHelper.noteError(th);
        }
    }

    /**
     * The bundled yt-dlp (2025.09) is a year old and YouTube has changed since; the newest one must
     * replace the already-extracted copy after an app update (the library only copies when missing).
     */
    static void refreshYtdlp(Context context) {
        try {
            String bundled = rawZipVersion(context);
            if (bundled == null) return;
            File dir = ytdlpRoot(context);
            if (dir == null) return;
            File binary = new File(dir, "yt-dlp");
            String current = zipVersion(binary);
            if (bundled.equals(current)) return;
            try (InputStream in = context.getResources().openRawResource(com.yausername.youtubedl_android.R.raw.ytdlp)) {
                java.io.FileOutputStream fos = new java.io.FileOutputStream(binary);
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) >= 0) fos.write(buf, 0, n);
                fos.close();
            }
            //noinspection ResultOfMethodCallIgnored
            binary.setExecutable(true);
            failed = false;          // a stale engine may have failed before; the new one deserves a retry
        } catch (Throwable th) {
            DlHelper.noteError(th);
        }
    }

    /** Version inside a yt-dlp zipapp file, e.g. "2026.12.12"; null when unreadable. */
    static String zipVersion(File zipapp) {
        if (zipapp == null || !zipapp.isFile()) return null;
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(zipapp)) {
            java.util.zip.ZipEntry e = z.getEntry("yt_dlp/version.py");
            if (e == null) return null;
            return versionFrom(new String(readAll(z.getInputStream(e)), java.nio.charset.StandardCharsets.UTF_8));
        } catch (Throwable th) {
            return null;
        }
    }

    private static String rawZipVersion(Context context) {
        try (InputStream in = context.getResources().openRawResource(com.yausername.youtubedl_android.R.raw.ytdlp)) {
            // read enough of the zip to find yt_dlp/version.py is impossible from a stream: use the version file marker
            byte[] head = new byte[4096];
            String ver = null;
            java.io.ByteArrayOutputStream all = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) >= 0) all.write(buf, 0, n);
            try (java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(all.toByteArray()))) {
                java.util.zip.ZipEntry e;
                while ((e = z.getNextEntry()) != null) {
                    if ("yt_dlp/version.py".equals(e.getName())) {
                        ver = versionFrom(new String(readAll(z), java.nio.charset.StandardCharsets.UTF_8));
                        break;
                    }
                }
            }
            return ver;
        } catch (Throwable th) {
            return null;
        }
    }

    private static String versionFrom(String text) {
        if (text == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("__version__\\s*=\\s*'([^']+)'").matcher(text);
        return m.find() ? m.group(1) : null;
    }

    private static byte[] readAll(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) >= 0) bos.write(buf, 0, n);
        return bos.toByteArray();
    }

    private static File ytdlpRoot(Context context) {
        try {
            File base = context.getNoBackupFilesDir();
            if (base == null) base = context.getFilesDir();
            File direct = new File(new File(base, YoutubeDL.baseName), "yt-dlp");
            if (direct.isDirectory()) return direct;
            File lib = new File(base, YoutubeDL.baseName);
            File[] list = lib.isDirectory() ? lib.listFiles() : null;
            if (list != null) {
                for (File f : list) {
                    if (f.isDirectory() && "yt-dlp".equals(f.getName())) return f;
                }
            }
            return null;
        } catch (Throwable th) {
            return null;
        }
    }

    private static byte[] readAsset(Context context, String name) {
        try {
            InputStream in = context.getAssets().open(name);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) >= 0) bos.write(buf, 0, n);
            in.close();
            return bos.toByteArray();
        } catch (Throwable th) {
            return null;
        }
    }

    /** yt-dlp changes often; refresh once a day. */
    static void updateAsync(final Context context) {
        long now = System.currentTimeMillis();
        if (now - lastUpdateCheckAt < 86400000L) return;
        lastUpdateCheckAt = now;
        new Thread(() -> {
            try {
                YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel._STABLE);
                injectSocks(context);
                context.getSharedPreferences("dm", 0).edit().putLong("ytdlp_updated_at", System.currentTimeMillis()).apply();
            } catch (Throwable ignored) {
            }
        }, "demusic-ytdlp-update").start();
    }

    static boolean isYtdlp(String url) {
        return url != null && url.startsWith(SCHEME);
    }

    /** Audio (and one video) formats of a track, best first; null when yt-dlp could not list them. */
    static List<DownloadService.Fmt> formats(String videoId) {
        Context context = DmApp.get();
        if (context == null || !ensureInit(context)) return null;
        try {
            YoutubeDLRequest req = new YoutubeDLRequest("https://www.youtube.com/watch?v=" + videoId);
            req.addOption("--dump-single-json");
            req.addOption("--no-playlist");
            req.addOption("--skip-download");
            req.addOption("--socket-timeout", 20);
            req.addOption("--retries", 5);
            addProxy(req, false);
            String out;
            try {
                out = YoutubeDL.getInstance().execute(req).getOut();
            } catch (Throwable first) {
                // Through the bypass engine failed — try directly.
                YoutubeDLRequest direct = new YoutubeDLRequest("https://www.youtube.com/watch?v=" + videoId);
                direct.addOption("--dump-single-json");
                direct.addOption("--no-playlist");
                direct.addOption("--skip-download");
                direct.addOption("--socket-timeout", 20);
                out = YoutubeDL.getInstance().execute(direct).getOut();
            }
            JSONArray arr = new JSONObject(lastJson(out)).optJSONArray("formats");
            if (arr == null) return null;
            HashMap<String, DownloadService.Fmt> best = new HashMap<>();
            int maxH = 0;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject f = arr.getJSONObject(i);
                String vc = f.optString("vcodec", "none");
                String ac = f.optString("acodec", "none");
                if (!"none".equals(vc)) {
                    maxH = Math.max(maxH, f.optInt("height", 0));
                } else if (!"none".equals(ac)) {
                    double abr = f.optDouble("abr", 0d);
                    if (abr <= 0d) abr = f.optDouble("tbr", 0d);
                    int kbps = (int) Math.round(abr);
                    if (kbps <= 0) continue;
                    String ext = f.optString("ext", "m4a");
                    boolean m4a = ext.equalsIgnoreCase("m4a") || ac.contains("mp4a");
                    String key = ((kbps / 16) * 16) + "_" + (m4a ? "M4A" : "Opus");
                    DownloadService.Fmt prev = best.get(key);
                    if (prev == null || kbps > prev.bitrate) {
                        String label = kbps + " кбит/с (" + (m4a ? "M4A" : "Opus") + ")" + (f.has("format_note") && !f.isNull("format_note") && !f.optString("format_note").isEmpty() ? " · " + f.optString("format_note") : "");
                        best.put(key, new DownloadService.Fmt(label, SCHEME + AUDIO + f.optString("format_id", "bestaudio"), kbps, m4a ? "m4a" : "webm", DownloadService.KIND_AUDIO));
                    }
                }
            }
            ArrayList<DownloadService.Fmt> list = new ArrayList<>(best.values());
            if (list.isEmpty()) return null;
            Collections.sort(list, (a, b) -> Long.compare(b.bitrate, a.bitrate));
            list.add(0, new DownloadService.Fmt("Лучшее аудио (авто)", SCHEME + AUDIO + "bestaudio", 999, "", DownloadService.KIND_AUDIO));
            list.add(new DownloadService.Fmt("MP3 · 320 кбит/с", SCHEME + MP3 + "bestaudio", 320, "mp3", DownloadService.KIND_AUDIO));
            if (maxH > 0) {
                int h = maxH >= 1080 ? 1080 : maxH;
                list.add(new DownloadService.Fmt("Клип · " + h + "p (MKV)", SCHEME + VIDEO + h, 0, "mkv", DownloadService.KIND_VIDEO));
            }
            return list;
        } catch (Throwable th) {
            DlHelper.noteError(th);
            return null;
        }
    }

    private static String lastJson(String s) {
        if (s == null) return "";
        int end = s.lastIndexOf('}');
        if (end < 0) return s;
        int start = s.lastIndexOf('{', end);
        return start >= 0 ? s.substring(start, end + 1) : s;
    }

    /** Cookies of the app's WebView as a Netscape file, so yt-dlp downloads with the user's YouTube session. */
    static File cookiesFile(Context context) {
        try {
            StringBuilder sb = new StringBuilder("# Netscape HTTP Cookie File\n");
            String[][] domains = {
                    {".youtube.com", "https://music.youtube.com/"},
                    {".google.com", "https://www.google.com/"},
                    {"accounts.google.com", "https://accounts.google.com/"},
                    {".googleusercontent.com", "https://www.googleusercontent.com/"},
            };
            for (String[] d : domains) {
                String cookies = android.webkit.CookieManager.getInstance().getCookie(d[1]);
                if (cookies == null || cookies.isEmpty()) continue;
                for (String c : cookies.split(";")) {
                    int eq = c.indexOf('=');
                    if (eq <= 0) continue;
                    String name = c.substring(0, eq).trim();
                    String value = c.substring(eq + 1).trim();
                    if (name.isEmpty()) continue;
                    sb.append(d[0]).append("\tTRUE\t/\t").append(d[0].startsWith("accounts") ? "TRUE" : "FALSE")
                            .append("\t2147483647\t").append(name).append('\t').append(value).append('\n');
                }
            }
            File f = new File(context.getCacheDir(), "cookies.txt");
            java.io.FileOutputStream fos = new java.io.FileOutputStream(f);
            fos.write(sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            fos.close();
            return sb.length() > 40 ? f : null;
        } catch (Throwable th) {
            DlHelper.noteError(th);
            return null;
        }
    }

    private static void addProxy(YoutubeDLRequest req, boolean direct) {
        if (direct) return;
        try {
            if (Bypass.isAlive() && Bypass.getPort() > 0) {
                req.addOption("--proxy", "socks5://127.0.0.1:" + Bypass.getPort());
            }
        } catch (Throwable ignored) {
        }
    }

    /** Runs yt-dlp for a job; returns the produced file. */
    static File download(Context context, String jobId, String videoId, String spec, final ProgressListener listener, boolean direct) throws Exception {
        if (!ensureInit(context)) throw new Exception("движок yt-dlp не инициализировался");
        File dir = new File(context.getCacheDir(), "songs");
        if (!dir.exists()) dir.mkdirs();
        String rest = spec.substring(SCHEME.length());
        boolean best = rest.startsWith(BEST);
        boolean mp3 = !best && rest.startsWith(MP3);
        boolean video = !best && rest.startsWith(VIDEO);
        String value = best ? "" : rest.substring(rest.indexOf(':') + 1);
        if (best) {
            // Exactly the options that download everything for the owner (no ffmpeg needed):
            // format bestaudio[ext=m4a]/bestaudio/best, name "<artist or uploader> - <title>.<ext>", errors ignored.
            File own = new File(dir, jobId);
            if (!own.exists()) own.mkdirs();
            YoutubeDLRequest req = new YoutubeDLRequest("https://www.youtube.com/watch?v=" + videoId);
            req.addOption("-f", "bestaudio[ext=m4a]/bestaudio/best");
            req.addOption("--ignore-errors");
            req.addOption("--no-playlist");
            req.addOption("--socket-timeout", 20);
            req.addOption("--retries", 10);
            req.addOption("--fragment-retries", 10);
            req.addOption("--no-mtime");
            req.addOption("--continue");
            req.addOption("-o", own.getAbsolutePath() + "/%(artist,uploader)s - %(title)s.%(ext)s");
            addProxy(req, direct);
            File cookies = cookiesFile(context);
            if (cookies != null) req.addOption("--cookies", cookies.getAbsolutePath());
            YoutubeDL.getInstance().execute(req, jobId, listener == null ? null : new Function3<Float, Long, String, Unit>() {
                @Override
                public Unit invoke(Float fraction, Long eta, String line) {
                    try {
                        listener.onProgress(fraction == null ? 0f : fraction, eta == null ? 0L : eta, line);
                    } catch (Throwable ignored) {
                    }
                    return Unit.INSTANCE;
                }
            });
            File[] files = own.listFiles();
            File found = null;
            if (files != null) {
                for (File f : files) {
                    String n = f.getName();
                    if (n.endsWith(".part") || n.endsWith(".ytdl") || n.endsWith(".temp") || n.endsWith(".part-Frag")) continue;
                    if (found == null || f.length() > found.length()) found = f;
                }
            }
            if (found == null || !found.exists() || found.length() < 1000) throw new Exception("yt-dlp не вернул файл");
            return found;
        }
        YoutubeDLRequest req = new YoutubeDLRequest("https://www.youtube.com/watch?v=" + videoId);
        req.addOption("--continue");
        req.addOption("--no-playlist");
        {
            File cookies = cookiesFile(context);
            if (cookies != null) req.addOption("--cookies", cookies.getAbsolutePath());
        }
        req.addOption("--retries", 10);
        req.addOption("--fragment-retries", 10);
        req.addOption("--extractor-retries", 3);
        req.addOption("--socket-timeout", 20);
        req.addOption("--no-mtime");
        req.addOption("-o", dir.getAbsolutePath() + "/" + jobId + ".%(ext)s");
        addProxy(req, direct);
        if (video) {
            req.addOption("-f", "bestvideo[height<=" + value + "]+bestaudio/best");
            req.addOption("--merge-output-format", "mkv");
        } else if (mp3) {
            req.addOption("-f", value + "/bestaudio/best");
            req.addOption("-x");
            req.addOption("--audio-format", "mp3");
            req.addOption("--audio-quality", "320K");
        } else {
            // Plain audio without post-processing: nothing that can fail after the bytes are already here.
            req.addOption("-f", value + "/bestaudio/best");
        }
        YoutubeDL.getInstance().execute(req, jobId, listener == null ? null : new Function3<Float, Long, String, Unit>() {
            @Override
            public Unit invoke(Float fraction, Long eta, String line) {
                try {
                    listener.onProgress(fraction == null ? 0f : fraction, eta == null ? 0L : eta, line);
                } catch (Throwable ignored) {
                }
                return Unit.INSTANCE;
            }
        });
        File found = null;
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                String n = f.getName();
                if (n.startsWith(jobId + ".") && !n.endsWith(".part") && !n.endsWith(".ytdl") && !n.endsWith(".temp")) {
                    if (found == null || f.lastModified() > found.lastModified()) found = f;
                }
            }
        }
        if (found == null || !found.exists() || found.length() < 1000) throw new Exception("yt-dlp не вернул файл");
        return found;
    }

    static void cancel(String jobId) {
        try {
            YoutubeDL.getInstance().destroyProcessById(jobId);
        } catch (Throwable ignored) {
        }
    }

    static long parseTotalBytes(String line) {
        if (line == null) return -1L;
        Matcher m = PROGRESS_LINE.matcher(line);
        if (!m.find()) return -1L;
        try {
            double d = Double.parseDouble(m.group(1));
            String u = m.group(2);
            long mult = "K".equals(u) ? 1024L : "M".equals(u) ? 1048576L : 1073741824L;
            return (long) (d * mult);
        } catch (Throwable th) {
            return -1L;
        }
    }
}
