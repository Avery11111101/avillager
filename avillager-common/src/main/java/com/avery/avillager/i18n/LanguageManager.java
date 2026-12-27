package com.avery.avillager.i18n;

import com.avery.avillager.core.YamlAutoUpdater;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/**
 * 多語言管理器（預設提供繁體中文 zh_TW 與英文 en_US）。
 * <p>
 * 每次載入或重新載入時，都會透過 {@link YamlAutoUpdater} 自動將內建語言檔的新鍵值
 * 補進使用者的 {@code plugins/avillager/lang/*.yml}，同時完整保留使用者原有的翻譯修改。
 */
public class LanguageManager {

    public static final String DEFAULT_LANGUAGE = "zh_TW";
    public static final List<String> SUPPORTED_LANGUAGES = List.of("zh_TW", "en_US");

    private final Path langDir;
    private final ClassLoader resourceLoader;
    private final Logger logger;

    private String activeLanguage = DEFAULT_LANGUAGE;
    private YamlConfiguration activeConfig = new YamlConfiguration();
    private YamlConfiguration activeFallback = new YamlConfiguration();
    private YamlConfiguration defaultFallback = new YamlConfiguration();
    private Map<String, List<String>> lastAddedKeysByFile = new LinkedHashMap<>();

    public LanguageManager(Path dataFolder, ClassLoader resourceLoader, Logger logger) {
        this.langDir = dataFolder.resolve("lang");
        this.resourceLoader = resourceLoader;
        this.logger = logger;
    }

