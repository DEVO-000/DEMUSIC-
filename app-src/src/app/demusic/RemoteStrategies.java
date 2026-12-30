package app.demusic;

import android.content.Context;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/* JADX INFO: loaded from: classes2.dex */
public final class RemoteStrategies {
    public static final String CUSTOM_EXAMPLE = "-d1 -s1+s -s3+s -s6+s -a1";
    public static final String CUSTOM_ID = "custom";
    public static final String DEFAULT_ARGS = "vela:preset=auto_balanced;method=auto;autopilot=on;hostcache=on";
    public static final String DEFAULT_LABEL = "Авто · Автопилот VelaMirel";
    private static final List<Bypass.Preset> PRESETS = build();

    private RemoteStrategies() {
    }

    private static List<Bypass.Preset> build() {
        ArrayList arrayList = new ArrayList();
        arrayList.add(new Bypass.Preset("vela_auto", DEFAULT_LABEL, DEFAULT_ARGS));
        arrayList.add(new Bypass.Preset("vela_lte", "Мобильная LTE · Автопилот", "vela:preset=mobile_lte;method=auto;autopilot=on;hostcache=on"));
        arrayList.add(new Bypass.Preset("vela_home", "Домашний провайдер · Автопилот", "vela:preset=home_isp;method=auto;autopilot=on;hostcache=on"));
        arrayList.add(new Bypass.Preset("vela_16kb", "Обход 16 КБ · Автопилот", "vela:preset=aggressive_16kb;method=auto;autopilot=on;hostcache=on"));
        arrayList.add(new Bypass.Preset("vela_multisplit", "Вручную: MultiSplit", "vela:preset=auto_balanced;method=multisplit;autopilot=off;hostcache=on"));
        arrayList.add(new Bypass.Preset("vela_hostfake", "Вручную: HostFake", "vela:preset=home_isp;method=hostfakesplit;autopilot=off;hostcache=on"));
        arrayList.add(new Bypass.Preset("vela_disorder", "Вручную: Disorder", "vela:preset=auto_balanced;method=disorder;autopilot=off;hostcache=on"));
        arrayList.add(new Bypass.Preset("vela_oob", "Вручную: OOB", "vela:preset=auto_balanced;method=oob;autopilot=off;hostcache=on"));
        arrayList.add(new Bypass.Preset("vela_auto_manual", "Вручную: Авто (без автопилота)", "vela:preset=auto_balanced;method=auto;autopilot=off;hostcache=on"));
        return arrayList;
    }

    public static List<Bypass.Preset> load(Context context) {
        return PRESETS;
    }

    public static Bypass.Preset findById(String str) {
        if (str == null) {
            return null;
        }
        for (int i = 0; i < PRESETS.size(); i++) {
            Bypass.Preset preset = PRESETS.get(i);
            if (str.equals(preset.getId())) {
                return preset;
            }
        }
        return null;
    }

    public static Bypass.Preset defaultPreset() {
        return PRESETS.get(0);
    }

    public static void refreshRemoteAsync(Context context) {
    }

    public static List<String> sanitizeTokens(String str) {
        ArrayList arrayList = new ArrayList();
        if (str == null) {
            return arrayList;
        }
        String strTrim = str.replace('\u2014', '-').replace('\u2013', '-').replace((char) 8722, '-').replace((char) 171, '\"').replace((char) 187, '\"').replace('\u201c', '\"').replace('\u201d', '\"').replace('\u2018', '\'').replace('\u2019', '\'').trim();
        StringBuilder sb = new StringBuilder();
        int i = 0;
        boolean z = false;
        char c = 0;
        for (int i2 = 0; i2 < strTrim.length(); i2++) {
            char cCharAt = strTrim.charAt(i2);
            if (z) {
                if (cCharAt == c) {
                    z = false;
                } else {
                    sb.append(cCharAt);
                }
            } else if (cCharAt == '\"' || cCharAt == '\'') {
                z = true;
                c = cCharAt;
            } else if (cCharAt == ' ' || cCharAt == '\t' || cCharAt == '\n' || cCharAt == '\r' || cCharAt == ',') {
                if (sb.length() > 0) {
                    arrayList.add(sb.toString());
                    sb.setLength(0);
                }
            } else {
                sb.append(cCharAt);
            }
        }
        if (sb.length() > 0) {
            arrayList.add(sb.toString());
        }
        while (i < arrayList.size()) {
            String lowerCase = ((String) arrayList.get(i)).toLowerCase(Locale.US);
            if (lowerCase.equals("-i") || lowerCase.equals("-p")) {
                int i3 = i + 1;
                if (i3 < arrayList.size() && !((String) arrayList.get(i3)).startsWith("-")) {
                    arrayList.remove(i3);
                }
                arrayList.remove(i);
            } else if (lowerCase.startsWith("--ip=") || lowerCase.startsWith("--port=")) {
                arrayList.remove(i);
            } else {
                i++;
            }
        }
        return arrayList;
    }
}
