package app.demusic;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.telephony.TelephonyManager;
import androidx.webkit.ProxyConfig;
import androidx.webkit.ProxyController;
import androidx.webkit.WebViewFeature;
import app.velamirel.client.core.VelaNative;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

/* JADX INFO: loaded from: classes2.dex */
public final class Bypass {
    public static final String DIRECT = "direct";
    public static final String HOST = "127.0.0.1";
    private static final long IDLE_STOP_DELAY_MS = 15000;
    public static final int PORT = 1080;
    private static final String SPEC_PREFIX = "vela:";
    private static final long TICK_MS = 2500;
    private static final String TRIPLETS_FILE = "autopilot_triplets.tsv";
    private static final int[] PORT_HINTS = {24731, 24732, 24733, 24734, 24735, 24736};
    private static final Executor DIRECT_EXECUTOR = new Executor() { // from class: app.demusic.Bypass.1
        @Override // java.util.concurrent.Executor
        public void execute(Runnable runnable) {
            runnable.run();
        }
    };
    private static final Object ENGINE_LOCK = new Object();
    private static final Object AUTO_LOCK = new Object();
    private static final Object TICK_LOCK = new Object();
    private static final AtomicBoolean TICKING = new AtomicBoolean(false);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Random RANDOM = new Random();
    private static volatile boolean running = false;
    private static volatile int port = 0;
    private static volatile int chosenPort = 0;
    private static volatile String activeLabel = "—";
    private static volatile String activeArgs = "";
    private static volatile int activePreset = 0;
    private static volatile boolean activeAutopilot = false;
    private static volatile boolean activeHostCache = true;
    private static volatile boolean activeCustom = false;
    private static volatile String lastError = null;
    private static volatile String autoState = "idle";
    private static volatile String autoLabel = "";
    private static volatile String autoDiagnosis = "";
    private static volatile boolean recommendWarp = false;
    private static volatile long autoHandshakeMs = 0;
    private static volatile long autoScoreBps = 0;
    private static volatile boolean autoFromCache = false;
    private static volatile long lastTickAt = 0;
    private static volatile long startedAt = 0;
    private static volatile long telTotal = 0;
    private static volatile long telOk = 0;
    private static volatile long telReset = 0;
    private static volatile long telZeroEof = 0;
    private static volatile long telSynTimeouts = 0;
    private static volatile long telThrottled = 0;
    private static volatile boolean appForeground = true;
    private static volatile boolean autoStopped = false;
    private static volatile String autoStoppedArgs = null;
    private static volatile String autoStoppedLabel = null;
    private static final Runnable IDLE_CHECK = new Runnable() { // from class: app.demusic.Bypass.2
        @Override // java.lang.Runnable
        public void run() {
            Bypass.idleCheck();
        }
    };
    private static Boolean proxyApplied = null;
    private static final String[] PROBE_URLS = {"https://music.youtube.com/generate_204", "https://www.youtube.com/generate_204", "https://redirector.googlevideo.com/report_mapping"};

    private Bypass() {
    }

    public static final class Preset {
        private final String args;
        private final String id;
        private final String label;

        public Preset(String str, String str2, String str3) {
            this.id = str;
            this.label = str2;
            this.args = str3;
        }

        public String getId() {
            return this.id;
        }

        public String getLabel() {
            return this.label;
        }

        public String getArgs() {
            return this.args;
        }
    }

    public static final class ProbeResult {
        private final long latencyMs;
        private final int okCount;
        private final int total;

        public ProbeResult(int i, int i2, long j) {
            this.okCount = i;
            this.total = i2;
            this.latencyMs = j;
        }

        public int getOkCount() {
            return this.okCount;
        }

        public int getTotal() {
            return this.total;
        }

        public long getLatencyMs() {
            return this.latencyMs;
        }

        public int getPercent() {
            if (this.total > 0) {
                return (this.okCount * 100) / this.total;
            }
            return 0;
        }
    }

