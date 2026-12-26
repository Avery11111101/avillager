package com.avery.avillager.updater;

import com.avery.avillager.core.PluginConfig;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.zip.ZipFile;

/**
 * GitHub 自動更新服務：
 * - 自動篩選符合目前 Minecraft 版本的最新資產（可選正式版 / 預先發布 / 全部）。
 * - 更新時驗證 JAR 完整性，並直接刪除舊 JAR 以新版本取代。
 */
public class GitHubUpdater {

    private static final String API_BASE = "https://api.github.com/repos/";
    private static final String USER_AGENT = "avillager-updater";

    private final HttpClient httpClient;
    private final UpdateStateStore stateStore;
    private final Path currentJarPath;
    private final String mcVersion;
    private final String currentPluginVersion;

    private volatile UpdateInfo cachedLatest;

    public GitHubUpdater(UpdateStateStore stateStore, Path currentJarPath, String mcVersion, String currentPluginVersion) {
        this.stateStore = stateStore;
        this.currentJarPath = currentJarPath;
        this.mcVersion = mcVersion;
        this.currentPluginVersion = currentPluginVersion;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    public UpdateInfo getCachedLatest() {
        return cachedLatest;
    }

    public UpdateStateStore getStateStore() {
        return stateStore;
    }

    public String getMcVersion() {
        return mcVersion;
    }

    /**
     * 檢查 GitHub 是否有符合目前 MC 版本與指定通道的最新版本。
     */
    public CompletableFuture<UpdateResult.CheckResult> checkForUpdateAsync(PluginConfig config, UpdateChannel overrideChannel) {
        UpdateChannel channel = (overrideChannel != null) ? overrideChannel : config.getUpdaterChannel();
        String repo = config.getUpdaterRepository();
        if (repo == null || repo.isBlank() || !repo.contains("/")) {
            return CompletableFuture.completedFuture(
                    UpdateResult.CheckResult.failure(channel, mcVersion, "config.yml 的 updater.repository 格式無效（應為 owner/repo）。")
            );
        }

        String apiUrl = API_BASE + repo.trim() + "/releases?per_page=25";
        return CompletableFuture.supplyAsync(() -> {
            try {
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(apiUrl))
                        .timeout(Duration.ofSeconds(15))
                        .header("Accept", "application/vnd.github+json")
                        .header("User-Agent", USER_AGENT)
                        .GET()
                        .build();
                HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    return UpdateResult.CheckResult.failure(channel, mcVersion,
                            "GitHub API 回應錯誤（HTTP " + response.statusCode() + "）。");
                }
                UpdateInfo matched = GitHubReleaseParser.findLatestMatching(response.body(), mcVersion, channel);
                if (matched == null) {
                    return UpdateResult.CheckResult.failure(channel, mcVersion,
                            "在 " + channel.getDisplayName() + " 中找不到適用於 MC " + mcVersion + " 的發布檔案。");
                }
                boolean available = GitHubReleaseParser.isUpdateAvailable(
                        matched, currentPluginVersion, stateStore.getLastInstalledTag()
                );
                this.cachedLatest = matched;
                String currentLabel = stateStore.getLastInstalledTag().isBlank()
                        ? currentPluginVersion
                        : stateStore.getLastInstalledTag();
                return new UpdateResult.CheckResult(true, matched, available, channel, mcVersion, currentLabel, null);
            } catch (IllegalArgumentException | IOException | InterruptedException ex) {
                if (ex instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                return UpdateResult.CheckResult.failure(channel, mcVersion, "檢查更新失敗：" + ex.getMessage());
            }
        });
    }

