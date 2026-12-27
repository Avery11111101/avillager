package com.avery.avillager.i18n;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class LanguageManagerTest {

    private static ClassLoader mapClassLoader(Map<String, String> resources) {
        return new ClassLoader(LanguageManagerTest.class.getClassLoader()) {
            @Override
            public InputStream getResourceAsStream(String name) {
                String content = resources.get(name);
                if (content != null) {
                    return new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8));
                }
                return super.getResourceAsStream(name);
            }
        };
    }

    @Test
    void normalizesLanguageCodes() {
        assertEquals("zh_TW", LanguageManager.normalizeLanguageCode(null));
        assertEquals("zh_TW", LanguageManager.normalizeLanguageCode(""));
        assertEquals("zh_TW", LanguageManager.normalizeLanguageCode("zh-tw"));
        assertEquals("zh_TW", LanguageManager.normalizeLanguageCode("zh"));
        assertEquals("en_US", LanguageManager.normalizeLanguageCode("en-us"));
        assertEquals("en_US", LanguageManager.normalizeLanguageCode("en"));
    }

    @Test
    void createsAndAutoUpdatesLanguageFilesPreservingUserEdits(@TempDir Path tempDir) throws IOException {
        Map<String, String> v1 = Map.of(
                "lang/zh_TW.yml", "common:\n  hello: \"你好 {name}\"\n",
                "lang/en_US.yml", "common:\n  hello: \"Hello {name}\"\n"
        );
        LanguageManager managerV1 = new LanguageManager(tempDir, mapClassLoader(v1), null);
        managerV1.reload("zh_TW");

        Path zhFile = tempDir.resolve("lang/zh_TW.yml");
        Path enFile = tempDir.resolve("lang/en_US.yml");
        assertTrue(Files.exists(zhFile));
        assertTrue(Files.exists(enFile));
        assertEquals("你好 Avery", managerV1.get("common.hello", "name", "Avery"));

        // 使用者自訂翻譯
        Files.writeString(zhFile, "common:\n  hello: \"哈囉 {name}！\"\n", StandardCharsets.UTF_8);

        // 模擬插件新版新增鍵值
        Map<String, String> v2 = new HashMap<>();
        v2.put("lang/zh_TW.yml", "common:\n  hello: \"你好 {name}\"\n  bye: \"再見\"\n");
        v2.put("lang/en_US.yml", "common:\n  hello: \"Hello {name}\"\n  bye: \"Goodbye\"\n");

        LanguageManager managerV2 = new LanguageManager(tempDir, mapClassLoader(v2), null);
        managerV2.reload("zh_TW");

        // 原有自訂翻譯保留，新鍵值自動補上
        assertEquals("哈囉 Avery！", managerV2.get("common.hello", "name", "Avery"));
        assertEquals("再見", managerV2.get("common.bye"));
        assertEquals(List.of("common.bye"), managerV2.getLastAddedKeysByFile().get("lang/zh_TW.yml"));
        assertEquals(List.of("common.bye"), managerV2.getLastAddedKeysByFile().get("lang/en_US.yml"));

        // 切換英文並確認新鍵值已寫入磁碟
        managerV2.reload("en_US");
        assertEquals("en_US", managerV2.getActiveLanguage());
        assertEquals("Hello Avery", managerV2.get("common.hello", "name", "Avery"));
        assertEquals("Goodbye", managerV2.get("common.bye"));
    }

    @Test
    void fallsBackToDefaultLanguageWhenUnknown(@TempDir Path tempDir) {
        Map<String, String> resources = Map.of(
                "lang/zh_TW.yml", "plugin:\n  ok: \"成功\"\n",
                "lang/en_US.yml", "plugin:\n  ok: \"OK\"\n"
        );
        LanguageManager manager = new LanguageManager(tempDir, mapClassLoader(resources), null);
        manager.reload("fr_FR");

        assertEquals("zh_TW", manager.getActiveLanguage());
        assertEquals("成功", manager.get("plugin.ok"));
    }

    @Test
    void blocksPathTraversalAndFallsBackToDefault(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("secret.yml"), "plugin:\n  ok: \"HACKED\"\n", StandardCharsets.UTF_8);
        Map<String, String> resources = Map.of(
                "lang/zh_TW.yml", "plugin:\n  ok: \"成功\"\n",
                "lang/en_US.yml", "plugin:\n  ok: \"OK\"\n"
        );
        LanguageManager manager = new LanguageManager(tempDir, mapClassLoader(resources), null);
        manager.reload("../secret");

        assertEquals("zh_TW", manager.getActiveLanguage());
        assertEquals("成功", manager.get("plugin.ok"));
    }

    @Test
    void bundledLanguageFilesHaveIdenticalKeys() throws IOException {
        Path zhPath = Path.of("..", "avillager-plugin", "src", "main", "resources", "lang", "zh_TW.yml");
        Path enPath = Path.of("..", "avillager-plugin", "src", "main", "resources", "lang", "en_US.yml");
        if (!Files.exists(zhPath) || !Files.exists(enPath)) {
            return;
        }
        YamlConfiguration zh = YamlConfiguration.loadConfiguration(zhPath.toFile());
        YamlConfiguration en = YamlConfiguration.loadConfiguration(enPath.toFile());
        Set<String> zhKeys = zh.getKeys(true);
        Set<String> enKeys = en.getKeys(true);
        assertEquals(zhKeys, enKeys, "zh_TW.yml 與 en_US.yml 的語言鍵值必須完全一致");
    }
}
