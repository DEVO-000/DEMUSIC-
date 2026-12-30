package app.demusic;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.webkit.ValueCallback;
import android.webkit.WebView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Foreground service that mirrors the page player into a MediaSession + media notification:
 * title, artist, cover, play/pause/next/prev/seek, like, stop.
 */
public class PlaybackService extends Service {
    static final String VERSION = MainActivity.VERSION;
    private static final String CH_ID = "demusic_playback";
    private static final String LIKE_ACTION = "demusic.LIKE";
    private static final String LOGO_ACTION = "demusic.LOGO";
    private static final int NOTIF_ID = 42;
    private static final long NOTIF_MIN_INTERVAL_MS = 1000;
    private static final int PI_FLAGS = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
    private static final long SESSION_ACTIONS = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
            | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO
            | PlaybackState.ACTION_STOP | PlaybackState.ACTION_PLAY_FROM_MEDIA_ID | PlaybackState.ACTION_SET_PLAYBACK_SPEED;
    private static final String STOP_ACTION = "demusic.STOP";
    private static final long STOP_GRACE_MS = 2500;

    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static volatile Context appCtx;
    private static volatile WeakReference<PlaybackService> instanceRef;
    private static volatile WeakReference<WebView> activeWebRef;
    private static Bitmap waveBmp;

    // ---- current track (all volatile, written from binder/worker threads, read on UI) ----
    private static volatile String curVid = "";
    private static volatile String curTitle = "";
    private static volatile String curArtist = "";
    private static volatile String curArtUrl = "";
    private static volatile long curDurationMs = 0;
    private static volatile long curPositionMs = 0;
    private static volatile boolean curPlaying = false;
    private static volatile boolean curFlow = false;         // audio actually flowing (not buffering)
    private static volatile float curSpeed = 1f;
    private static volatile boolean curLiked = false;
    private static volatile Bitmap cachedThumb;
    private static volatile String cachedThumbKey = "";
    private static volatile String fetchingArtKey = "";
    private static volatile long lastNotifPushAt = 0;
    private static volatile long lastLikeAt = 0;
    private static volatile long likeLockUntil = 0;          // page-driven like updates are ignored until then
    private static volatile boolean stoppedByUser = false;
    private static volatile boolean stopScheduled = false;
    private static final Runnable STOP_RUNNABLE = () -> {
        stopScheduled = false;
        if (!curPlaying) stop(appCtx);
    };

    // ---- play watchdog ----
    private static volatile long playPressedAt = 0;
    private static volatile boolean reachedPlaying = false;
    private static volatile int watchdogGen = 0;
    private static volatile long lastAutoReloadAt = 0;

    private MediaSession session;
    private PowerManager.WakeLock wl;

    // ------------------------------------------------------------------ public API

    /** The user (or the page) asked the player to play: make sure sound really starts. */
    public static void playAttempt() {
        playPressedAt = SystemClock.elapsedRealtime();
        reachedPlaying = curFlow;
        final int gen = ++watchdogGen;
        final long at = playPressedAt;
        UI.postDelayed(() -> watchdogTick(gen, at, 3000), 3000L);
        UI.postDelayed(() -> watchdogTick(gen, at, 6500), 6500L);
        UI.postDelayed(() -> watchdogTick(gen, at, 11000), 11000L);
    }

    private static void watchdogTick(int gen, long pressedAt, long sinceMs) {
        if (gen != watchdogGen || playPressedAt != pressedAt) return;
        if (curFlow) return;
        Context ctx = appCtx != null ? appCtx : DmApp.get();
        if (ctx == null) return;
        if (!curPlaying) {
            if (reachedPlaying) return;                       // user paused on purpose
            if (!stoppedByUser && sinceMs < 6500) return;    // give slow starts a little time, then fall through
            if (stoppedByUser) return;
        } else {
            reachedPlaying = true;
        }
        if (sinceMs < 6500) {
            // Not flowing yet: nudge the player (re-issue play, reload the element on error).
            MainActivity.runJs("window.__dmKick && __dmKick()");
            return;
        }
        boolean vpn = VpnUtil.isVpnActive(ctx);
        if (sinceMs < 11000) {
            if (vpn) {
                // The bypass engine is not used with a VPN; a stalled VPN is best handled by a page reload.
                toast(ctx, "Воспроизведение не идёт — перезагружаю страницу");
                autoReload(ctx);
            } else {
                toast(ctx, "Воспроизведение не пошло — подбираю рабочую стратегию…");
                new Thread(() -> AutoStrategy.rotateNext(ctx), "dm-watchdog").start();
            }
            return;
        }
        autoReload(ctx);
    }

