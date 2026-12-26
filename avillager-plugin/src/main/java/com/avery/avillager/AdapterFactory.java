package com.avery.avillager;

import com.avery.avillager.api.VersionAdapter;

import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;
import java.util.stream.Collectors;

/**
 * 透過 ServiceLoader 載入此 JAR 內建的 VersionAdapter（各 MC 版本獨立打包）。
 */
public final class AdapterFactory {

    private static final List<VersionAdapter> ADAPTERS = loadAdapters();

    private AdapterFactory() {
    }

    private static List<VersionAdapter> loadAdapters() {
        List<VersionAdapter> list = new ArrayList<>();
        ServiceLoader.load(VersionAdapter.class, AdapterFactory.class.getClassLoader())
                .forEach(list::add);
        return List.copyOf(list);
    }

    public static VersionAdapter resolve(String minecraftVersion) {
        if (minecraftVersion == null || minecraftVersion.isBlank()) {
            return null;
        }
        String normalized = minecraftVersion.trim();
        for (VersionAdapter adapter : ADAPTERS) {
            String target = adapter.getTargetVersion();
            if (normalized.equals(target) || normalized.startsWith(target + "-")) {
                return adapter;
            }
        }
        return null;
    }

    public static String getSupportedVersionsText() {
        if (ADAPTERS.isEmpty()) {
            return "(無內建適配層)";
        }
        return ADAPTERS.stream()
                .map(VersionAdapter::getTargetVersion)
                .collect(Collectors.joining(", "));
    }
}
