package com.avery.avillager;

import com.avery.avillager.api.VersionAdapter;
import com.avery.avillager.v26_3.AdapterV26_3;
import com.avery.avillager.v26_4.AdapterV26_4;
import com.avery.avillager.v26_4_1.AdapterV26_4_1;

/**
 * 依據伺服器 Minecraft 版本載入對應的 VersionAdapter（支援 26.3 / 26.4 / 26.4.1）。
 */
public final class AdapterFactory {

    private AdapterFactory() {
    }

    public static VersionAdapter resolve(String minecraftVersion) {
        if (minecraftVersion == null || minecraftVersion.isBlank()) {
            return null;
        }
        String normalized = minecraftVersion.trim();
        if (normalized.equals("26.4.1") || normalized.startsWith("26.4.1-")) {
            return new AdapterV26_4_1();
        }
        if (normalized.equals("26.4") || normalized.startsWith("26.4-")) {
            return new AdapterV26_4();
        }
        if (normalized.equals("26.3") || normalized.startsWith("26.3-")) {
            return new AdapterV26_3();
        }
        return null;
    }

    public static String getSupportedVersionsText() {
        return "26.3, 26.4, 26.4.1";
    }
}
