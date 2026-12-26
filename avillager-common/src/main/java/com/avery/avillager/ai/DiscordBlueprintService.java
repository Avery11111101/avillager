package com.avery.avillager.ai;

import com.avery.avillager.core.PluginConfig;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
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

    private final HttpClient httpClient;

    public DiscordBlueprintService() {
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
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
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(webhookUrl.trim()))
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
     * 非同步讀取建築藍圖內容。若 {@code urlOrMessageId} 為 HTTPS 網址則直接下載；否則從設定的 Discord 頻道讀取最新訊息/附件。
     */
    public CompletableFuture<FetchResult> fetchBlueprintAsync(PluginConfig config, String urlOrMessageId) {
        int maxBytes = config.getDiscordMaxFileBytes();
        if (urlOrMessageId != null && (urlOrMessageId.startsWith("https://") || urlOrMessageId.startsWith("http://"))) {
            String trimmedUrl = urlOrMessageId.trim();
            return CompletableFuture.supplyAsync(() -> downloadBlueprint(trimmedUrl, extractFileNameFromUrl(trimmedUrl), maxBytes, "指定網址藍圖"));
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
            // 優先讀取附件網址（例如 .litematic / .txt / .blueprint 檔案）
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

    private FetchResult downloadBlueprint(String url, String filename, int maxBytes, String label) {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(15))
                    .GET()
                    .build();
            HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return FetchResult.failure("下載藍圖失敗（HTTP " + response.statusCode() + "）。");
            }
            byte[] body = response.body();
            if (body.length > maxBytes) {
                return FetchResult.failure("藍圖檔案過大（" + body.length + " bytes，上限 " + maxBytes + " bytes）。");
            }
            boolean isBinary = LitematicParser.isLitematicFileName(filename)
                    || LitematicParser.isLitematicFileName(url)
                    || NbtReader.isGzip(body);
            String textContent = isBinary ? null : new String(body, StandardCharsets.UTF_8);
            return new FetchResult(true, textContent, body, filename, label, null);
        } catch (IllegalArgumentException | IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return FetchResult.failure("下載藍圖失敗：" + ex.getMessage());
        }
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
