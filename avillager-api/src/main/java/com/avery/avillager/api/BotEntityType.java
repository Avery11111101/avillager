package com.avery.avillager.api;

import java.util.Locale;

/**
 * 隨從實體外觀類型。
 */
public enum BotEntityType {
    /** Paper 原生 Mannequin（真實玩家模型與皮膚，預設） */
    MANNEQUIN("mannequin", "玩家人偶"),
    /** 原版村民外觀（保留切換相容） */
    VILLAGER("villager", "原版村民");

    private final String configKey;
    private final String displayName;

    BotEntityType(String configKey, String displayName) {
        this.configKey = configKey;
        this.displayName = displayName;
    }

    public String getConfigKey() {
        return configKey;
    }

    public String getDisplayName() {
        return displayName;
    }

    public static BotEntityType fromConfig(String raw) {
        if (raw == null || raw.isBlank()) {
            return MANNEQUIN;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if (normalized.equals("villager")) {
            return VILLAGER;
        }
        return MANNEQUIN;
    }
}