    /**
     * 正規化語言代碼（例如 zh-tw → zh_TW、en → en_US）。
     */
    public static String normalizeLanguageCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_LANGUAGE;
        }
        String normalized = raw.trim().replace('-', '_').toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "zh", "zh_tw", "zh_hant", "zh_hk", "tw" -> "zh_TW";
            case "en", "en_us", "en_gb" -> "en_US";
            default -> raw.trim().replace('-', '_');
        };
    }

    /**
     * 初始化／重新載入語言系統，並自動補齊所有內建語言檔缺少的新鍵值。
     */
    public void reload(String requestedLanguage) {
        this.lastAddedKeysByFile = new LinkedHashMap<>();
        try {
            if (!Files.exists(langDir)) {
                Files.createDirectories(langDir);
            }
        } catch (IOException ex) {
            logWarning("無法建立語言資料夾：" + ex.getMessage());
        }

        // 先確保與自動更新所有內建語言檔（繁中與英文）
        for (String lang : SUPPORTED_LANGUAGES) {
            syncBundledLanguageFile(lang);
        }

        // 載入內建繁體中文作為最終回退來源
        this.defaultFallback = loadBundledYaml(DEFAULT_LANGUAGE);

        Path normalizedLangDir = langDir.toAbsolutePath().normalize();
        String targetLang = normalizeLanguageCode(requestedLanguage);
        Path targetFile = langDir.resolve(targetLang + ".yml").toAbsolutePath().normalize();
        if (!targetFile.startsWith(normalizedLangDir) || targetFile.equals(normalizedLangDir)) {
            logWarning("偵測到不合法的語言路徑（" + targetLang + "），已自動回退為預設語言 " + DEFAULT_LANGUAGE + "。");
            targetLang = DEFAULT_LANGUAGE;
            targetFile = normalizedLangDir.resolve(targetLang + ".yml");
        } else if (!Files.exists(targetFile)) {
            logWarning("找不到語言檔 lang/" + targetLang + ".yml，已自動回退為預設語言 " + DEFAULT_LANGUAGE + "。");
            targetLang = DEFAULT_LANGUAGE;
            targetFile = normalizedLangDir.resolve(targetLang + ".yml");
        }

        this.activeLanguage = targetLang;
        this.activeFallback = loadBundledYaml(targetLang);
        this.activeConfig = Files.exists(targetFile)
                ? YamlConfiguration.loadConfiguration(targetFile.toFile())
                : new YamlConfiguration();
    }

    private void syncBundledLanguageFile(String langCode) {
        String resourcePath = "lang/" + langCode + ".yml";
        Path targetFile = langDir.resolve(langCode + ".yml");
        try (InputStream in = resourceLoader.getResourceAsStream(resourcePath)) {
            if (in == null) {
                return;
            }
            YamlAutoUpdater.FileUpdateResult result = YamlAutoUpdater.updateFile(targetFile, in);
            if (result.created()) {
                logInfo("已建立預設語言檔：" + resourcePath);
            } else if (result.updated() && !result.addedKeys().isEmpty()) {
                lastAddedKeysByFile.put(resourcePath, result.addedKeys());
                logInfo("已自動更新語言檔 " + resourcePath + "，新增 " + result.addedKeys().size()
                        + " 個鍵值（原有翻譯已保留）。");
            }
        } catch (IOException ex) {
            logWarning("自動更新語言檔 " + resourcePath + " 失敗：" + ex.getMessage());
        }
    }

    private YamlConfiguration loadBundledYaml(String langCode) {
        String resourcePath = "lang/" + langCode + ".yml";
        try (InputStream in = resourceLoader.getResourceAsStream(resourcePath)) {
            if (in == null) {
                return new YamlConfiguration();
            }
            try (InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                return YamlConfiguration.loadConfiguration(reader);
            }
        } catch (IOException ex) {
            return new YamlConfiguration();
        }
    }

    /**
     * 取得指定鍵值的翻譯字串；若當前語言缺少則依序回退至內建語言與預設繁體中文。
     */
    public String get(String key) {
        String value = activeConfig.getString(key);
        if (value == null) {
            value = activeFallback.getString(key);
        }
        if (value == null) {
            value = defaultFallback.getString(key);
        }
        return (value != null) ? value : key;
    }

    /**
     * 取得翻譯字串並替換 {key} 佔位符。
     */
    public String get(String key, Map<String, String> placeholders) {
        String text = get(key);
        if (placeholders == null || placeholders.isEmpty()) {
            return text;
        }
        for (Map.Entry<String, String> entry : placeholders.entrySet()) {
            text = text.replace("{" + entry.getKey() + "}", entry.getValue() == null ? "" : entry.getValue());
        }
        return text;
    }

    /**
     * 取得翻譯字串並以 key, value 成對參數替換 {key} 佔位符。
     */
    public String get(String key, String... keyValuePairs) {
        String text = get(key);
        for (int i = 0; i + 1 < keyValuePairs.length; i += 2) {
            String k = keyValuePairs[i];
            String v = keyValuePairs[i + 1];
            text = text.replace("{" + k + "}", v == null ? "" : v);
        }
        return text;
    }

    /**
     * 取得翻譯字串清單（適用於 GUI Lore 等多行文字）。
     */
    public List<String> getList(String key) {
        if (activeConfig.isList(key)) {
            return new ArrayList<>(activeConfig.getStringList(key));
        }
        if (activeFallback.isList(key)) {
            return new ArrayList<>(activeFallback.getStringList(key));
        }
        if (defaultFallback.isList(key)) {
            return new ArrayList<>(defaultFallback.getStringList(key));
        }
        return List.of();
    }

    /**
     * 直接回傳 Adventure Component 訊息。
     */
    public Component component(String key, NamedTextColor color, String... keyValuePairs) {
        return Component.text(get(key, keyValuePairs), color);
    }

    public String getActiveLanguage() {
        return activeLanguage;
    }

    public Path getLangDir() {
        return langDir;
    }

    /**
     * 最近一次 reload 自動補齊的新鍵值（依資源路徑分組）。
     */
    public Map<String, List<String>> getLastAddedKeysByFile() {
        return Collections.unmodifiableMap(lastAddedKeysByFile);
    }

    private void logInfo(String message) {
        if (logger != null) {
            logger.info(message);
        }
    }

    private void logWarning(String message) {
        if (logger != null) {
            logger.warning(message);
        }
    }
}
