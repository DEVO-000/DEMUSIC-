package app.demusic;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import java.net.NetworkInterface;
import java.util.Enumeration;
import java.util.Locale;

/* JADX INFO: loaded from: classes.dex */
public final class VpnUtil {
    private VpnUtil() {
    }

    public static boolean isVpnActive(Context context) {
        NetworkCapabilities networkCapabilities;
        try {
            ConnectivityManager connectivityManager = (ConnectivityManager) context.getSystemService("connectivity");
            Network activeNetwork = connectivityManager == null ? null : connectivityManager.getActiveNetwork();
            if (activeNetwork != null && (networkCapabilities = connectivityManager.getNetworkCapabilities(activeNetwork)) != null && networkCapabilities.hasTransport(4)) {
                return true;
            }
        } catch (Throwable unused) {
        }
        try {
            Enumeration<NetworkInterface> networkInterfaces = NetworkInterface.getNetworkInterfaces();
            while (networkInterfaces != null && networkInterfaces.hasMoreElements()) {
                NetworkInterface networkInterfaceNextElement = networkInterfaces.nextElement();
                if (networkInterfaceNextElement.isUp()) {
                    String lowerCase = networkInterfaceNextElement.getName().toLowerCase(Locale.ROOT);
                    if (lowerCase.startsWith("tun") || lowerCase.startsWith("ppp") || lowerCase.startsWith("wg")) {
                        return true;
                    }
                }
            }
            return false;
        } catch (Throwable unused2) {
        }
        return false;
    }
}
