package com.avery.avillager.api;

import java.util.Locale;

/**
 * 隨從死亡時的背包掉落策略。
 */
public enum DropPolicy {
    /** 繼承伺服器所在世界的 keepInventory 遊戲規則 */
    INHERIT,
    /** 強制於死亡地點掉落所有物品 */
    ALWAYS_DROP,
    /** 強制保留所有物品不掉落 */
    KEEP;

    public static DropPolicy fromConfig(String raw) {
        if (raw == null || raw.isBlank()) {
            return INHERIT;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "true", "drop", "always", "always_drop" -> ALWAYS_DROP;
            case "false", "keep", "none" -> KEEP;
            default -> INHERIT;
        };
    }

    /**
     * 依據策略與世界 keepInventory 狀態計算是否應該噴裝。
     */
    public boolean shouldDrop(boolean worldKeepInventory) {
        return switch (this) {
            case INHERIT -> !worldKeepInventory;
            case ALWAYS_DROP -> true;
            case KEEP -> false;
        };
    }
}
