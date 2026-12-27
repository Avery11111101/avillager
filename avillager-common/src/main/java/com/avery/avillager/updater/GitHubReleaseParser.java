package com.avery.avillager.updater;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.Locale;

/**
 * 解析 GitHub Releases API JSON 並篩選符合指定 MC 版本與更新通道的最新資產。
 */
public final class GitHubReleaseParser {

    private GitHubReleaseParser() {
    }

    /**
     * 從 GitHub Releases API 回應中找出第一個符合 {@code channel} 且包含 {@code mcVersion} JAR 的版本。
     */
    public static UpdateInfo findLatestMatching(String json, String mcVersion, UpdateChannel channel) {
        if (json == null || json.isBlank() || mcVersion == null || mcVersion.isBlank()) {
            return null;
        }
        UpdateChannel targetChannel = (channel == null) ? UpdateChannel.RELEASE : channel;
        JsonElement root;
        try {
            root = JsonParser.parseString(json);
        } catch (Exception ex) {
            return null;
        }
        if (!root.isJsonArray()) {
            return null;
        }

        JsonArray releases = root.getAsJsonArray();
        for (JsonElement element : releases) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject rel = element.getAsJsonObject();
            if (getBoolean(rel, "draft", false)) {
                continue;
            }
            boolean prerelease = getBoolean(rel, "prerelease", false);
            if (!targetChannel.matches(prerelease)) {
                continue;
            }
            JsonArray assets = rel.has("assets") && rel.get("assets").isJsonArray()
                    ? rel.getAsJsonArray("assets")
                    : null;
            if (assets == null) {
                continue;
            }
            JsonObject matchedAsset = findMatchingAsset(assets, mcVersion);
            if (matchedAsset == null) {
                continue;
            }

            String tagName = getString(rel, "tag_name");
            String releaseName = getString(rel, "name");
            String publishedAt = getString(rel, "published_at");
            String htmlUrl = getString(rel, "html_url");
            String assetName = getString(matchedAsset, "name");
            String downloadUrl = getString(matchedAsset, "browser_download_url");
            long assetSize = getLong(matchedAsset, "size", -1L);
            String digest = getString(matchedAsset, "digest").trim();
            if (tagName.isBlank() || assetName.isBlank() || downloadUrl.isBlank()) {
                continue;
            }
            return new UpdateInfo(
                    tagName,
                    releaseName.isBlank() ? tagName : releaseName,
                    prerelease,
                    publishedAt,
                    htmlUrl,
                    assetName,
                    downloadUrl,
                    assetSize,
                    digest
            );
        }
        return null;
    }

    /**
     * 檢查資產檔名是否符合目前 MC 版本（格式如 {@code avillager-*-mc26.3.jar}）。
     */
    public static boolean isMatchingAssetName(String fileName, String mcVersion) {
        if (fileName == null || mcVersion == null || mcVersion.isBlank()) {
            return false;
        }
        String lower = fileName.trim().toLowerCase(Locale.ROOT);
        String verLower = mcVersion.trim().toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".jar")) {
            return false;
        }
        if (lower.startsWith("original-") || lower.endsWith("-sources.jar") || lower.endsWith("-javadoc.jar")) {
            return false;
        }
        return lower.endsWith("-mc" + verLower + ".jar");
    }

    /**
     * 判斷遠端版本相對於本機版本是否為更新。
     */
    public static boolean isUpdateAvailable(UpdateInfo remote, String currentPluginVersion, String lastInstalledTag) {
        if (remote == null) {
            return false;
        }
        if (lastInstalledTag != null && !lastInstalledTag.isBlank()
                && remote.tagName().equalsIgnoreCase(lastInstalledTag.trim())) {
            return false;
        }
        if (!remote.prerelease() && currentPluginVersion != null && !currentPluginVersion.isBlank()) {
            String normalizedTag = normalizeVersion(remote.tagName());
            String normalizedCurrent = normalizeVersion(currentPluginVersion);
            if (normalizedTag.equalsIgnoreCase(normalizedCurrent)) {
                return false;
            }
        }
        return true;
    }

    static String normalizeVersion(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        if (s.startsWith("v") || s.startsWith("V")) {
            s = s.substring(1);
        }
        if (s.endsWith("-SNAPSHOT")) {
            s = s.substring(0, s.length() - "-SNAPSHOT".length());
        }
        return s.trim();
    }

    private static JsonObject findMatchingAsset(JsonArray assets, String mcVersion) {
        for (JsonElement el : assets) {
            if (!el.isJsonObject()) {
                continue;
            }
            JsonObject asset = el.getAsJsonObject();
            String name = getString(asset, "name");
            if (isMatchingAssetName(name, mcVersion)) {
                return asset;
            }
        }
        return null;
    }

    private static String getString(JsonObject obj, String key) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return "";
        }
        return obj.get(key).getAsString();
    }

    private static boolean getBoolean(JsonObject obj, String key, boolean fallback) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return fallback;
        }
        try {
            return obj.get(key).getAsBoolean();
        } catch (Exception ex) {
            return fallback;
        }
    }

    private static long getLong(JsonObject obj, String key, long fallback) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return fallback;
        }
        try {
            return obj.get(key).getAsLong();
        } catch (Exception ex) {
            return fallback;
        }
    }
}
