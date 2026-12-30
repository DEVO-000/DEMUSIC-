package app.demusic;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/* JADX INFO: loaded from: classes2.dex */
public final class AutoStrategy {
    private static final String PREFS = "dm";
    private static final long RESCAN_WAIT_MS = 15000;
    private static final long ROTATE_COOLDOWN_MS = 5000;
    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static volatile long lastRotateAt = 0;

    private AutoStrategy() {
    }

    public static void ensureBestAsync(Context context) {
        if (context == null || VpnUtil.isVpnActive(context) || !RUNNING.compareAndSet(false, true)) {
            return;
        }
        final Context applicationContext = context.getApplicationContext();
        Thread thread = new Thread(new Runnable() { // from class: app.demusic.AutoStrategy.1
            @Override // java.lang.Runnable
            public void run() {
                try {
                    if (Bypass.isAlive()) {
                        Bypass.rescanAutopilot(applicationContext, false);
                    }
                } catch (Throwable th) {
                }
                AutoStrategy.RUNNING.set(false);
            }
        }, "demusic-auto-strategy");
        thread.setDaemon(true);
        thread.setPriority(1);
        thread.start();
    }

    public static boolean rotateNext(Context context) {
        int iMax;
        if (context == null) {
            return false;
        }
        Context applicationContext = context.getApplicationContext();
        try {
            long jCurrentTimeMillis = System.currentTimeMillis();
            if (jCurrentTimeMillis - lastRotateAt < ROTATE_COOLDOWN_MS) {
                return false;
            }
            lastRotateAt = jCurrentTimeMillis;
            SharedPreferences sharedPreferences = applicationContext.getSharedPreferences(PREFS, 0);
            String string = sharedPreferences.getString("preset_id", null);
            if (Bypass.DIRECT.equals(string)) {
                return false;
            }
            if (Bypass.isAutopilotOn()) {
                return Bypass.rescanAutopilot(applicationContext, true);
            }
            List<Bypass.Preset> listLoad = RemoteStrategies.load(applicationContext);
            int i = 0;
            while (true) {
                iMax = -1;
                if (i >= listLoad.size()) {
                    i = -1;
                    break;
                }
                if (listLoad.get(i).getId().equals(string)) {
                    break;
                }
                i++;
            }
            for (int i2 = 1; i2 <= listLoad.size(); i2++) {
                if (listLoad.get((Math.max(i, 0) + i2) % listLoad.size()).getArgs().contains("autopilot=off")) {
                    iMax = (Math.max(i, 0) + i2) % listLoad.size();
                    break;
                }
            }
            if (iMax < 0) {
                return Bypass.rescanAutopilot(applicationContext, true);
            }
            Bypass.Preset preset = listLoad.get(iMax);
            if (!Bypass.restart(applicationContext, preset.getArgs(), preset.getLabel())) {
                return false;
            }
            sharedPreferences.edit().putString("preset_id", preset.getId()).apply();
            MainActivity.publishEngineTest(preset.getLabel());
            return true;
        } catch (Throwable th) {
            return false;
        }
    }

    public static boolean isOnline(Context context) {
        try {
            ConnectivityManager connectivityManager = (ConnectivityManager) context.getSystemService("connectivity");
            if (connectivityManager == null) {
                return true;
            }
            Network activeNetwork = connectivityManager.getActiveNetwork();
            NetworkCapabilities networkCapabilities = activeNetwork == null ? null : connectivityManager.getNetworkCapabilities(activeNetwork);
            return networkCapabilities != null && networkCapabilities.hasCapability(12);
        } catch (Throwable th) {
            return true;
        }
    }

    private static boolean inProgress(String str) {
        return str == null || "idle".equals(str) || "probing".equals(str) || "baseline_captured".equals(str);
    }

