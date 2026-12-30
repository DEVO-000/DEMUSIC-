package app.demusic;

import android.webkit.CookieManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Direct YouTube access the way YoutubeExplode (the engine behind PackJC/YoutubeToMP3) does it —
 * no yt-dlp, no Python: a fresh visitor id from sw.js_data, the player answer from the InnerTube
 * clients VISIONOS -> ANDROID -> ANDROID_VR -> ANDROID (with the public key), then plain HTTP
 * downloads of the audio streams. Every request goes through {@link DmNet} (bypass engine first).
 */
final class YtDirect {
    private YtDirect() {
    }

    static final String IT_KEY = "AIzaSyA8eiZmM1FaDVjRy-df2KTyQ_vz_yYM39w";
    private static final String PLAYER = "https://www.youtube.com/youtubei/v1/player";
    private static final String UA_SW = "com.google.android.youtube/20.10.38 (Linux; U; ANDROID 11) gzip";
    private static final String UA_VISION = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15";
    private static final String UA_ANDROID = "com.google.android.youtube/21.26.364 (Linux; U; Android 11) gzip";
    private static final String UA_VR = "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip";
    private static final String UA_ANDROID_KEY = "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip";
    private static volatile String visitorData = "";
    private static volatile long visitorAt;

    /** One adaptive stream with a plain (progressive) URL. */
    static final class Stream {
        final int itag;
        final String url;
        final String mime;
        final String container;     // "m4a" / "webm" / "mp4"
        final String audioCodec;
        final String videoCodec;
        final long bitrate;
        long contentLength;
        final int width;
        final int height;
        final boolean defaultLanguage;
        final String languageCode;
        String qualityLabel;

        Stream(JSONObject f) {
            itag = f.optInt("itag", 0);
            url = f.optString("url", "");
            mime = f.optString("mimeType", "");
            String base = mime.contains(";") ? mime.substring(0, mime.indexOf(';')) : mime;
            container = base.contains("mp4") ? (base.startsWith("audio") ? "m4a" : "mp4") : base.contains("webm") ? "webm" : "bin";
            audioCodec = f.optString("audioCodec", "");
            videoCodec = f.optString("videoCodec", "");
            bitrate = f.optLong("averageBitrate", f.optLong("bitrate", 0L));
            contentLength = f.optLong("contentLength", -1L);
            width = f.optInt("width", 0);
            height = f.optInt("height", 0);
            JSONObject track = f.optJSONObject("audioTrack");
            defaultLanguage = track == null || track.optBoolean("audioIsDefault", true);
            languageCode = track == null ? "" : track.optString("id", "");
            qualityLabel = f.optString("qualityLabel", "");
        }

        /** A stream described by the page (already a plain URL). */
        Stream(int itag, String url, String container, long bitrate, long len) {
            this.itag = itag;
            this.url = url;
            this.mime = "audio/" + container;
            this.container = container;
            this.audioCodec = "audio";
            this.videoCodec = "";
            this.bitrate = bitrate;
            this.contentLength = len;
            this.width = 0;
            this.height = 0;
            this.defaultLanguage = true;
            this.languageCode = "";
            this.qualityLabel = "";
        }

        boolean audio() {
            return !audioCodec.isEmpty() && videoCodec.isEmpty();
        }

        boolean videoOnly() {
            return !videoCodec.isEmpty() && audioCodec.isEmpty();
        }

        boolean muxed() {
            return !videoCodec.isEmpty() && !audioCodec.isEmpty();
        }

        boolean aac() {
            return "m4a".equals(container);
        }
    }

    /** Player answer for one video: metadata plus the streams that have a downloadable URL. */
    static final class Info {
        String videoId;
        String title = "";
        String author = "";
        String channelSubs = "";
        long lengthSeconds;
        String status = "";
        String reason = "";
        String client = "";
        final List<Stream> audio = new ArrayList<>();
        final List<Stream> video = new ArrayList<>();
        String coverUrl = "";

        /** Audio streams of the original language, best first. */
        List<Stream> audioOriginal() {
            List<Stream> out = new ArrayList<>();
            for (Stream s : audio) if (s.defaultLanguage) out.add(s);
            return out.isEmpty() ? audio : out;
        }

        /** The reference app's choice: AAC when wanted, otherwise the highest bitrate. */
        Stream pickAudio(boolean preferAac) {
            List<Stream> all = audioOriginal();
            List<Stream> aac = new ArrayList<>();
            for (Stream s : all) if (s.aac()) aac.add(s);
            List<Stream> choices = preferAac && !aac.isEmpty() ? aac : all;
            Stream best = null;
            for (Stream s : choices) if (best == null || s.bitrate > best.bitrate) best = s;
            return best;
        }

