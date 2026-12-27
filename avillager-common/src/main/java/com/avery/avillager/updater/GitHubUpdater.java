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
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.zip.ZipFile;

/**
 * GitHub 自動更新服務：
 * - 自動篩選符合目前 Minecraft 版本的最新資產（可選正式版 / 預先發布 / 全部）。
 * - 更新時驗證下載來源白名單、SHA-256 雜湊與 JAR 完整性，再刪除舊 JAR 並以新版本取代。
 */
public class GitHubUpdater {

    private static final String API_BASE = "https://api.github.com/repos/";
    private static final String USER_AGENT = "avillager-updater";
    private static final int MAX_REDIRECTS = 5;
    private static final Set<String> ALLOWED_DOWNLOAD_HOSTS = Set.of(
            "github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com"
    );

    private final HttpClient httpClient;
    private final UpdateStateStore stateStore;
    private final Path currentJarPath;
    private final String mcVersion;
    private final String currentPluginVersion;

    private volatile UpdateInfo cachedLatest;

    public GitHubUpdater(UpdateStateStore stateStore, Path currentJarPath, String mcVersion, String currentPluginVersion) {
        this(
                stateStore,
                currentJarPath,
                mcVersion,
                currentPluginVersion,
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(10))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build()
        );
    }

    GitHubUpdater(UpdateStateStore stateStore, Path currentJarPath, String mcVersion, String currentPluginVersion, HttpClient httpClient) {
        this.stateStore = stateStore;
        this.currentJarPath = currentJarPath;
        this.mcVersion = mcVersion;
        this.currentPluginVersion = currentPluginVersion;
        this.httpClient = httpClient;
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
        if (repo == null || !repo.trim().matches("[A-Za-z0-9._-]+/[A-Za-z0-9._-]+")) {
            return CompletableFuture.completedFuture(
                    UpdateResult.CheckResult.failure(channel, mcVersion, "config.yml 的 updater.repository 格式無效（應為 owner/repo）。")
            );
        }

        String apiUrl = API_BASE + repo.trim() + "/releases?per_page=25";
        return CompletableFuture.supplyAsync(() -> {
            try {
                HttpResponse<String> response = sendGetStringWithRedirects(apiUrl, Set.of("api.github.com"));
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
     * 下載指定版本的 JAR，驗證來源網域、SHA-256 雜湊與插件完整性後，刪除舊 JAR 並以新 JAR 取代。
     */
    public CompletableFuture<UpdateResult.InstallResult> downloadAndReplaceAsync(PluginConfig config, UpdateInfo target, UpdateChannel channel) {
        if (target == null) {
            return CompletableFuture.completedFuture(UpdateResult.InstallResult.failure("沒有可安裝的目標版本。"));
        }
        if (!isAllowedDownloadUrl(target.downloadUrl())) {
            return CompletableFuture.completedFuture(UpdateResult.InstallResult.failure(
                    "更新下載網址不受信任，僅允許 GitHub 官方 HTTPS 下載網域。"
            ));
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
                // 1. 透過白名單與安全重導向下載至暫存檔
                HttpResponse<InputStream> response = sendGetStreamWithRedirects(target.downloadUrl(), ALLOWED_DOWNLOAD_HOSTS);
                long written = 0L;
                try (InputStream in = response.body()) {
                    if (response.statusCode() < 200 || response.statusCode() >= 300) {
                        return UpdateResult.InstallResult.failure("下載更新失敗（HTTP " + response.statusCode() + "）。");
                    }
                    try (var out = Files.newOutputStream(tempFile)) {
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
                }
                if (written <= 0 || (target.assetSize() > 0 && written != target.assetSize())) {
                    return UpdateResult.InstallResult.failure(
                            "下載的檔案大小不完整（實際 " + written + " bytes，預期 " + target.assetSize() + " bytes）。"
                    );
                }

                // 2. 若發布資產提供 SHA-256 digest，強制比對檔案雜湊
                if (hasSha256Digest(target.digest()) && !verifySha256Digest(tempFile, target.digest())) {
                    return UpdateResult.InstallResult.failure("下載檔案的 SHA-256 雜湊驗證失敗，已中止更新。");
                }

                // 3. 驗證是否為合法插件 JAR（含 plugin.yml）
                if (!isValidPluginJar(tempFile)) {
                    return UpdateResult.InstallResult.failure("下載的檔案不是有效的 Minecraft 插件 JAR（缺少 plugin.yml 或檔案損毀）。");
                }

                // 4. 刪除舊 JAR 並取代為新 JAR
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

    static boolean isAllowedDownloadUrl(String rawUrl) {
        return isAllowedHttpsHost(rawUrl, ALLOWED_DOWNLOAD_HOSTS);
    }

    private static boolean isAllowedHttpsHost(String rawUrl, Set<String> allowedHosts) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return false;
        }
        try {
            URI uri = URI.create(rawUrl.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme())) {
                return false;
            }
            if (uri.getRawUserInfo() != null) {
                return false;
            }
            int port = uri.getPort();
            if (port != -1 && port != 443) {
                return false;
            }
            String host = uri.getHost();
            return host != null && allowedHosts.contains(host.toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    static boolean hasSha256Digest(String digest) {
        return digest != null && digest.trim().toLowerCase(Locale.ROOT).startsWith("sha256:");
    }

    static boolean verifySha256Digest(Path filePath, String rawDigest) throws IOException {
        if (rawDigest == null || rawDigest.isBlank()) {
            return false;
        }
        String trimmed = rawDigest.trim().toLowerCase(Locale.ROOT);
        if (!trimmed.startsWith("sha256:")) {
            return false;
        }
        String expectedHex = trimmed.substring("sha256:".length()).trim();
        if (!expectedHex.matches("[0-9a-f]{64}")) {
            return false;
        }
        byte[] actualBytes = computeSha256(filePath);
        byte[] expectedBytes = HexFormat.of().parseHex(expectedHex);
        return MessageDigest.isEqual(actualBytes, expectedBytes);
    }

    private static byte[] computeSha256(Path filePath) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            try (InputStream in = Files.newInputStream(filePath)) {
                int len;
                while ((len = in.read(buffer)) != -1) {
                    md.update(buffer, 0, len);
                }
            }
            return md.digest();
        } catch (NoSuchAlgorithmException ex) {
            throw new IOException("環境不支援 SHA-256 演算法", ex);
        }
    }

    private HttpResponse<String> sendGetStringWithRedirects(String initialUrl, Set<String> allowedHosts)
            throws IOException, InterruptedException {
        String currentUrl = initialUrl;
        for (int redirect = 0; redirect <= MAX_REDIRECTS; redirect++) {
            if (!isAllowedHttpsHost(currentUrl, allowedHosts)) {
                throw new IOException("不允許的連線網址：" + currentUrl);
            }
            URI uri = URI.create(currentUrl.trim());
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(uri)
                    .timeout(Duration.ofSeconds(15))
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", USER_AGENT)
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            int status = response.statusCode();
            if (isRedirectStatus(status)) {
                if (redirect >= MAX_REDIRECTS) {
                    throw new IOException("重導向次數過多");
                }
                String location = response.headers().firstValue("Location")
                        .orElseThrow(() -> new IOException("重導向缺少 Location 標頭"));
                currentUrl = uri.resolve(location.trim()).toString();
                continue;
            }
            return response;
        }
        throw new IOException("重導向次數過多");
    }

    private HttpResponse<InputStream> sendGetStreamWithRedirects(String initialUrl, Set<String> allowedHosts)
            throws IOException, InterruptedException {
        String currentUrl = initialUrl;
        for (int redirect = 0; redirect <= MAX_REDIRECTS; redirect++) {
            if (!isAllowedHttpsHost(currentUrl, allowedHosts)) {
                throw new IOException("更新下載網址不受信任：" + currentUrl);
            }
            URI uri = URI.create(currentUrl.trim());
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(uri)
                    .timeout(Duration.ofSeconds(60))
                    .header("User-Agent", USER_AGENT)
                    .GET()
                    .build();
            HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            int status = response.statusCode();
            if (isRedirectStatus(status)) {
                try (InputStream ignored = response.body()) {
                    if (redirect >= MAX_REDIRECTS) {
                        throw new IOException("下載重導向次數過多");
                    }
                    String location = response.headers().firstValue("Location")
                            .orElseThrow(() -> new IOException("下載重導向缺少 Location 標頭"));
                    currentUrl = uri.resolve(location.trim()).toString();
                }
                continue;
            }
            return response;
        }
        throw new IOException("下載重導向次數過多");
    }

    private static boolean isRedirectStatus(int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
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
