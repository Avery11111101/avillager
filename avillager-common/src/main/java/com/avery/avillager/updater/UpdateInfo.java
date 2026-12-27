package com.avery.avillager.updater;

/**
 * 符合目前 MC 版本的 GitHub Release 資產資訊。
 */
public record UpdateInfo(
        String tagName,
        String releaseName,
        boolean prerelease,
        String publishedAt,
        String htmlUrl,
        String assetName,
        String downloadUrl,
        long assetSize,
        String digest
) {
    /**
     * 保留向後相容的舊建構子（無 digest 時預設為空字串）。
     */
    public UpdateInfo(
            String tagName,
            String releaseName,
            boolean prerelease,
            String publishedAt,
            String htmlUrl,
            String assetName,
            String downloadUrl,
            long assetSize
    ) {
        this(tagName, releaseName, prerelease, publishedAt, htmlUrl, assetName, downloadUrl, assetSize, "");
    }

    public String channelLabel() {
        return prerelease ? "預先發布" : "正式版";
    }
}