    private static void autoReload(Context ctx) {
        long now = SystemClock.elapsedRealtime();
        if (now - lastAutoReloadAt < 45000) return;
        lastAutoReloadAt = now;
        MainActivity a = MainActivity.get();
        if (a != null) {
            a.runOnUiThread(a::reload);
        } else {
            MainActivity.runJs("location.reload()");
        }
    }

    private static void toast(Context ctx, String msg) {
        if (ctx == null || msg == null) return;
        UI.post(() -> {
            try {
                Toast.makeText(ctx.getApplicationContext(), msg, Toast.LENGTH_LONG).show();
            } catch (Throwable ignored) {
            }
        });
    }

    public static void openApp(Context ctx) {
        try {
            Intent i = new Intent(ctx, MainActivity.class);
            i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            ctx.startActivity(i);
        } catch (Throwable ignored) {
        }
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences("dm", 0);
    }

    public static void setCurVid(Context ctx, String vid) {
        if (vid == null) vid = "";
        if (vid.equals(curVid)) return;
        curVid = vid;
        curArtUrl = "";
        cachedThumb = null;
        waveBmp = null;
        cachedThumbKey = vid;
        try {
            curLiked = prefs(ctx).getBoolean("liked_" + vid, false);
        } catch (Throwable ignored) {
        }
        // Cover from the on-disk cache (instant), then network; the page delivers its own render separately.
        Bitmap fromDisk = vid.isEmpty() ? null : loadCachedArt(vid);
        if (fromDisk != null) {
            cachedThumb = fromDisk;
        } else {
            fetchArtAsync(vid, vid.isEmpty() ? "" : "https://i.ytimg.com/vi/" + vid + "/hqdefault.jpg");
        }
        PlaybackService s = instance();
        if (s != null) s.pushSessionAndNotification(true);
    }

    /** Page-driven like state. Ignored right after a notification tap so the heart does not flicker back. */
    public static void setLiked(boolean liked) {
        if (SystemClock.elapsedRealtime() < likeLockUntil) return;
        applyLiked(liked);
    }

    public static boolean isLiked() {
        return curLiked;
    }

    public static void toggleLike() {
        likeCurrent();
    }

    public static void setActiveWebView(WebView w) {
        activeWebRef = w == null ? null : new WeakReference<>(w);
    }

    /** No <video> on the page any more: wait a moment (tracks change), then stop the service. */
    public static void onNoTrack(Context ctx) {
        curPlaying = false;
        curFlow = false;
        if (stopScheduled) return;
        stopScheduled = true;
        UI.removeCallbacks(STOP_RUNNABLE);
        UI.postDelayed(STOP_RUNNABLE, STOP_GRACE_MS);
    }

    public static void ensureStarted(Context ctx) {
        if (stoppedByUser && !curPlaying) return;
        if (instance() != null) return;
        if (stopScheduled) {
            stopScheduled = false;
            UI.removeCallbacks(STOP_RUNNABLE);
        }
        try {
            Intent i = new Intent(ctx, PlaybackService.class);
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
            else ctx.startService(i);
        } catch (Throwable ignored) {
        }
    }

    public static void stop(Context ctx) {
        try {
            ctx.stopService(new Intent(ctx, PlaybackService.class));
        } catch (Throwable ignored) {
        }
    }

    public static boolean needsBypass() {
        return instance() != null && curPlaying;
    }

    public static void updateMeta(String title, String artist, String art, String vid, long dur, long pos, boolean playing, boolean flow, int err, float spd) {
        if (title != null && !title.isEmpty()) curTitle = title;
        if (artist != null) curArtist = artist;
        if (dur >= 0) curDurationMs = dur;
        if (pos >= 0) curPositionMs = pos;
        boolean playChanged = playing != curPlaying;
        curPlaying = playing;
        curFlow = playing && flow;
        if (curFlow) {
            reachedPlaying = true;
            watchdogGen++;            // sound is flowing: nothing to recover from
        }
        if (playing && stoppedByUser) stoppedByUser = false;
        if (spd > 0f) curSpeed = spd;
        if (art != null && !art.isEmpty() && !art.equals(curArtUrl)) {
            curArtUrl = art;
            if (cachedThumb == null && !vid.isEmpty()) fetchArtAsync(vid, art);
        }
        PlaybackService s = instance();
        if (s != null) {
            long now = SystemClock.elapsedRealtime();
            if (playChanged || now - lastNotifPushAt >= NOTIF_MIN_INTERVAL_MS) s.pushSessionAndNotification(playChanged);
        } else if (playing && !stoppedByUser && appCtx != null) {
            ensureStarted(appCtx);
        }
        if (playChanged) Bypass.onHolderStateChanged();
    }

