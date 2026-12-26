package com.avery.avillager.updater;

/**
 * GitHub 自動更新通道類型。
 */
public enum UpdateChannel {
    RELEASE("release", "正式版"),
    PRERELEASE("prerelease", "預先發布"),
    ALL("all", "最新（正式/預發佈皆可）");

    private final String key;
    private final String displayName;

    UpdateChannel(String key, String displayName) {
        this.key = key;
        this.displayName = displayName;
    }

    public String getKey() {
        return key;
    }

    public String getDisplayName() {
        return displayName;
    }

    /**
     * 依字串解析通道類型，未匹配時回傳 {@link #RELEASE}。
     */
    public static UpdateChannel fromKey(String raw) {
        if (raw == null || raw.isBlank()) {
            return RELEASE;
        }
        return switch (raw.trim().toLowerCase()) {
            case "pre", "prerelease", "pre-release", "beta", "snapshot" -> PRERELEASE;
            case "all", "any", "latest" -> ALL;
            default -> RELEASE;
        };
    }

    /**
     * 嚴格解析使用者輸入的通道名稱，無效時回傳 {@code null}。
     */
    public static UpdateChannel parseStrict(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return switch (raw.trim().toLowerCase()) {
            case "release", "stable" -> RELEASE;
            case "pre", "prerelease", "pre-release", "beta" -> PRERELEASE;
            case "all", "any", "latest" -> ALL;
            default -> null;
        };
    }

    public boolean matches(boolean isPrerelease) {
        return switch (this) {
            case RELEASE -> !isPrerelease;
            case PRERELEASE -> isPrerelease;
            case ALL -> true;
        };
    }
}