        Stream pickVideo(int maxHeight) {
            Stream best = null;
            for (Stream s : video) {
                if (s.videoOnly() && s.height > 0 && s.height <= maxHeight && (best == null || s.height > best.height)) best = s;
            }
            if (best == null) {
                for (Stream s : video) if (s.muxed() && (best == null || s.height > best.height)) best = s;
            }
            return best;
        }
    }

    static class Unplayable extends Exception {
        final String status;

        Unplayable(String status, String reason) {
            super(reason);
            this.status = status;
        }
    }

    // ------------------------------------------------------------------ requests

    private static Map<String, String> headers(String ua, boolean cookies) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("User-Agent", ua);
        h.put("Accept-Language", "en-US,en;q=0.9");
        if (cookies) {
            try {
                String c = CookieManager.getInstance().getCookie("https://www.youtube.com");
                if (c != null && !c.trim().isEmpty()) h.put("Cookie", c);
            } catch (Throwable ignored) {
            }
        }
        return h;
    }

    /** A fresh visitor id (YoutubeExplode: sw.js_data, field [0][2][0][0][13]). */
    static String visitor(boolean fresh) throws Exception {
        long now = System.currentTimeMillis();
        String v = visitorData;
        if (!fresh && !v.isEmpty() && now - visitorAt < 6 * 3600 * 1000L) return v;
        Map<String, String> h = headers(UA_SW, false);
        h.put("Accept", "application/json");
        byte[] body = DmNet.getBytes("https://www.youtube.com/sw.js_data", h, 4 * 1024 * 1024);
        String s = new String(body, StandardCharsets.UTF_8);
        if (s.startsWith(")]}'")) s = s.substring(4);
        while (!s.isEmpty() && Character.isWhitespace(s.charAt(0))) s = s.substring(1);
        JSONArray root = new JSONArray(s);
        String found = root.optJSONArray(0).optJSONArray(2).optJSONArray(0).optJSONArray(0).optString(13, "");
        if (found.isEmpty()) throw new Exception("visitor data not found");
        visitorData = found;
        visitorAt = now;
        return found;
    }

    private static JSONObject player(String videoId, String clientName, String clientVersion, String ua, boolean withKey, boolean visitor, String vis, boolean cookies, JSONObject extraClient) throws Exception {
        JSONObject client = new JSONObject();
        client.put("clientName", clientName);
        client.put("clientVersion", clientVersion);
        client.put("hl", "en");
        client.put("gl", "US");
        if (visitor && vis != null) client.put("visitorData", vis);
        if (extraClient != null) {
            java.util.Iterator<String> it = extraClient.keys();
            while (it.hasNext()) {
                String k = it.next();
                client.put(k, extraClient.get(k));
            }
        }
        JSONObject body = new JSONObject();
        body.put("context", new JSONObject().put("client", client));
        body.put("videoId", videoId);
        body.put("contentCheckOk", true);
        body.put("racyCheckOk", true);
        Map<String, String> h = headers(ua, cookies);
        h.put("Content-Type", "application/json");
        if (withKey) h.put("X-YouTube-Client-Name", "3");
        if (withKey) h.put("X-YouTube-Client-Version", clientVersion);
        String url = PLAYER + (withKey ? "?key=" + IT_KEY + "&prettyPrint=false" : "?prettyPrint=false");
        byte[] resp = DmNet.postBytes(url, body.toString().getBytes(StandardCharsets.UTF_8), "application/json", h, 8 * 1024 * 1024);
        return new JSONObject(new String(resp, StandardCharsets.UTF_8));
    }

    private static void fill(Info info, JSONObject root, String clientName) {
        JSONObject status = root.optJSONObject("playabilityStatus");
        info.status = status == null ? "" : status.optString("status", "");
        info.reason = status == null ? "" : status.optString("reason", "");
        info.client = clientName;
        JSONObject vd = root.optJSONObject("videoDetails");
        if (vd != null) {
            info.title = vd.optString("title", "");
            info.author = vd.optString("author", "");
            info.lengthSeconds = vd.optLong("lengthSeconds", 0L);
            JSONArray thumbs = vd.optJSONArray("thumbnail");
            if (thumbs != null && thumbs.length() > 0) {
                JSONObject last = thumbs.optJSONObject(thumbs.length() - 1);
                if (last != null) info.coverUrl = last.optString("url", "");
            }
        }
        JSONObject micro = root.optJSONObject("microformat");
        JSONObject pfr = micro == null ? null : micro.optJSONObject("playerMicroformatRenderer");
        if (pfr != null && info.lengthSeconds == 0) info.lengthSeconds = pfr.optLong("lengthSeconds", 0L);
        JSONObject sd = root.optJSONObject("streamingData");
        JSONArray adaptive = sd == null ? null : sd.optJSONArray("adaptiveFormats");
        JSONArray formats = sd == null ? null : sd.optJSONArray("formats");
        for (JSONArray arr : new JSONArray[]{adaptive, formats}) {
            if (arr == null) continue;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject f = arr.optJSONObject(i);
                if (f == null) continue;
                Stream s = new Stream(f);
                if (s.url.isEmpty() || s.itag == 0) continue;      // SABR-only streams have no URL
                if (s.audio()) info.audio.add(s);
                else if (!s.videoCodec.isEmpty()) info.video.add(s);
            }
        }
    }

    /** Player answer from the first client that can play the video. */
    static Info resolve(String videoId) throws Exception {
        return resolve(videoId, true);
    }

    static Info resolve(String videoId, boolean cookies) throws Exception {
        String vis;
        try {
            vis = visitor(false);
        } catch (Throwable th) {
            vis = null;
        }
        Unplayable last = null;
        JSONObject visionExtra = new JSONObject();
        visionExtra.put("deviceMake", "Apple");
        visionExtra.put("deviceModel", "RealityDevice17,1");
        visionExtra.put("osName", "visionOS");
        visionExtra.put("osVersion", "26.5.23O471");
        JSONObject androidExtra = new JSONObject();
        androidExtra.put("androidSdkVersion", 30);
        androidExtra.put("osName", "Android");
        androidExtra.put("osVersion", "11");
        Object[][] plan = {
                {"VISIONOS", "1.02", UA_VISION, false, true, visionExtra},
                {"ANDROID", "21.26.364", UA_ANDROID, false, true, androidExtra},
                {"ANDROID_VR", "1.60.19", UA_VR, false, false, null},
                {"ANDROID", "20.10.38", UA_ANDROID_KEY, true, false, null},
        };
        for (boolean withCookies : new boolean[]{cookies, false}) {
            for (Object[] step : plan) {
                Info info = new Info();
                info.videoId = videoId;
                try {
                    JSONObject root = player(videoId, (String) step[0], (String) step[1], (String) step[2], (Boolean) step[3], (Boolean) step[4], vis, withCookies, (JSONObject) step[5]);
                    fill(info, root, (String) step[0]);
                } catch (Throwable th) {
                    DlHelper.noteError(th);
                    continue;
                }
                if ("OK".equals(info.status) && (!info.audio.isEmpty() || !info.video.isEmpty())) return info;
                last = new Unplayable(info.status, info.reason);
                if ("ERROR".equals(info.status) && info.reason.toLowerCase(Locale.US).contains("removed")) break;
            }
            if (last != null && !"LOGIN_REQUIRED".equals(last.status)) break;
        }
        if (last != null) throw new Unplayable(last.status, last.getMessage());
        throw new Exception("YouTube не ответил");
    }

    /** Video metadata only (title/author/cover) — any client, playable or not. */
    static Info meta(String videoId) throws Exception {
        Info info = resolve(videoId);
        return info;
    }

    /** Content length of a stream: from the metadata, or a HEAD/Range request. */
    static long length(Stream s) {
        if (s.contentLength > 0) return s.contentLength;
        try {
            DmNet.Resp r = DmNet.get(s.url + "&range=0-0", false, streamHeaders(), 15000, 20000);
            try {
                String cr = r.header("content-range");
                if (cr != null && cr.contains("/")) {
                    String total = cr.substring(cr.indexOf('/') + 1).trim();
                    s.contentLength = Long.parseLong(total);
                } else if (r.total > 0) {
                    s.contentLength = r.total;
                }
                return s.contentLength;
            } finally {
                r.close();
            }
        } catch (Throwable th) {
            DlHelper.noteError(th);
            return -1;
        }
    }

    static Map<String, String> streamHeaders() {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("User-Agent", UA_ANDROID);
        return h;
    }

    static String coverUrl(String videoId) {
        return "https://i.ytimg.com/vi/" + videoId + "/maxresdefault.jpg";
    }

    static String coverFallbackUrl(String videoId) {
        return "https://i.ytimg.com/vi/" + videoId + "/mqdefault.jpg";
    }
}
