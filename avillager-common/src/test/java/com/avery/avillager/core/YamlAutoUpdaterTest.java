package com.avery.avillager.core;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class YamlAutoUpdaterTest {

    @Test
    void preservesExistingValuesAndAddsMissingKeysAndSections() {
        String existing = """
                # 使用者原本的註解
                max-bots-per-player: 5
                custom-user-key: keep-me

                protection:
                  invulnerable: true
                  disable-trading: false
                """;

        String defaults = """
                # 預設語言
                language: zh_TW
                max-bots-per-player: 1
                inventory-size: 27

                protection:
                  invulnerable: false
                  prevent-owner-damage: true
                  disable-trading: true

                # 新增的更新區塊
                updater:
                  enabled: true
                  channel: release
                """;

        YamlAutoUpdater.MergeResult result = YamlAutoUpdater.merge(existing, defaults);
        assertTrue(result.changed());
        assertEquals(
                List.of("language", "inventory-size", "protection.prevent-owner-damage", "updater", "updater.enabled", "updater.channel"),
                result.addedKeys()
        );

        YamlConfiguration merged = YamlConfiguration.loadConfiguration(new StringReader(result.mergedContent()));
        // 原有資料必須完全保留
        assertEquals(5, merged.getInt("max-bots-per-player"));
        assertEquals("keep-me", merged.getString("custom-user-key"));
        assertTrue(merged.getBoolean("protection.invulnerable"));
        assertFalse(merged.getBoolean("protection.disable-trading"));
        // 缺漏的新鍵值必須補上預設值
        assertEquals("zh_TW", merged.getString("language"));
        assertEquals(27, merged.getInt("inventory-size"));
        assertTrue(merged.getBoolean("protection.prevent-owner-damage"));
        assertTrue(merged.getBoolean("updater.enabled"));
        assertEquals("release", merged.getString("updater.channel"));
        // 註解保留檢查
        assertTrue(result.mergedContent().contains("# 使用者原本的註解"));
        assertTrue(result.mergedContent().contains("# 新增的更新區塊"));
    }

    @Test
    void returnsUnchangedWhenAllKeysExist() {
        String existing = """
                language: en_US
                max-bots-per-player: 3
                protection:
                  invulnerable: true
                """;
        String defaults = """
                language: zh_TW
                max-bots-per-player: 1
                protection:
                  invulnerable: false
                """;

        YamlAutoUpdater.MergeResult result = YamlAutoUpdater.merge(existing, defaults);
        assertFalse(result.changed());
        assertTrue(result.addedKeys().isEmpty());
    }

    @Test
    void updatesFileOnlyWhenNeeded(@TempDir Path tempDir) throws IOException {
        Path configFile = tempDir.resolve("config.yml");
        String defaults = """
                language: zh_TW
                feature:
                  enabled: true
                """;

        YamlAutoUpdater.FileUpdateResult first = YamlAutoUpdater.updateFile(configFile, defaults);
        assertTrue(first.created());
        assertFalse(first.updated());

        // 沒有新鍵值時不應改寫檔案
        YamlAutoUpdater.FileUpdateResult second = YamlAutoUpdater.updateFile(configFile, defaults);
        assertFalse(second.created());
        assertFalse(second.updated());

        // 模擬插件新增欄位且使用者修改了原本數值
        Files.writeString(configFile, "language: en_US\nfeature:\n  enabled: false\n", StandardCharsets.UTF_8);
        String nextDefaults = """
                language: zh_TW
                feature:
                  enabled: true
                  # 新選項
                  interval: 10
                """;

        YamlAutoUpdater.FileUpdateResult third = YamlAutoUpdater.updateFile(configFile, nextDefaults);
        assertFalse(third.created());
        assertTrue(third.updated());
        assertEquals(List.of("feature.interval"), third.addedKeys());

        YamlConfiguration loaded = YamlConfiguration.loadConfiguration(configFile.toFile());
        assertEquals("en_US", loaded.getString("language"));
        assertFalse(loaded.getBoolean("feature.enabled"));
        assertEquals(10, loaded.getInt("feature.interval"));
    }

    @Test
    void handlesCrlfAndEmptyStringValues() {
        String existing = "discord:\r\n  enabled: true\r\n  bot-token: \"\"\r\n";
        String defaults = "discord:\r\n  enabled: false\r\n  bot-token: \"\"\r\n  channel-id: \"\"\r\n";

        YamlAutoUpdater.MergeResult result = YamlAutoUpdater.merge(existing, defaults);
        assertTrue(result.changed());
        assertEquals(List.of("discord.channel-id"), result.addedKeys());

        YamlConfiguration loaded = YamlConfiguration.loadConfiguration(new StringReader(result.mergedContent()));
        assertTrue(loaded.getBoolean("discord.enabled"));
        assertEquals("", loaded.getString("discord.bot-token"));
        assertEquals("", loaded.getString("discord.channel-id"));
    }
}