    static final class Spec {
        int preset = 0;
        String presetName = "auto_balanced";
        String method = "auto";
        boolean autopilot = true;
        boolean hostCache = true;
        boolean anti16kb = false;
        boolean dropSack = false;
        boolean custom = false;

        Spec() {
        }

        static Spec parse(String str) {
            Spec spec = new Spec();
            if (str == null) {
                return spec;
            }
            String strTrim = str.trim();
            if (strTrim.startsWith(Bypass.SPEC_PREFIX)) {
                String strSubstring = strTrim.substring(Bypass.SPEC_PREFIX.length());
                for (String str2 : strSubstring.split("[;\\n]")) {
                    String strTrim2 = str2.trim();
                    int iIndexOf = strTrim2.indexOf(61);
                    if (iIndexOf > 0) {
                        String lowerCase = strTrim2.substring(0, iIndexOf).trim().toLowerCase(Locale.US);
                        String strTrim3 = strTrim2.substring(iIndexOf + 1).trim();
                        if ("preset".equals(lowerCase)) {
                            spec.presetName = strTrim3.toLowerCase(Locale.US);
                            spec.preset = Bypass.presetCode(spec.presetName);
                        } else if ("method".equals(lowerCase)) {
                            spec.method = strTrim3.toLowerCase(Locale.US);
                        } else if ("autopilot".equals(lowerCase)) {
                            spec.autopilot = isOn(strTrim3, spec.autopilot);
                        } else if ("hostcache".equals(lowerCase)) {
                            spec.hostCache = isOn(strTrim3, spec.hostCache);
                        } else if ("anti16kb".equals(lowerCase)) {
                            spec.anti16kb = isOn(strTrim3, spec.anti16kb);
                        } else if ("dropsack".equals(lowerCase)) {
                            spec.dropSack = isOn(strTrim3, spec.dropSack);
                        }
                    }
                }
                if (!"auto".equals(spec.method) && !"on".equals(partValue(strSubstring, "autopilot"))) {
                    spec.autopilot = false;
                }
                return spec;
            }
            if (strTrim.length() == 0) {
                return spec;
            }
            spec.custom = true;
            spec.method = strTrim;
            spec.autopilot = false;
            return spec;
        }

        private static String partValue(String str, String str2) {
            for (String str3 : str.split("[;\\n]")) {
                String strTrim = str3.trim();
                if (strTrim.length() > str2.length() + 1 && strTrim.substring(0, str2.length()).equalsIgnoreCase(str2) && strTrim.charAt(str2.length()) == '=') {
                    return strTrim.substring(str2.length() + 1).trim().toLowerCase(Locale.US);
                }
            }
            return "";
        }

        private static boolean isOn(String str, boolean z) {
            if ("on".equals(str) || "1".equals(str) || "true".equals(str) || "yes".equals(str)) {
                return true;
            }
            if ("off".equals(str) || "0".equals(str) || "false".equals(str) || "no".equals(str)) {
                return false;
            }
            return z;
        }

        int effectivePreset(boolean z) {
            if (z && !this.custom) {
                return this.preset;
            }
            if (this.anti16kb || this.dropSack) {
                return 3;
            }
            if (this.custom && this.method.contains("--drop-sack")) {
                return 3;
            }
            if ("hostfakesplit".equals(this.method)) {
                return 2;
            }
            if ("multisplit".equals(this.method)) {
                return !this.hostCache ? 1 : 0;
            }
            return this.preset;
        }

