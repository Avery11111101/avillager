package com.avery.avillager.updater;

/**
 * GitHub 更新檢查或安裝結果。
 */
public final class UpdateResult {

    public record CheckResult(
            boolean success,
            UpdateInfo latest,
            boolean updateAvailable,
            UpdateChannel channel,
            String mcVersion,
            String currentVersionLabel,
            String errorMessage
    ) {
        public static CheckResult failure(UpdateChannel channel, String mcVersion, String message) {
            return new CheckResult(false, null, false, channel, mcVersion, null, message);
        }
    }

    public record InstallResult(
            boolean success,
            UpdateInfo installed,
            boolean oldJarDeletedImmediately,
            String oldJarName,
            String newJarName,
            String message
    ) {
        public static InstallResult failure(String message) {
            return new InstallResult(false, null, false, null, null, message);
        }
    }

    private UpdateResult() {
    }
}