    // ------------------------------------------------------------------ cover art

    /** Called with a cover rendered by the page (dm_inject.js → DmNative.artData). */
    static void onArtReady(String key, Bitmap bmp) {
        if (key == null || bmp == null) return;
        if (!key.equals(curVid) && !key.equals(curArtUrl)) return;   // stale: the track already changed
        fetchingArtKey = "";
        cachedThumb = bmp;
        cachedThumbKey = key;
        if (!curVid.isEmpty()) storeArt(curVid, bmp);
        PlaybackService s = instance();
        if (s != null) s.pushSessionAndNotification(true);
    }

    private static void fetchArtAsync(final String vid, final String url) {
        if (url == null || url.isEmpty()) return;
        final String key = vid.isEmpty() ? url : vid;
        if (key.equals(fetchingArtKey)) return;
        fetchingArtKey = key;
        Thread t = new Thread(() -> {
            try {
                Bitmap bmp = null;
                String[] variants = url.contains("/vi/") ? new String[]{url, url.replaceAll("hqdefault\\.jpg$", "mqdefault.jpg")} : new String[]{url};
                for (String u : variants) {
                    if (bmp == null) bmp = fetchBitmap(u);
                }
                if (bmp == null && !vid.isEmpty()) bmp = fetchBitmap("https://i.ytimg.com/vi/" + vid + "/hqdefault.jpg");
                if (bmp != null) {
                    onArtReady(vid.isEmpty() ? url : vid, bmp);
                } else if (fetchingArtKey.equals(key)) {
                    fetchingArtKey = "";
                }
            } catch (Throwable th) {
                DlHelper.noteError(th);
                fetchingArtKey = "";
            }
        }, "demusic-art");
        t.setDaemon(true);
        t.start();
    }

    private static Bitmap fetchBitmap(String url) {
        try {
            byte[] bytes = DmNet.getBytes(url, null, 4 * 1024 * 1024);
            if (bytes == null || bytes.length < 100) return null;
            Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            if (bmp == null) return null;
            return square(bmp, 512);
        } catch (Throwable th) {
            DlHelper.noteError(th);
            return null;
        }
    }

