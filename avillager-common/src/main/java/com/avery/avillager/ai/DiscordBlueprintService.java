package com.avery.avillager.ai;

import com.avery.avillager.core.PluginConfig;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Discord 藍圖上傳與讀取服務（使用內建 HttpClient，無額外外部依賴）。
 * - 上傳：透過 {@code discord.webhook-url} 將 AI 提示詞或建築需求發送至指定 Discord 頻道。
 * - 讀取：可從指定 URL（如 Discord 附件連結），或透過 Bot Token 從設定的頻道讀取最新訊息/附件文字。
 */
public final class DiscordBlueprintService {

    public record FetchResult(
            boolean success,
            String content,
            byte[] rawBytes,
            String filename,
            String sourceLabel,
            String errorMessage
    ) {
        public boolean isLitematic() {
            return LitematicParser.isLitematicFileName(filename) || NbtReader.isGzip(rawBytes);
        }

        public static FetchResult failure(String errorMessage) {
            return new FetchResult(false, null, null, null, null, errorMessage);
        }
    }

    public record UploadResult(boolean success, String errorMessage) {
    }

    private static final Pattern ATTACHMENT_URL_PATTERN = Pattern.compile("\"url\"\\s*:\\s*\"(https://[^\"]+)\"");
    private static final Pattern FILENAME_PATTERN = Pattern.compile("\"filename\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"");
    private static final Pattern CONTENT_PATTERN = Pattern.compile("\"content\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"");
    private static final int MAX_REDIRECTS = 3;

    private final HttpClient httpClient;

    public DiscordBlueprintService() {
        this(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build());
    }

    DiscordBlueprintService(HttpClient httpClient) {
        this.httpClient = httpClient;
    }

    /**
     * 非同步上傳文字內容（例如 AI 提示詞或建築藍圖指令）至 Discord Webhook。
     */
    public CompletableFuture<UploadResult> uploadToWebhookAsync(PluginConfig config, String content, String username) {
        if (!config.isDiscordEnabled()) {
            return CompletableFuture.completedFuture(
                    new UploadResult(false, "Discord 功能尚未啟用，請先於 config.yml 設定 discord.enabled: true。")
            );
        }
        String webhookUrl = config.getDiscordWebhookUrl();
        if (webhookUrl == null || webhookUrl.isBlank()) {
            return CompletableFuture.completedFuture(
                    new UploadResult(false, "尚未設定 discord.webhook-url。")
            );
        }
        if (content == null || content.isBlank()) {
            return CompletableFuture.completedFuture(new UploadResult(false, "上傳內容不可為空。"));
        }

        String truncated = (content.length() > 1900) ? content.substring(0, 1900) + "\n...(已截斷)" : content;
        String jsonBody = "{\"username\":\"" + escapeJson(username == null ? "avillager" : username)
                + "\",\"content\":\"" + escapeJson(truncated) + "\"}";

        return CompletableFuture.supplyAsync(() -> {
            try {
                URI webhookUri = validateAndResolveUri(webhookUrl.trim(), true);
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(webhookUri)
                        .timeout(Duration.ofSeconds(15))
                        .header("Content-Type", "application/json; charset=UTF-8")
                        .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8))
                        .build();
                HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (response.statusCode() >= 200 && response.statusCode() < 300) {
                    return new UploadResult(true, null);
                }
                return new UploadResult(false, "Discord Webhook 回應錯誤（HTTP " + response.statusCode() + "）。");
            } catch (IllegalArgumentException | IOException | InterruptedException ex) {
                if (ex instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                return new UploadResult(false, "上傳失敗：" + ex.getMessage());
            }
        });
    }

    /**
     * 非同步讀取建築藍圖內容。若 {@code urlOrMessageId} 為網址則直接下載（僅允許受信任的 Discord HTTPS 網址）；否則從設定的 Discord 頻道讀取最新訊息/附件。
     */
    public CompletableFuture<FetchResult> fetchBlueprintAsync(PluginConfig config, String urlOrMessageId) {
        int maxBytes = config.getDiscordMaxFileBytes();
        if (urlOrMessageId != null) {
            String trimmed = urlOrMessageId.trim();
            String lower = trimmed.toLowerCase(Locale.ROOT);
            if (lower.startsWith("https://") || lower.startsWith("http://") || trimmed.contains("://")) {
                return CompletableFuture.supplyAsync(() -> downloadBlueprint(trimmed, extractFileNameFromUrl(trimmed), maxBytes, "指定網址藍圖"));
            }
        }

        if (!config.isDiscordEnabled()) {
            return CompletableFuture.completedFuture(
                    FetchResult.failure("Discord 頻道讀取尚未啟用。你也可以直接貼上網址：/avillager dc fetch <藍圖網址>")
            );
        }

        String token = config.getDiscordBotToken();
        String channelId = config.getDiscordChannelId();
        if (token == null || token.isBlank() || channelId == null || channelId.isBlank()) {
            return CompletableFuture.completedFuture(
                    FetchResult.failure("尚未設定 discord.bot-token 或 discord.channel-id。請至 config.yml 補齊後 /avillager reload。")
            );
        }

        return CompletableFuture.supplyAsync(() -> fetchFromDiscordChannel(token.trim(), channelId.trim(), urlOrMessageId, maxBytes));
    }

    private FetchResult fetchFromDiscordChannel(String botToken, String channelId, String messageId, int maxBytes) {
        if (channelId == null || !channelId.matches("\\d+")) {
            return FetchResult.failure("無效的 Discord 頻道 ID 格式（僅允許數字）。");
        }
        try {
            String endpoint = (messageId != null && messageId.matches("\\d+"))
                    ? "https://discord.com/api/v10/channels/" + channelId + "/messages/" + messageId
                    : "https://discord.com/api/v10/channels/" + channelId + "/messages?limit=5";

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(endpoint))
                    .timeout(Duration.ofSeconds(15))
                    .header("Authorization", "Bot " + botToken)
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return FetchResult.failure("讀取 Discord 頻道失敗（HTTP " + response.statusCode() + "），請確認 Bot Token 與頻道權限。");
            }

            String json = response.body();
            // 優先讀取附件網址（例如 .litematic / .txt / .blueprint 檔案），下載前會經過白名單與 IP 驗證
            Matcher attachMatcher = ATTACHMENT_URL_PATTERN.matcher(json);
            if (attachMatcher.find()) {
                String attachUrl = attachMatcher.group(1).replace("\\/", "/");
                String filename = extractFileNameFromUrl(attachUrl);
                Matcher nameMatcher = FILENAME_PATTERN.matcher(json);
                if (nameMatcher.find()) {
                    String jsonName = unescapeJson(nameMatcher.group(1)).trim();
                    if (!jsonName.isEmpty()) {
                        filename = jsonName;
                    }
                }
                return downloadBlueprint(attachUrl, filename, maxBytes, filename != null ? filename : "Discord 附件藍圖");
            }

            // 否則讀取訊息文字內容
            Matcher contentMatcher = CONTENT_PATTERN.matcher(json);
            while (contentMatcher.find()) {
                String decoded = unescapeJson(contentMatcher.group(1)).trim();
                if (!decoded.isEmpty()) {
                    return new FetchResult(true, decoded, null, null, "Discord 頻道訊息", null);
                }
            }
            return FetchResult.failure("Discord 頻道中找不到可用的藍圖訊息或附件。");
        } catch (IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return FetchResult.failure("連線 Discord 失敗：" + ex.getMessage());
        }
    }

    FetchResult downloadBlueprint(String url, String filename, int maxBytes, String label) {
        if (maxBytes <= 0) {
            return FetchResult.failure("藍圖檔案大小上限設定無效。");
        }
        try {
            String currentUrl = url;
            for (int redirectCount = 0; redirectCount <= MAX_REDIRECTS; redirectCount++) {
                URI targetUri = validateAndResolveUri(currentUrl, false);
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(targetUri)
                        .timeout(Duration.ofSeconds(15))
                        .GET()
                        .build();
                HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
                int status = response.statusCode();

                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    try (InputStream ignored = response.body()) {
                        if (redirectCount >= MAX_REDIRECTS) {
                            return FetchResult.failure("下載藍圖失敗：重導向次數過多。");
                        }
                        String location = response.headers().firstValue("Location").orElse("");
                        if (location.isBlank()) {
                            return FetchResult.failure("下載藍圖失敗：重導向缺少 Location 標頭。");
                        }
                        currentUrl = targetUri.resolve(location.trim()).toString();
                    }
                    continue;
                }

                try (InputStream in = response.body()) {
                    if (status < 200 || status >= 300) {
                        return FetchResult.failure("下載藍圖失敗（HTTP " + status + "）。");
                    }
                    OptionalLong contentLength = response.headers().firstValueAsLong("Content-Length");
                    if (contentLength.isPresent() && contentLength.getAsLong() > maxBytes) {
                        return FetchResult.failure("藍圖檔案過大（" + contentLength.getAsLong() + " bytes，上限 " + maxBytes + " bytes）。");
                    }
                    byte[] body = readBoundedBytes(in, maxBytes);
                    boolean isBinary = LitematicParser.isLitematicFileName(filename)
                            || LitematicParser.isLitematicFileName(currentUrl)
                            || NbtReader.isGzip(body);
                    String textContent = isBinary ? null : new String(body, StandardCharsets.UTF_8);
                    return new FetchResult(true, textContent, body, filename, label, null);
                }
            }
            return FetchResult.failure("下載藍圖失敗：重導向次數過多。");
        } catch (IllegalArgumentException | IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return FetchResult.failure("下載藍圖失敗：" + ex.getMessage());
        }
    }

    /**
     * 邊讀取串流邊累計位元組數，超過 {@code maxBytes} 立即中斷並拋出例外，避免先全部載入記憶體。
     */
    static byte[] readBoundedBytes(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        int len;
        while ((len = in.read(buffer)) != -1) {
            if (len > maxBytes - total) {
                throw new IOException("藍圖檔案過大，超過上限 " + maxBytes + " bytes");
            }
            out.write(buffer, 0, len);
            total += len;
        }
        return out.toByteArray();
    }

    static URI validateBlueprintUriSyntax(String rawUrl) {
        return validateUriSyntax(rawUrl, false);
    }

    static URI validateWebhookUriSyntax(String rawUrl) {
        return validateUriSyntax(rawUrl, true);
    }

    private static URI validateAndResolveUri(String rawUrl, boolean allowDiscordApiHost) throws IOException {
        URI uri = validateUriSyntax(rawUrl, allowDiscordApiHost);
        InetAddress[] resolved = InetAddress.getAllByName(uri.getHost());
        validatePublicAddresses(resolved);
        return uri;
    }

    private static URI validateUriSyntax(String rawUrl, boolean allowDiscordApiHost) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new IllegalArgumentException("網址不可為空。");
        }
        URI uri = URI.create(rawUrl.trim());
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalArgumentException("僅允許 HTTPS 協定網址。");
        }
        if (uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("網址不可包含使用者驗證資訊。");
        }
        int port = uri.getPort();
        if (port != -1 && port != 443) {
            throw new IllegalArgumentException("不允許非標準 HTTPS 連接埠：" + port);
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("網址缺少有效主機名稱。");
        }
        String normalizedHost = host.toLowerCase(Locale.ROOT);
        boolean allowed = allowDiscordApiHost
                ? isAllowedWebhookHost(normalizedHost)
                : isAllowedBlueprintHost(normalizedHost);
        if (!allowed) {
            throw new IllegalArgumentException("不允許的來源主機：" + normalizedHost);
        }
        return uri;
    }

    private static boolean isAllowedBlueprintHost(String host) {
        return host.equals("cdn.discordapp.com")
                || host.equals("media.discordapp.net")
                || isSubdomainOf(host, "discordapp.com")
                || isSubdomainOf(host, "discordapp.net");
    }

    private static boolean isAllowedWebhookHost(String host) {
        return host.equals("discord.com")
                || host.equals("discordapp.com")
                || isSubdomainOf(host, "discord.com")
                || isSubdomainOf(host, "discordapp.com");
    }

    private static boolean isSubdomainOf(String host, String baseDomain) {
        return !host.startsWith(".")
                && !host.contains("..")
                && host.endsWith("." + baseDomain)
                && host.length() > baseDomain.length() + 1;
    }

    /**
     * 檢查 DNS 解析出的所有 IP 位址皆為公開可路由位址，阻擋 SSRF 存取本機、區域網路或保留位址。
     */
    static void validatePublicAddresses(InetAddress[] addresses) throws IOException {
        if (addresses == null || addresses.length == 0) {
            throw new IOException("無法解析目標主機的 DNS 位址。");
        }
        for (InetAddress addr : addresses) {
            if (addr.isAnyLocalAddress()
                    || addr.isLoopbackAddress()
                    || addr.isLinkLocalAddress()
                    || addr.isSiteLocalAddress()
                    || addr.isMulticastAddress()
                    || isReservedAddress(addr)) {
                throw new IOException("目標主機解析至不允許的內部或保留 IP 位址。");
            }
        }
    }

    private static boolean isReservedAddress(InetAddress addr) {
        byte[] raw = addr.getAddress();
        if (raw.length == 4) {
            int b0 = raw[0] & 0xFF;
            int b1 = raw[1] & 0xFF;
            // 0.0.0.0/8 與 CGNAT 100.64.0.0/10
            return b0 == 0 || (b0 == 100 && (b1 & 0xC0) == 64);
        }
        if (raw.length == 16) {
            // IPv6 Unique Local Address (fc00::/7)
            return (raw[0] & 0xFE) == 0xFC;
        }
        return false;
    }

    private static String extractFileNameFromUrl(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        String clean = url;
        int q = clean.indexOf('?');
        if (q >= 0) {
            clean = clean.substring(0, q);
        }
        int slash = clean.lastIndexOf('/');
        if (slash >= 0 && slash + 1 < clean.length()) {
            return clean.substring(slash + 1);
        }
        return null;
    }

    private static String escapeJson(String input) {
        StringBuilder sb = new StringBuilder(input.length() + 16);
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    private static String unescapeJson(String input) {
        StringBuilder sb = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c == '\\' && i + 1 < input.length()) {
                char next = input.charAt(++i);
                switch (next) {
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case '"' -> sb.append('"');
                    case '\\' -> sb.append('\\');
                    case '/' -> sb.append('/');
                    default -> sb.append(next);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