        String toJson() throws Exception {
            JSONObject jSONObject = new JSONObject();
            jSONObject.put("dpiOverridesOnly", true);
            if (this.custom) {
                jSONObject.put("dpiMethod", this.method);
                jSONObject.put("dpiTlsRec", this.hostCache);
                jSONObject.put("dpiAnti16kb", this.anti16kb);
                jSONObject.put("dpiDropSack", this.dropSack);
            } else {
                if (this.autopilot) {
                    jSONObject.put("dpiMethod", "auto" + (this.hostCache ? ";host_cache" : ";no_host_cache"));
                    jSONObject.put("dpiTlsRec", true);
                    jSONObject.put("dpiAnti16kb", false);
                    jSONObject.put("dpiDropSack", false);
                } else {
                    jSONObject.put("dpiMethod", this.method + (this.hostCache ? ";host_cache" : ";no_host_cache"));
                    jSONObject.put("dpiTlsRec", this.hostCache);
                    jSONObject.put("dpiAnti16kb", this.anti16kb);
                    jSONObject.put("dpiDropSack", this.dropSack);
                }
            }
            jSONObject.put("dpiCustomArgs", "");
            return jSONObject.toString();
        }
    }

    static int presetCode(String str) {
        if ("mobile_lte".equals(str)) {
            return 1;
        }
        if ("home_isp".equals(str)) {
            return 2;
        }
        if ("aggressive_16kb".equals(str)) {
            return 3;
        }
        return 0;
    }

    public static String getActiveArgs() {
        return activeArgs;
    }

    public static String getActiveLabel() {
        return activeLabel;
    }

    public static String getLastError() {
        return lastError;
    }

    public static int getPort() {
        int i = port;
        return i > 0 ? i : PORT;
    }

    public static boolean isAutopilotOn() {
        return activeAutopilot;
    }

    public static String getAutopilotState() {
        return autoState;
    }

    public static String getAutopilotLabel() {
        return autoLabel;
    }

    public static String getAutopilotDiagnosis() {
        return autoDiagnosis;
    }

    public static boolean isRecommendWarp() {
        return recommendWarp;
    }

    public static String getStatusText() {
        if (!running) {
            return "Прямое соединение";
        }
        if (activeCustom) {
            return "Свои флаги · VelaMirel";
        }
        if (!activeAutopilot) {
            return activeLabel + " · вручную";
        }
        String str = autoState;
        String strTrim = "";
        String str2 = str == null ? "" : autoState;
        if (autoLabel != null) {
            strTrim = autoLabel.trim();
        }
        if (strTrim.length() > 0 && !"null".equals(strTrim)) {
            return "Автопилот: " + pretty(strTrim);
        }
        if ("probing".equals(str2) || "baseline_captured".equals(str2)) {
            return "Автопилот: подбор стратегии…";
        }
        if ("tspu_hard_block".equals(str2) || "tspu_throttled_16kb".equals(str2) || "regional_whitelist".equals(str2)) {
            return "Автопилот: сеть режет трафик (ТСПУ)";
        }
        if ("offline".equals(str2)) {
            return "Автопилот: нет сети";
        }
        return "Автопилот: " + activeLabel;
    }

    private static String pretty(String str) {
        if (str.startsWith("synth_")) {
            str = str.substring(6);
        }
        if (str.startsWith("auto_")) {
            str = str.substring(5);
        }
        return str.replace('_', ' ');
    }

    public static List<Preset> getPresets(Context context) {
        return RemoteStrategies.load(context);
    }

    public static List<String> sanitizeArgs(String str) {
        return RemoteStrategies.sanitizeTokens(str);
    }