    /** Crops dark letterbox bars and makes a square cover. */
    static Bitmap square(Bitmap src, int outSize) {
        try {
            int w = src.getWidth(), h = src.getHeight();
            int step = Math.max(1, Math.min(w, h) / 64);
            int[] px = new int[(w / step + 1) * (h / step + 1)];
            int pw = 0, ph = 0;
            for (int y = 0; y < h; y += step) {
                pw = 0;
                for (int x = 0; x < w; x += step) {
                    px[ph * ((w / step) + 1) + pw] = src.getPixel(x, y);
                    pw++;
                }
                ph++;
            }
            int stride = (w / step) + 1;
            int minX = pw, maxX = -1, minY = ph, maxY = -1;
            for (int y = 0; y < ph; y++) {
                for (int x = 0; x < pw; x++) {
                    int c = px[y * stride + x];
                    int lum = (299 * ((c >> 16) & 0xff) + 587 * ((c >> 8) & 0xff) + 114 * (c & 0xff)) / 1000;
                    if (lum > 28) {
                        if (x < minX) minX = x;
                        if (x > maxX) maxX = x;
                        if (y < minY) minY = y;
                        if (y > maxY) maxY = y;
                    }
                }
            }
            if (maxX < 0) {
                minX = 0;
                maxX = pw - 1;
                minY = 0;
                maxY = ph - 1;
            }
            if (minX < pw * 0.06) minX = 0;
            if (maxX > pw * 0.94) maxX = pw - 1;
            if (minY < ph * 0.06) minY = 0;
            if (maxY > ph * 0.94) maxY = ph - 1;
            int bx0 = minX * step, by0 = minY * step, bx1 = Math.min(w - 1, (maxX + 1) * step), by1 = Math.min(h - 1, (maxY + 1) * step);
            int side = Math.max(bx1 - bx0, by1 - by0);
            if (side > Math.min(w, h)) side = Math.min(w, h);
            int cx = (bx0 + bx1) / 2, cy = (by0 + by1) / 2;
            int sx = Math.max(0, Math.min(w - side, cx - side / 2));
            int sy = Math.max(0, Math.min(h - side, cy - side / 2));
            Bitmap out = Bitmap.createBitmap(outSize, outSize, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            c.drawBitmap(src, new android.graphics.Rect(sx, sy, sx + side, sy + side), new android.graphics.Rect(0, 0, outSize, outSize), new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
            return out;
        } catch (Throwable th) {
            return src;
        }
    }

    private static File artDir() {
        Context ctx = appCtx != null ? appCtx : DmApp.get();
        File f = new File(ctx.getCacheDir(), "art");
        if (!f.exists()) f.mkdirs();
        return f;
    }

    private static File artFile(String key) {
        String safe = key.replaceAll("[^A-Za-z0-9_-]", "_");
        if (safe.length() > 80) safe = safe.substring(0, 80);
        return new File(artDir(), safe + ".jpg");
    }

    private static Bitmap loadCachedArt(String key) {
        try {
            File f = artFile(key);
            if (!f.exists()) return null;
            Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath());
            return b != null ? b : null;
        } catch (Throwable th) {
            return null;
        }
    }

    private static void storeArt(String key, Bitmap bmp) {
        try {
            File f = artFile(key);
            if (f.exists()) return;
            try (FileOutputStream fos = new FileOutputStream(f)) {
                bmp.compress(Bitmap.CompressFormat.JPEG, 88, fos);
            }
            // keep the cache small
            File[] all = artDir().listFiles();
            if (all != null && all.length > 300) {
                java.util.Arrays.sort(all, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
                for (int i = 0; i < all.length - 200; i++) {
                    //noinspection ResultOfMethodCallIgnored
                    all[i].delete();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ service

    private static PlaybackService instance() {
        WeakReference<PlaybackService> r = instanceRef;
        return r == null ? null : r.get();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        appCtx = getApplicationContext();
        instanceRef = new WeakReference<>(this);
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            try {
                NotificationChannel ch = new NotificationChannel(CH_ID, "Воспроизведение", NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            } catch (Throwable ignored) {
            }
        }
        MediaSession s = new MediaSession(this, "DEMUSIC+");
        session = s;
        s.setCallback(new SessionCallback());
        PlaybackState.Builder b = new PlaybackState.Builder().setActions(SESSION_ACTIONS);
        addCustomActions(b);
        s.setPlaybackState(b.setState(curPlaying ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, curPositionMs, curSpeed).build());
        s.setActive(true);
        PowerManager.WakeLock lock = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DEMUSIC+:playback");
        wl = lock;
        lock.setReferenceCounted(false);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        boolean foreground;
        try {
            Notification n = buildNotification();
            if (Build.VERSION.SDK_INT >= 29) {
                try {
                    startForeground(NOTIF_ID, n, 2 /* FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK */);
                } catch (Throwable th) {
                    startForeground(NOTIF_ID, buildNotification());
                }
            } else {
                startForeground(NOTIF_ID, n);
            }
            foreground = true;
        } catch (Throwable th) {
            foreground = false;
        }
        String action = intent == null ? null : intent.getAction();
        if (action == null) {
            // plain start
        } else if (action.equals("demusic.PREV")) {
            MainActivity.runJs("window.__dmPrev && __dmPrev()");
        } else if (action.equals("demusic.NEXT")) {
            MainActivity.runJs("window.__dmNext && __dmNext()");
        } else if (action.equals("demusic.TOGGLE")) {
            MainActivity.runJs("window.__dmToggle && __dmToggle()");
        } else if (action.equals(LIKE_ACTION)) {
            likeCurrent();
        } else if (action.equals(STOP_ACTION)) {
            stopByUser();
            return START_NOT_STICKY;
        }
        if (stoppedByUser) {
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!foreground) {
            try {
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null) nm.notify(NOTIF_ID, buildNotification());
            } catch (Throwable ignored) {
            }
        }
        if (curPlaying) {
            if (!wl.isHeld()) {
                try {
                    wl.acquire(4 * 3600 * 1000L);
                } catch (Throwable ignored) {
                }
            }
        } else if (wl.isHeld()) {
            wl.release();
        }
        lastNotifPushAt = 0;
        pushSessionAndNotification(true);
        return START_NOT_STICKY;
    }

    private void pushSessionAndNotification(boolean force) {
        if (stoppedByUser && !curPlaying) return;
        MediaSession s = session;
        if (s != null) {
            try {
                String title = curTitle == null || curTitle.isEmpty() ? "DEMUSIC+" : curTitle;
                MediaMetadata.Builder mb = new MediaMetadata.Builder();
                mb.putString(MediaMetadata.METADATA_KEY_TITLE, title);
                mb.putString(MediaMetadata.METADATA_KEY_ARTIST, curArtist == null ? "" : curArtist);
                mb.putString(MediaMetadata.METADATA_KEY_ALBUM, "DEMUSIC+");
                if (curDurationMs > 0) mb.putLong(MediaMetadata.METADATA_KEY_DURATION, curDurationMs);
                Bitmap art = cachedThumb;
                if (art != null) {
                    mb.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
                    mb.putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, art);
                    // ART is what the system media controls (Android 13+) prefer when present.
                    mb.putBitmap(MediaMetadata.METADATA_KEY_ART, art);
                }
                s.setMetadata(mb.build());
                PlaybackState.Builder pb = new PlaybackState.Builder();
                pb.setActions(SESSION_ACTIONS);
                addCustomActions(pb);
                int state = curPlaying ? (curFlow ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_BUFFERING) : PlaybackState.STATE_PAUSED;
                pb.setState(state, curPositionMs, curPlaying ? curSpeed : 0f);
                s.setPlaybackState(pb.build());
            } catch (Throwable ignored) {
            }
        }
        long now = SystemClock.elapsedRealtime();
        if (force || now - lastNotifPushAt >= NOTIF_MIN_INTERVAL_MS) {
            lastNotifPushAt = now;
            try {
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null) nm.notify(NOTIF_ID, buildNotification());
            } catch (Throwable ignored) {
            }
        }
    }

    private static void addCustomActions(PlaybackState.Builder b) {
        try {
            b.addCustomAction(LOGO_ACTION, "Стоп", R.drawable.ic_dm_logo);
            b.addCustomAction(LIKE_ACTION, curLiked ? "В любимых" : "В любимые", curLiked ? R.drawable.ic_dm_heart : R.drawable.ic_dm_heart_border);
        } catch (Throwable ignored) {
        }
    }

    private Notification buildNotification() {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, CH_ID);
        else b = new Notification.Builder(this);
        String title = curTitle == null || curTitle.isEmpty() ? "DEMUSIC+" : curTitle;
        String artist = curArtist == null || curArtist.isEmpty() ? "Фоновое воспроизведение" : curArtist;
        b.setSmallIcon(R.drawable.ic_dm_wave);
        b.setContentTitle(title);
        b.setContentText(artist);
        b.setOngoing(curPlaying);
        b.setShowWhen(false);
        b.setOnlyAlertOnce(true);
        b.setVisibility(Notification.VISIBILITY_PUBLIC);
        b.setCategory(Notification.CATEGORY_TRANSPORT);
        try {
            Intent i = new Intent(this, MainActivity.class);
            i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            b.setContentIntent(PendingIntent.getActivity(this, 0, i, PI_FLAGS));
        } catch (Throwable ignored) {
        }
        Bitmap large = cachedThumb != null ? cachedThumb : waveBitmap();
        if (large != null) b.setLargeIcon(large);
        try {
            b.addAction(new Notification.Action.Builder(R.drawable.ic_dm_logo, "Стоп", serviceIntent(STOP_ACTION, 6)).build());
            Notification.Action.Builder prev = new Notification.Action.Builder(android.R.drawable.ic_media_previous, "Назад", serviceIntent("demusic.PREV", 2));
            if (Build.VERSION.SDK_INT >= 28) prev.setSemanticAction(1);
            b.addAction(prev.build());
            Notification.Action.Builder toggle = new Notification.Action.Builder(curPlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play, curPlaying ? "Пауза" : "Играть", serviceIntent("demusic.TOGGLE", 3));
            if (Build.VERSION.SDK_INT >= 28) toggle.setSemanticAction(curPlaying ? 3 : 4);
            b.addAction(toggle.build());
            Notification.Action.Builder next = new Notification.Action.Builder(android.R.drawable.ic_media_next, "Вперёд", serviceIntent("demusic.NEXT", 4));
            if (Build.VERSION.SDK_INT >= 28) next.setSemanticAction(2);
            b.addAction(next.build());
            b.addAction(new Notification.Action.Builder(curLiked ? R.drawable.ic_dm_heart : R.drawable.ic_dm_heart_border, curLiked ? "В любимых" : "В любимые", serviceIntent(LIKE_ACTION, 5)).build());
            MediaSession s = session;
            if (s != null && s.getSessionToken() != null) {
                b.setStyle(new Notification.MediaStyle().setMediaSession(s.getSessionToken()).setShowActionsInCompactView(1, 2, 3));
            }
        } catch (Throwable ignored) {
        }
        try {
            return b.build();
        } catch (Throwable th) {
            Notification.Builder f = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CH_ID) : new Notification.Builder(this);
            f.setSmallIcon(R.drawable.ic_dm_wave);
            f.setContentTitle(title);
            f.setContentText(artist);
            return f.build();
        }
    }

    private static Bitmap waveBitmap() {
        Bitmap b = waveBmp;
        if (b != null) return b;
        try {
            PlaybackService s = instance();
            if (s == null) return null;
            Drawable d = s.getDrawable(R.drawable.ic_dm_logo);
            if (d == null) return null;
            Bitmap out = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            d.setBounds(0, 0, 512, 512);
            d.draw(c);
            waveBmp = out;
            return out;
        } catch (Throwable th) {
            return null;
        }
    }

    private PendingIntent serviceIntent(String action, int req) {
        return PendingIntent.getService(this, req, new Intent(this, PlaybackService.class).setAction(action), PI_FLAGS);
    }

    private void stopByUser() {
        stoppedByUser = true;
        curPlaying = false;
        curFlow = false;
        MainActivity.runJs("window.__dmPause && __dmPause()");
        try {
            if (wl.isHeld()) wl.release();
        } catch (Throwable ignored) {
        }
        MediaSession s = session;
        if (s != null) {
            try {
                s.setActive(false);
            } catch (Throwable ignored) {
            }
        }
        try {
            stopForeground(true);
        } catch (Throwable ignored) {
        }
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIF_ID);
        } catch (Throwable ignored) {
        }
        try {
            stopSelf();
        } catch (Throwable ignored) {
        }
        Bypass.onHolderStateChanged();
    }

    @Override
    public void onDestroy() {
        MediaSession s = session;
        if (s != null) {
            s.setActive(false);
            s.release();
            session = null;
        }
        instanceRef = null;
        if (wl != null && wl.isHeld()) wl.release();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ like

    /** Heart in the notification / app window: flips instantly, then tells the page and verifies. */
    private static void likeCurrent() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastLikeAt < 300) return;
        lastLikeAt = now;
        curLiked = !curLiked;
        likeLockUntil = now + 2500;                       // the page needs a moment to catch up
        Context ctx = DmApp.get() != null ? DmApp.get() : appCtx;
        try {
            if (ctx != null) prefs(ctx).edit().putBoolean("liked_" + curVid, curLiked).apply();
        } catch (Throwable ignored) {
        }
        PlaybackService s = instance();
        if (s != null) s.pushSessionAndNotification(true);
        haptic();
        MainActivity a = MainActivity.get();
        if (a != null) a.runOnUiThread(() -> {
            DmWindow w = a.win;
            if (w != null) w.onLikeChanged();
        });
        WebView w = activeWebRef == null ? null : activeWebRef.get();
        if (w == null) {
            toast(ctx, "Откройте DEMUSIC+, чтобы ставить «Нравится»");
            return;
        }
        UI.post(() -> {
            try {
                w.evaluateJavascript(JS_LIKE_CLICK, (ValueCallback<String>) value -> {
                    if (value == null || !value.contains("clicked")) {
                        toast(ctx, "Кнопка «Нравится» не найдена на странице");
                        likeLockUntil = 0;
                        return;
                    }
                    UI.postDelayed(() -> queryLikeState(w, 0), 700L);
                });
            } catch (Throwable th) {
                toast(ctx, "Не удалось нажать «Нравится»: " + DlHelper.text(th));
                likeLockUntil = 0;
            }
        });
    }

    private static void haptic() {
        try {
            Context ctx = appCtx != null ? appCtx : DmApp.get();
            if (ctx == null) return;
            Vibrator v = (Vibrator) ctx.getSystemService(VIBRATOR_SERVICE);
            if (v == null || !v.hasVibrator()) return;
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(18L, VibrationEffect.DEFAULT_AMPLITUDE));
            else v.vibrate(18L);
        } catch (Throwable ignored) {
        }
    }

    private static void queryLikeState(final WebView w, final int attempt) {
        try {
            w.evaluateJavascript(JS_LIKE_STATE, (ValueCallback<String>) value -> {
                String v = value == null ? "null" : value.replace("\"", "").replace("'", "").trim();
                if ("true".equals(v)) {
                    applyLiked(true);
                } else if ("false".equals(v)) {
                    applyLiked(false);
                } else if (attempt < 2) {
                    UI.postDelayed(() -> queryLikeState(w, attempt + 1), 900L);
                } else {
                    // Page did not tell us: keep the optimistic state; the next page report will correct it.
                    likeLockUntil = 0;
                }
            });
        } catch (Throwable th) {
            likeLockUntil = 0;
        }
    }

    private static void applyLiked(boolean liked) {
        if (liked != curLiked) {
            curLiked = liked;
            MainActivity a = MainActivity.get();
            if (a != null) a.runOnUiThread(() -> {
                DmWindow w = a.win;
                if (w != null) w.onLikeChanged();
            });
        }
        PlaybackService s = instance();
        if (s != null) {
            try {
                prefs(s).edit().putBoolean("liked_" + curVid, liked).apply();
            } catch (Throwable ignored) {
            }
            s.pushSessionAndNotification(true);
        }
    }

    private static final String JS_LIKE_SELS = "['ytmusic-player-bar like-button-view-model button','ytmusic-player-bar ytm-like-button-renderer button','ytmusic-player-bar #like-button','like-button-view-model button','ytm-like-button-renderer button','#like-button','ytmusic-player-bar button[aria-label=\"Нравится\"]','ytmusic-player-bar button[aria-label=\"Like\"]','ytmusic-player-bar button[aria-label=\"Мне нравится\"]','button[aria-label*=\"Убрать\" i]','button[aria-label*=\"Remove like\" i]']";
    private static final String JS_LIKE_CLICK = "(function(){try{var sels=" + JS_LIKE_SELS + ";for(var i=0;i<sels.length;i++){var b=document.querySelector(sels[i]);if(!b)continue;b.click();return 'clicked';}return 'none';}catch(e){return 'none';}})()";
    private static final String JS_LIKE_STATE = "(function(){try{var sels=" + JS_LIKE_SELS + ";for(var i=0;i<sels.length;i++){var b=document.querySelector(sels[i]);if(!b)continue;var p=b.getAttribute('aria-pressed');if(p==='true')return 'true';if(p==='false')return 'false';var l=(b.getAttribute('aria-label')||'').toLowerCase();if(l.indexOf('убрать')>=0||l.indexOf('remove like')>=0||l.indexOf('unlike')>=0)return 'true';if(l.indexOf('нравится')>=0||l.indexOf('like')>=0)return 'false';}return 'null';}catch(e){return 'null';}})()";

    private final class SessionCallback extends MediaSession.Callback {
        @Override
        public void onPlay() {
            PlaybackService.playAttempt();
            MainActivity.runJs("window.__dmPlay && __dmPlay()");
        }

        @Override
        public void onPause() {
            MainActivity.runJs("window.__dmPause && __dmPause()");
        }

        @Override
        public void onSkipToNext() {
            MainActivity.runJs("window.__dmNext && __dmNext()");
        }

        @Override
        public void onSkipToPrevious() {
            MainActivity.runJs("window.__dmPrev && __dmPrev()");
        }

        @Override
        public void onSeekTo(long pos) {
            if (pos < 0) pos = 0;
            MainActivity.runJs("window.__dmSeek && __dmSeek(" + pos + ")");
        }

        @Override
        public void onCustomAction(String action, Bundle extras) {
            if (LOGO_ACTION.equals(action)) stopByUser();
            else if (LIKE_ACTION.equals(action)) likeCurrent();
        }

        @Override
        public void onStop() {
            stopByUser();
        }
    }

    public static class ActionReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            String js = intent.getStringExtra("js");
            if (js != null) MainActivity.runJs(js);
        }
    }
}