    /**
     * 下載指定版本的 JAR，驗證完整性後刪除舊 JAR 並以新 JAR 取代。
     */
    public CompletableFuture<UpdateResult.InstallResult> downloadAndReplaceAsync(PluginConfig config, UpdateInfo target, UpdateChannel channel) {
        if (target == null) {
            return CompletableFuture.completedFuture(UpdateResult.InstallResult.failure("沒有可安裝的目標版本。"));
        }
        if (currentJarPath == null || !Files.exists(currentJarPath)) {
            return CompletableFuture.completedFuture(UpdateResult.InstallResult.failure("無法定位目前正在執行的插件 JAR 檔案。"));
        }
        long maxBytes = config.getUpdaterMaxDownloadBytes();
        if (target.assetSize() > maxBytes) {
            return CompletableFuture.completedFuture(UpdateResult.InstallResult.failure(
                    "更新檔案過大（" + target.assetSize() + " bytes），超過設定上限 " + maxBytes + " bytes。"
            ));
        }

        return CompletableFuture.supplyAsync(() -> {
            Path pluginsDir = currentJarPath.getParent();
            if (pluginsDir == null) {
                return UpdateResult.InstallResult.failure("無法取得 plugins 目錄。");
            }
            Path tempFile = pluginsDir.resolve(".avillager-update-" + System.currentTimeMillis() + ".jar.tmp");
            try {
                // 1. 下載至暫存檔
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(target.downloadUrl()))
                        .timeout(Duration.ofSeconds(60))
                        .header("User-Agent", USER_AGENT)
                        .GET()
                        .build();
                HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    return UpdateResult.InstallResult.failure("下載更新失敗（HTTP " + response.statusCode() + "）。");
                }
                long written = 0L;
                try (InputStream in = response.body(); var out = Files.newOutputStream(tempFile)) {
                    byte[] buffer = new byte[8192];
                    int len;
                    while ((len = in.read(buffer)) != -1) {
                        written += len;
                        if (written > maxBytes) {
                            throw new IOException("下載大小超過上限 " + maxBytes + " bytes");
                        }
                        out.write(buffer, 0, len);
                    }
                }
                if (written <= 0 || (target.assetSize() > 0 && written != target.assetSize())) {
                    return UpdateResult.InstallResult.failure(
                            "下載的檔案大小不完整（實際 " + written + " bytes，預期 " + target.assetSize() + " bytes）。"
                    );
                }

                // 2. 驗證是否為合法插件 JAR（含 plugin.yml）
                if (!isValidPluginJar(tempFile)) {
                    return UpdateResult.InstallResult.failure("下載的檔案不是有效的 Minecraft 插件 JAR（缺少 plugin.yml 或檔案損毀）。");
                }

                // 3. 刪除舊 JAR 並取代為新 JAR
                Path targetJar = pluginsDir.resolve(sanitizeFileName(target.assetName()));
                boolean samePath = currentJarPath.toAbsolutePath().normalize().equals(targetJar.toAbsolutePath().normalize());
                boolean deletedImmediately = false;
                Path pendingDelete = null;

                if (samePath) {
                    try {
                        Files.deleteIfExists(currentJarPath);
                        moveReplace(tempFile, targetJar);
                        deletedImmediately = true;
                    } catch (IOException lockEx) {
                        // Windows 等系統鎖定執行中 JAR 時，改寫入新檔名並排程於重啟後刪除舊檔
                        Path fallbackTarget = pluginsDir.resolve("avillager-" + sanitizeFileName(target.tagName()) + "-mc" + mcVersion + ".jar");
                        moveReplace(tempFile, fallbackTarget);
                        targetJar = fallbackTarget;
                        pendingDelete = currentJarPath;
                        currentJarPath.toFile().deleteOnExit();
                    }
                } else {
                    moveReplace(tempFile, targetJar);
                    try {
                        deletedImmediately = Files.deleteIfExists(currentJarPath);
                    } catch (IOException lockEx) {
                        pendingDelete = currentJarPath;
                        currentJarPath.toFile().deleteOnExit();
                    }
                }

                stateStore.recordInstalled(target.tagName(), channel, pendingDelete);
                String oldName = currentJarPath.getFileName().toString();
                String newName = targetJar.getFileName().toString();
                String msg = deletedImmediately
                        ? "已刪除舊檔 " + oldName + " 並取代為 " + newName + "（" + target.tagName() + "），請重啟伺服器套用更新！"
                        : "已下載新檔 " + newName + "（" + target.tagName() + "）；目前作業系統鎖定舊檔 " + oldName + "，將於重啟後自動刪除。請立即重啟伺服器！";
                return new UpdateResult.InstallResult(true, target, deletedImmediately, oldName, newName, msg);
            } catch (Exception ex) {
                if (ex instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                return UpdateResult.InstallResult.failure("更新失敗：" + ex.getMessage());
            } finally {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException ignored) {
                }
            }
        });
    }

    private static boolean isValidPluginJar(Path jarPath) {
        try (ZipFile zip = new ZipFile(jarPath.toFile())) {
            return zip.getEntry("plugin.yml") != null;
        } catch (IOException ex) {
            return false;
        }
    }

    private static void moveReplace(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String sanitizeFileName(String raw) {
        String base = Path.of(raw).getFileName().toString();
        return base.replaceAll("[^a-zA-Z0-9._-]", "_");
    }
}