    public static void runOptimizer(Context context) {
        if (context == null) {
            return;
        }
        Context applicationContext = context.getApplicationContext();
        if (VpnUtil.isVpnActive(applicationContext) || !isOnline(applicationContext)) {
            return;
        }
        try {
            SharedPreferences sharedPreferences = applicationContext.getSharedPreferences(PREFS, 0);
            String string = sharedPreferences.getString("preset_id", null);
            if (Bypass.DIRECT.equals(string)) {
                return;
            }
            Bypass.Preset presetResolve = resolve(sharedPreferences, string);
            if (!Bypass.isAlive()) {
                MainActivity.publishEngineTest(presetResolve.getLabel());
                if (!Bypass.restart(applicationContext, presetResolve.getArgs(), presetResolve.getLabel())) {
                    return;
                }
            }
            if (Bypass.isAutopilotOn()) {
                Bypass.rescanAutopilot(applicationContext, true);
                MainActivity.publishEngineTest("Автопилот: подбор стратегии");
                long jCurrentTimeMillis = System.currentTimeMillis() + RESCAN_WAIT_MS;
                while (System.currentTimeMillis() < jCurrentTimeMillis) {
                    Thread.sleep(500L);
                    if (!inProgress(Bypass.getAutopilotState())) {
                        return;
                    }
                }
                return;
            }
            List<Bypass.Preset> listLoad = RemoteStrategies.load(applicationContext);
            Bypass.Preset preset = null;
            Bypass.ProbeResult probeResult = null;
            for (int i = 0; i < listLoad.size(); i++) {
                Bypass.Preset preset2 = listLoad.get(i);
                if (preset2.getArgs().contains("autopilot=off") && !preset2.getArgs().contains("method=auto")) {
                    if (!isOnline(applicationContext)) {
                        break;
                    }
                    MainActivity.publishEngineTest(preset2.getLabel());
                    if (Bypass.restart(applicationContext, preset2.getArgs(), preset2.getLabel())) {
                        if (Bypass.probeFast().getOkCount() <= 0) {
                            if (preset == null) {
                                probeResult = null;
                                preset = preset2;
                            }
                        } else {
                            Bypass.ProbeResult probeResultProbeScore = Bypass.probeScore();
                            if (isBetter(probeResultProbeScore, probeResult)) {
                                if (probeResultProbeScore.getPercent() != 100 || probeResultProbeScore.getLatencyMs() <= 0 || probeResultProbeScore.getLatencyMs() > 1200) {
                                    preset = preset2;
                                    probeResult = probeResultProbeScore;
                                } else {
                                    preset = preset2;
                                    break;
                                }
                            } else {
                                continue;
                            }
                        }
                    }
                }
            }
            if (preset != null && !preset.getLabel().equals(Bypass.getActiveLabel()) && Bypass.restart(applicationContext, preset.getArgs(), preset.getLabel())) {
                sharedPreferences.edit().putString("preset_id", preset.getId()).apply();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable th) {
        }
    }

    private static Bypass.Preset resolve(SharedPreferences sharedPreferences, String str) {
        String string;
        if (RemoteStrategies.CUSTOM_ID.equals(str) && (string = sharedPreferences.getString("custom_args", "")) != null && string.trim().length() > 0) {
            return new Bypass.Preset(RemoteStrategies.CUSTOM_ID, "Свои флаги", string.trim());
        }
        Bypass.Preset presetFindById = RemoteStrategies.findById(str);
        return presetFindById != null ? presetFindById : RemoteStrategies.defaultPreset();
    }

    private static boolean isBetter(Bypass.ProbeResult probeResult, Bypass.ProbeResult probeResult2) {
        if (probeResult == null) {
            return false;
        }
        if (probeResult2 == null) {
            if (probeResult.getPercent() <= 0) {
                return false;
            }
            return true;
        }
        if (probeResult.getPercent() != probeResult2.getPercent()) {
            if (probeResult.getPercent() <= probeResult2.getPercent()) {
                return false;
            }
            return true;
        }
        if (probeResult.getLatencyMs() >= probeResult2.getLatencyMs()) {
            return false;
        }
        return true;
    }
}
