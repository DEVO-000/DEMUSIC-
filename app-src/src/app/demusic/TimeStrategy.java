package app.demusic;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import java.util.Calendar;

/**
 * Remembers the best strategy per <b>network type</b> (Wi-Fi / mobile data / other) <b>and time of
 * day</b> (morning / day / evening / night). The app starts with the remembered strategy for the
 * current slot and only runs the optimizer again when the remembered one fails.
 */
public final class TimeStrategy {
    private static final String KEY_PREFIX = "best_";
    private static final String LAST_KEY = "tb_last_key";
    static final String PREFS = "dm";
    private static final long METHOD_FRESH_MS = 14L * 24 * 3600 * 1000L;   // two weeks
    private static final int METHOD_STRIKES_TO_FORGET = 2;

    private TimeStrategy() {
    }

    static String bucketOf(int hour) {
        if (hour >= 5 && hour < 11) return "utro";
        if (hour >= 11 && hour < 17) return "den";
        if (hour >= 17 && hour < 23) return "vecher";
        return "noch";
    }

    static String bucketLabel(String bucket) {
        if ("utro".equals(bucket)) return "утро";
        if ("den".equals(bucket)) return "день";
        if ("vecher".equals(bucket)) return "вечер";
        return "ночь";
    }

    static boolean isCellular(Context context) {
        return "cell".equals(netOf(context));
    }

