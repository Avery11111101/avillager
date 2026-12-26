package com.avery.avillager.api;

import java.util.Locale;

/**
 * 隨從運作模式。
 * SURVIVAL：一般玩家模式，需提供工具與建材。
 * CREATIVE：管理員創造模式，免消耗物品並可自動掃描環境進行建造或破壞。
 */
public enum BotMode {
    SURVIVAL("生存模式"),
    CREATIVE("創造模式");

    private final String displayName;

    BotMode(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }

    public static BotMode fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return SURVIVAL;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "creative", "c", "創造", "創造模式" -> CREATIVE;
            default -> SURVIVAL;
        };
    }
}
