package com.avery.avillager.api;

import java.util.Locale;

/**
 * 隨從背包共用模式。
 */
public enum InventoryMode {
    /** 預設：同一玩家的全部隨從共用一個虛擬背包池 */
    SHARED("共用背包"),
    /** 每隻隨從各自擁有獨立的虛擬背包 */
    INDEPENDENT("獨立背包"),
    /** 直接與擁有者玩家的本體背包共用 */
    PLAYER("與玩家共用背包");

    private final String displayName;

    InventoryMode(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }

    public static InventoryMode fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return SHARED;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "independent", "separate", "solo", "獨立" -> INDEPENDENT;
            case "player", "owner", "self", "玩家" -> PLAYER;
            default -> SHARED;
        };
    }

    public InventoryMode next() {
        return switch (this) {
            case SHARED -> PLAYER;
            case PLAYER -> INDEPENDENT;
            case INDEPENDENT -> SHARED;
        };
    }
}