    /** "wifi", "cell" or "other". */
    static String netOf(Context context) {
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return "other";
            Network n = cm.getActiveNetwork();
            NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
            if (nc == null) return "other";
            if (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "wifi";
            if (nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return "cell";
            if (nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return "wifi";
        } catch (Throwable ignored) {
        }
        return "other";
    }

    static String netLabel(String net) {
        if ("wifi".equals(net)) return "Wi-Fi";
        if ("cell".equals(net)) return "мобильный интернет";
        return "сеть";
    }

    public static String currentKey(Context context) {
        return netOf(context) + "_" + bucketOf(Calendar.getInstance().get(Calendar.HOUR_OF_DAY));
    }

    /** Human readable summary of what is remembered for the current slot. */
    public static String describe(Context context) {
        try {
            SharedPreferences p = context.getSharedPreferences(PREFS, 0);
            String key = currentKey(context);
            String m = p.getString(KEY_PREFIX + key + "_method", null);
            String label = p.getString(KEY_PREFIX + key + "_label", null);
            String where = netLabel(netOf(context)) + " · " + bucketLabel(bucketOf(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)));
            if (m != null && !m.isEmpty()) {
                int pct = p.getInt(KEY_PREFIX + key + "_method_score", 0);
                return where + ": " + m + (pct > 0 ? " (" + pct + "%)" : "");
            }
            if (label != null && !label.isEmpty()) return where + ": " + label;
            return where + ": пока ничего не запомнено";
        } catch (Throwable t) {
            return "";
        }
    }

    // ---- preset memory -----------------------------------------------------

    public static void remember(Context context, String args, String label) {
        if (context == null || args == null || args.trim().length() == 0) return;
        try {
            SharedPreferences p = context.getSharedPreferences(PREFS, 0);
            String key = currentKey(context);
            p.edit()
                    .putString(KEY_PREFIX + key + "_args", args)
                    .putString(KEY_PREFIX + key + "_label", label == null ? "" : label)
                    .putString(LAST_KEY, key)
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    static String recallArgs(Context context) {
        try {
            return context.getSharedPreferences(PREFS, 0).getString(KEY_PREFIX + currentKey(context) + "_args", null);
        } catch (Throwable t) {
            return null;
        }
    }

    static String recallLabel(Context context) {
        try {
            return context.getSharedPreferences(PREFS, 0).getString(KEY_PREFIX + currentKey(context) + "_label", null);
        } catch (Throwable t) {
            return null;
        }
    }

    static boolean shouldSwitch(Context context) {
        try {
            return !currentKey(context).equals(context.getSharedPreferences(PREFS, 0).getString(LAST_KEY, ""));
        } catch (Throwable t) {
            return false;
        }
    }

    public static void onUserPicked(Context context, String args, String label, boolean remember) {
        if (remember) remember(context, args, label);
    }

    // ---- concrete method memory (what the autopilot actually found) ---------

    static void rememberMethod(Context context, String method, int score) {
        if (context == null || method == null || method.trim().isEmpty()) return;
        try {
            SharedPreferences p = context.getSharedPreferences(PREFS, 0);
            String key = currentKey(context);
            int old = p.getInt(KEY_PREFIX + key + "_method_score", -1);
            if (old > score) return;    // keep the better result for this slot
            p.edit()
                    .putString(KEY_PREFIX + key + "_method", method)
                    .putInt(KEY_PREFIX + key + "_method_score", score)
                    .putLong(KEY_PREFIX + key + "_method_at", System.currentTimeMillis())
                    .putInt(KEY_PREFIX + key + "_method_strikes", 0)
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    /** Remembered manual method for the current slot, or null. */
    static String recallMethod(Context context) {
        try {
            SharedPreferences p = context.getSharedPreferences(PREFS, 0);
            String key = currentKey(context);
            String m = p.getString(KEY_PREFIX + key + "_method", null);
            if (m == null || m.length() == 0) return null;
            if (System.currentTimeMillis() - p.getLong(KEY_PREFIX + key + "_method_at", 0) > METHOD_FRESH_MS) return null;
            if (p.getInt(KEY_PREFIX + key + "_method_score", 0) < 60) return null;
            if (p.getInt(KEY_PREFIX + key + "_method_strikes", 0) >= METHOD_STRIKES_TO_FORGET) return null;
            return m;
        } catch (Throwable t) {
            return null;
        }
    }

    /** "method:<name>" / "<label>" / null for an explicit slot (used by the "Запомненные стратегии" window). */
    static String rememberedFor(Context context, String net, String bucket) {
        try {
            SharedPreferences p = context.getSharedPreferences(PREFS, 0);
            String key = KEY_PREFIX + net + "_" + bucket;
            String m = p.getString(key + "_method", null);
            if (m != null && !m.isEmpty()) return "method:" + m + " · " + p.getInt(key + "_method_score", 0) + "%";
            String label = p.getString(key + "_label", null);
            return label == null || label.isEmpty() ? null : label;
        } catch (Throwable t) {
            return null;
        }
    }

    static void methodFailed(Context context) {
        try {
            SharedPreferences p = context.getSharedPreferences(PREFS, 0);
            String key = currentKey(context);
            p.edit().putInt(KEY_PREFIX + key + "_method_strikes", p.getInt(KEY_PREFIX + key + "_method_strikes", 0) + 1).apply();
        } catch (Throwable ignored) {
        }
    }

    static void methodWorked(Context context) {
        try {
            context.getSharedPreferences(PREFS, 0).edit().putInt(KEY_PREFIX + currentKey(context) + "_method_strikes", 0).apply();
        } catch (Throwable ignored) {
        }
    }

    /** Manual methods the engine accepts as a fixed dpiMethod. */
    static boolean isKnownMethod(String m) {
        return "multisplit".equals(m) || "hostfakesplit".equals(m) || "disorder".equals(m) || "oob".equals(m);
    }

    /** "auto_balanced" style label -> bare method name ("synth_multisplit" -> "multisplit"). */
    static String bareMethod(String label) {
        if (label == null) return null;
        String s = label.trim().toLowerCase(java.util.Locale.US);
        if (s.startsWith("synth_")) s = s.substring(6);
        if (s.startsWith("auto_")) s = s.substring(5);
        return s;
    }

    /** Builds engine args that run {@code method} manually (no autopilot), keeping the preset of {@code baseArgs}. */
    static String argsForMethod(String baseArgs, String method, boolean hostCache) {
        String preset = "auto_balanced";
        if (baseArgs != null) {
            for (String part : baseArgs.replace("vela:", "").split("[;\\n]")) {
                String kv = part.trim();
                if (kv.toLowerCase(java.util.Locale.US).startsWith("preset=")) preset = kv.substring(7).trim();
            }
        }
        return "vela:preset=" + preset + ";method=" + method + ";autopilot=off;hostcache=" + (hostCache ? "on" : "off");
    }
}