    public static boolean restart(Context context, String str, String str2) {
        Context applicationContext = context == null ? null : context.getApplicationContext();
        Spec spec = Spec.parse(str);
        boolean z = true;
        boolean zWaitUntilReady = false;
        if (spec.custom && str != null && str.trim().length() == 0) {
            spec.custom = false;
            spec.method = "auto";
            spec.autopilot = true;
        }
        boolean z2 = str != null && DIRECT.equals(str.trim());
        synchronized (ENGINE_LOCK) {
            stopLocked();
            autoStopped = false;
            if (!z2 && applicationContext != null) {
                if (!VelaNative.load()) {
                    lastError = "Движок VelaMirel не загрузился (нужен arm64)";
                    running = false;
                    return false;
                }
                boolean zIsCellular = isCellular(applicationContext);
                try {
                    int iConfigureDpi = VelaNative.configureDpi(spec.toJson());
                    if (iConfigureDpi != 0) {
                        lastError = "VelaMirel: конфигурация отклонена (код " + iConfigureDpi + ")";
                        return false;
                    }
                    int iPickPort = pickPort();
                    int iEffectivePreset = spec.effectivePreset(spec.autopilot);
                    int iStartDpiProxy = VelaNative.startDpiProxy(HOST, iPickPort, iEffectivePreset, zIsCellular);
                    if (iStartDpiProxy <= 0) {
                        chosenPort = 0;
                        iStartDpiProxy = VelaNative.startDpiProxy(HOST, pickPort(), iEffectivePreset, zIsCellular);
                    }
                    if (iStartDpiProxy <= 0) {
                        lastError = "VelaMirel: не удалось запустить прокси (код " + iStartDpiProxy + ")";
                        return false;
                    }
                    chosenPort = iStartDpiProxy;
                    port = iStartDpiProxy;
                    running = true;
                    startedAt = System.currentTimeMillis();
                    lastTickAt = startedAt;
                    lastError = null;
                    activeArgs = str;
                    activeLabel = (str2 == null || str2.length() == 0) ? "VelaMirel" : str2;
                    activePreset = iEffectivePreset;
                    if (!spec.autopilot || spec.custom) {
                        z = false;
                    }
                    activeAutopilot = z;
                    activeHostCache = spec.hostCache;
                    activeCustom = spec.custom;
                    autoLabel = "";
                    autoDiagnosis = "";
                    autoState = activeAutopilot ? "probing" : "idle";
                    recommendWarp = false;
                    telThrottled = 0L;
                    telSynTimeouts = 0L;
                    telZeroEof = 0L;
                    telReset = 0L;
                    telOk = 0L;
                    telTotal = 0L;
                    if (activeAutopilot) {
                        startAutopilotLocked(applicationContext, iEffectivePreset, zIsCellular, false);
                    } else {
                        synchronized (AUTO_LOCK) {
                            VelaNative.cancelAutopilot();
                        }
                    }
                    startTickerLocked(applicationContext);
                    try {
                        zWaitUntilReady = waitUntilReady(TICK_MS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    if (zWaitUntilReady && applicationContext != null) {
                        TimeStrategy.remember(applicationContext, str, str2);
                    }
                    return zWaitUntilReady;
                } catch (Throwable th) {
                    lastError = "Ошибка конфигурации: " + th.getMessage();
                    return false;
                }
            }
            return false;
        }
    }

    private static int pickPort() {
        int i = chosenPort;
        if (i > 0 && i != 1080 && isPortFree(i)) {
            return i;
        }
        for (int i2 = 0; i2 < PORT_HINTS.length; i2++) {
            if (isPortFree(PORT_HINTS[i2])) {
                return PORT_HINTS[i2];
            }
        }
        for (int i3 = 0; i3 < 24; i3++) {
            int iNextInt = RANDOM.nextInt(20000) + 20000;
            if (iNextInt != 1080 && isPortFree(iNextInt)) {
                return iNextInt;
            }
        }
        return PORT;
    }

    private static boolean isPortFree(int i) {
        ServerSocket ss;
        try {
            ss = new ServerSocket();
        } catch (IOException e) {
            return false;
        }
        try {
            ss.setReuseAddress(false);
            ss.bind(new InetSocketAddress(HOST, i), 1);
            return true;
        } catch (IOException e) {
            return false;
        } finally {
            try {
                ss.close();
            } catch (IOException ignored) {
            }
        }
    }

    public static boolean reloadPreset(Context context, int i, boolean z) {
        if (!running) {
            return false;
        }
        synchronized (AUTO_LOCK) {
            VelaNative.reloadDpiProxy(i, z);
        }
        activePreset = i;
        return true;
    }

    public static boolean rescanAutopilot(Context context, boolean z) {
        Context applicationContext = context == null ? null : context.getApplicationContext();
        if (applicationContext == null || !running) {
            return false;
        }
        synchronized (ENGINE_LOCK) {
            if (!running) {
                return false;
            }
            boolean zIsCellular = isCellular(applicationContext);
            activeAutopilot = !activeCustom;
            if (!activeAutopilot) {
                return false;
            }
            startAutopilotLocked(applicationContext, activePreset, zIsCellular, z);
            return true;
        }
    }

    private static void startAutopilotLocked(Context context, int i, boolean z, boolean z2) {
        if (!VelaNative.isLoaded()) {
            return;
        }
        try {
            File file = new File(context.getFilesDir(), TRIPLETS_FILE);
            String str = z ? "standalone_cell" : "standalone_wifi";
            String strIspAsn = ispAsn(context, z);
            synchronized (AUTO_LOCK) {
                VelaNative.startAutopilotProbe(file.getAbsolutePath(), str, strIspAsn, z, i, z2);
                parseAuto(VelaNative.tickAutopilot(false, true));
            }
            lastTickAt = System.currentTimeMillis();
        } catch (Throwable th) {
            lastError = "Автопилот: " + th.getMessage();
        }
    }

    private static void startTickerLocked(final Context context) {
        synchronized (TICK_LOCK) {
            if (TICKING.get()) {
                return;
            }
            TICKING.set(true);
            Thread thread = new Thread(new Runnable() { // from class: app.demusic.Bypass.3
                @Override // java.lang.Runnable
                public void run() {
                    Bypass.tickerLoop(context);
                }
            }, "demusic-vela-tick");
            thread.setDaemon(true);
            thread.setPriority(1);
            thread.start();
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static void tickerLoop(Context context) {
        boolean z;
        while (true) {
            try {
                Thread.sleep(TICK_MS);
                synchronized (TICK_LOCK) {
                    if (!running) {
                        TICKING.set(false);
                        return;
                    }
                }
                try {
                    PowerManager powerManager = (PowerManager) context.getSystemService("power");
                    z = powerManager == null || powerManager.isInteractive();
                } catch (Throwable th) {
                    z = true;
                }
                if (z) {
                    if (activeAutopilot) {
                        synchronized (AUTO_LOCK) {
                            try {
                                parseAuto(VelaNative.tickAutopilot(false, true));
                            } catch (Throwable th2) {
                                throw th2;
                            }
                        }
                        lastTickAt = System.currentTimeMillis();
                    }
                    parseTelemetry(VelaNative.dpiTelemetryJson());
                }
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private static void parseAuto(String str) {
        String str2 = "";
        if (str == null || str.length() == 0) {
            return;
        }
        try {
            JSONObject jSONObject = new JSONObject(str);
            String strOptString = jSONObject.optString("state", "");
            if (strOptString.length() > 0) {
                autoState = strOptString;
            }
            String strOptString2 = jSONObject.optString("activeLabel", "");
            if (strOptString2.length() > 0 && !"null".equals(strOptString2)) {
                autoLabel = strOptString2;
            }
            String strOptString3 = jSONObject.optString("diagnosis", "");
            if (strOptString3 != null) {
                str2 = strOptString3;
            }
            autoDiagnosis = str2;
            recommendWarp = jSONObject.optBoolean("recommendWarp", false);
            autoHandshakeMs = jSONObject.optLong("handshakeMs", 0L);
            autoScoreBps = jSONObject.optLong("scoreBps", 0L);
            autoFromCache = jSONObject.optBoolean("fromCache", false);
            rememberAutoResult();
        } catch (Throwable th) {
        }
    }

    /** When the autopilot settles on a concrete manual method with a good score, remember it for this network/time slot. */
    private static void rememberAutoResult() {
        try {
            String st = autoState == null ? "" : autoState;
            if (st.equals("idle") || st.equals("probing") || st.equals("baseline_captured") || st.equals("offline")) return;
            if (st.startsWith("tspu_") || st.equals("regional_whitelist")) return;
            String method = TimeStrategy.bareMethod(autoLabel);
            if (!TimeStrategy.isKnownMethod(method)) return;
            Context ctx = DmApp.get();
            if (ctx == null) return;
            int score;
            if (autoHandshakeMs <= 0) score = 60;
            else if (autoHandshakeMs < 600) score = 100;
            else if (autoHandshakeMs < 1500) score = 80;
            else score = 50;
            if (autoScoreBps > 0) score = Math.min(100, score + 10);
            TimeStrategy.rememberMethod(ctx, method, score);
        } catch (Throwable ignored) {
        }
    }

    private static void parseTelemetry(String str) {
        if (str == null || str.length() == 0) {
            return;
        }
        try {
            JSONObject jSONObject = new JSONObject(str);
            boolean zOptBoolean = jSONObject.optBoolean("running", false);
            int iOptInt = jSONObject.optInt("listenPort", 0);
            if (iOptInt > 0) {
                port = iOptInt;
            }
            telTotal = jSONObject.optLong("totalConns", 0L);
            telOk = jSONObject.optLong("handshakeOk", 0L);
            telReset = jSONObject.optLong("tcpResets", 0L);
            telZeroEof = jSONObject.optLong("zeroEof", 0L);
            telSynTimeouts = jSONObject.optLong("synTimeouts", 0L);
            telThrottled = jSONObject.optLong("throttled16kb", 0L);
            if (!zOptBoolean && running && System.currentTimeMillis() - startedAt > 6000) {
                running = false;
            }
        } catch (Throwable th) {
        }
    }

    public static long getTelemetryOk() {
        return telOk;
    }

    public static long getTelemetryTotal() {
        return telTotal;
    }

    public static String telemetryText() {
        return telOk + "/" + telTotal + " ok, reset=" + telReset + ", eof=" + telZeroEof + ", synTO=" + telSynTimeouts + ", 16kb=" + telThrottled;
    }

    public static synchronized void stop() {
        synchronized (ENGINE_LOCK) {
            stopLocked();
        }
    }

    private static void stopLocked() {
        running = false;
        autoLabel = "";
        autoDiagnosis = "";
        autoState = "idle";
        recommendWarp = false;
        if (VelaNative.isLoaded()) {
            try {
                synchronized (AUTO_LOCK) {
                    VelaNative.cancelAutopilot();
                }
                VelaNative.stopDpiProxy();
            } catch (Throwable th) {
            }
        }
        port = 0;
        activeLabel = "—";
    }

    public static boolean isAlive() {
        return running;
    }

    static boolean alive() {
        return running;
    }

    public static boolean isReady() {
        if (!running) {
            return false;
        }
        int port2 = getPort();
        try {
            Socket socket = new Socket();
            try {
                socket.connect(new InetSocketAddress(HOST, port2), 200);
                try {
                    socket.close();
                    return true;
                } catch (Throwable th) {
                    return true;
                }
            } catch (Throwable th2) {
                try {
                    socket.close();
                } catch (Throwable th3) {
                }
                throw th2;
            }
        } catch (Throwable th4) {
            return false;
        }
    }

    public static boolean waitUntilReady(long j) throws InterruptedException {
        long jCurrentTimeMillis = System.currentTimeMillis() + j;
        while (System.currentTimeMillis() < jCurrentTimeMillis && running) {
            if (isReady()) {
                return true;
            }
            try {
                Thread.sleep(80L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    public static void onAppResumed(Context context) {
        appForeground = true;
        MAIN.removeCallbacks(IDLE_CHECK);
        ensureRunning(context);
    }

    public static void onAppPaused(Context context) {
        appForeground = false;
        scheduleIdleCheck(IDLE_STOP_DELAY_MS);
    }

    public static void onAppDestroyed(Context context) {
        appForeground = false;
        scheduleIdleCheck(3000L);
    }

    public static void onHolderStateChanged() {
        if (!appForeground) {
            scheduleIdleCheck(IDLE_STOP_DELAY_MS);
        }
    }

    /** Starts (or restarts) the engine when needed: after idle stop, or when the network/time slot changed. */
    public static void ensureRunning(Context context) {
        if (context == null) return;
        final Context app = context.getApplicationContext();
        String args;
        String label;
        if (autoStopped) {
            args = TimeStrategy.recallArgs(app);
            label = TimeStrategy.recallLabel(app);
            if (args == null) {
                args = autoStoppedArgs;
                label = autoStoppedLabel;
            }
        } else if (running && TimeStrategy.shouldSwitch(app) && userOnAuto(app)) {
            // The time-of-day slot changed: switch to the strategy remembered for the new slot.
            args = TimeStrategy.recallArgs(app);
            label = TimeStrategy.recallLabel(app);
            if (args == null || args.equals(activeArgs)) {
                TimeStrategy.remember(app, activeArgs, activeLabel);
                return;
            }
        } else {
            return;
        }
        if (args == null || args.trim().length() == 0) return;
        if (label == null) label = "VelaMirel";
        final String fArgs = args;
        final String fLabel = label;
        new Thread(() -> {
            try {
                if (Bypass.restart(app, fArgs, fLabel)) {
                    Bypass.applyProxy(null);
                }
            } catch (Throwable ignored) {
            }
        }, "demusic-vela-resume").start();
    }

    private static boolean userOnAuto(Context context) {
        try {
            String string = context.getSharedPreferences("dm", 0).getString("preset_id", null);
            return string == null || string.length() == 0 || "vela_auto".equals(string);
        } catch (Throwable th) {
            return true;
        }
    }

    private static void scheduleIdleCheck(long j) {
        MAIN.removeCallbacks(IDLE_CHECK);
        MAIN.postDelayed(IDLE_CHECK, j);
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static void idleCheck() {
        if (appForeground) {
            return;
        }
        if (PlaybackService.needsBypass() || DownloadService.needsBypass()) {
            MAIN.postDelayed(IDLE_CHECK, IDLE_STOP_DELAY_MS);
            return;
        }
        synchronized (ENGINE_LOCK) {
            if (running && !autoStopped) {
                autoStoppedArgs = activeArgs;
                autoStoppedLabel = activeLabel;
                stopLocked();
                autoStopped = true;
                clearProxy(null);
            }
        }
    }

    public static ProbeResult probeScore() {
        if (!running) {
            return new ProbeResult(0, 3, Long.MAX_VALUE);
        }
        long total = 0;
        int ok = 0;
        for (String url : PROBE_URLS) {
            long t = System.currentTimeMillis();
            if (probeUrl(url)) {
                ok++;
                total += System.currentTimeMillis() - t;
            }
        }
        return new ProbeResult(ok, PROBE_URLS.length, ok > 0 ? total / ok : Long.MAX_VALUE);
    }

    /** Probes through the running engine only (no direct fallback): "does the bypass work right now?". */
    private static boolean probeUrl(String url) {
        if (!running) return false;
        try {
            DmNet.Resp r = DmNet.get(url, true, null, 2500, 2500);
            try {
                if (r.code >= 200 && r.code < 500) {
                    byte[] b = new byte[256];
                    //noinspection ResultOfMethodCallIgnored
                    r.in.read(b);
                    return true;
                }
                return false;
            } finally {
                r.close();
            }
        } catch (Throwable th) {
            return false;
        }
    }

    public static ProbeResult probeFast() {
        long t = System.currentTimeMillis();
        if (probeUrl(PROBE_URLS[0])) {
            return new ProbeResult(1, 1, System.currentTimeMillis() - t);
        }
        return new ProbeResult(0, 1, Long.MAX_VALUE);
    }

    /** True when the engine is running and answers a probe. */
    public static boolean probeOk() {
        return probeFast().getOkCount() > 0;
    }

    public static boolean isCellular(Context context) {
        try {
            ConnectivityManager connectivityManager = (ConnectivityManager) context.getSystemService("connectivity");
            NetworkCapabilities networkCapabilities = null;
            Network activeNetwork = connectivityManager == null ? null : connectivityManager.getActiveNetwork();
            if (activeNetwork != null) {
                networkCapabilities = connectivityManager.getNetworkCapabilities(activeNetwork);
            }
            return networkCapabilities != null && networkCapabilities.hasTransport(0);
        } catch (Throwable th) {
            return false;
        }
    }

    static String ispAsn(Context context, boolean z) {
        if (!z) {
            return "wifi";
        }
        try {
            Object systemService = context.getSystemService("phone");
            String networkOperator = null;
            TelephonyManager telephonyManager = systemService instanceof TelephonyManager ? (TelephonyManager) systemService : null;
            if (telephonyManager != null) {
                networkOperator = telephonyManager.getNetworkOperator();
            }
            if (networkOperator == null) {
                networkOperator = "";
            }
            String strTrim = networkOperator.trim();
            return strTrim.length() > 0 ? "mccmnc_" + strTrim : "mobile";
        } catch (Throwable th) {
            return "mobile";
        }
    }

    public static void applyProxy(final Runnable runnable) {
        final Handler handler = new Handler(Looper.getMainLooper());
        if (Boolean.TRUE.equals(proxyApplied) && running) {
            handler.post(new Runnable() { // from class: app.demusic.Bypass.5
                @Override // java.lang.Runnable
                public void run() {
                    if (runnable != null) {
                        runnable.run();
                    }
                }
            });
        } else {
            handler.post(new Runnable() { // from class: app.demusic.Bypass.6
                @Override // java.lang.Runnable
                public void run() {
                    if (!Bypass.running || !WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
                        Runnable runnable2 = runnable;
                        if (runnable2 != null) {
                            runnable2.run();
                            return;
                        }
                        return;
                    }
                    try {
                        ProxyController.getInstance().setProxyOverride(new ProxyConfig.Builder().addProxyRule("socks5://127.0.0.1:" + Bypass.getPort()).build(), Bypass.DIRECT_EXECUTOR, new Runnable() { // from class: app.demusic.Bypass.6.1
                            @Override // java.lang.Runnable
                            public void run() {
                                Boolean unused = Bypass.proxyApplied = Boolean.TRUE;
                                if (runnable != null) {
                                    handler.post(runnable);
                                }
                            }
                        });
                    } catch (Throwable th) {
                        Runnable runnable3 = runnable;
                        if (runnable3 != null) {
                            runnable3.run();
                        }
                    }
                }
            });
        }
    }

    public static void clearProxy(final Runnable runnable) {
        final Handler handler = new Handler(Looper.getMainLooper());
        if (Boolean.FALSE.equals(proxyApplied)) {
            handler.post(new Runnable() { // from class: app.demusic.Bypass.7
                @Override // java.lang.Runnable
                public void run() {
                    if (runnable != null) {
                        runnable.run();
                    }
                }
            });
        } else {
            handler.post(new Runnable() { // from class: app.demusic.Bypass.8
                @Override // java.lang.Runnable
                public void run() {
                    if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
                        Boolean unused = Bypass.proxyApplied = Boolean.FALSE;
                        Runnable runnable2 = runnable;
                        if (runnable2 != null) {
                            runnable2.run();
                            return;
                        }
                        return;
                    }
                    try {
                        ProxyController.getInstance().clearProxyOverride(Bypass.DIRECT_EXECUTOR, new Runnable() { // from class: app.demusic.Bypass.8.1
                            @Override // java.lang.Runnable
                            public void run() {
                                Boolean unused2 = Bypass.proxyApplied = Boolean.FALSE;
                                if (runnable != null) {
                                    handler.post(runnable);
                                }
                            }
                        });
                    } catch (Throwable th) {
                        Boolean unused2 = Bypass.proxyApplied = Boolean.FALSE;
                        Runnable runnable3 = runnable;
                        if (runnable3 != null) {
                            runnable3.run();
                        }
                    }
                }
            });
        }
    }

    public static String engineLog() {
        return VelaNative.recentLog(12);
    }
}
