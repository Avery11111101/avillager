package com.avery.avillager;

import com.avery.avillager.ai.DiscordBlueprintService;
import com.avery.avillager.api.VersionAdapter;
import com.avery.avillager.command.AvillagerCommand;
import com.avery.avillager.core.BotManager;
import com.avery.avillager.core.PluginConfig;
import com.avery.avillager.core.YamlAutoUpdater;
import com.avery.avillager.gui.GuiListener;
import com.avery.avillager.i18n.LanguageManager;
import com.avery.avillager.listener.BotProtectionListener;
import com.avery.avillager.updater.GitHubUpdater;
import com.avery.avillager.updater.UpdateNotifyListener;
import com.avery.avillager.updater.UpdateStateStore;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;

/**
 * avillager（聰明的村名）插件主入口。
 */
public final class AvillagerPlugin extends JavaPlugin {

    private PluginConfig pluginConfig;
    private LanguageManager languageManager;
    private BotManager botManager;
    private GitHubUpdater updater;

    @Override
    public void onEnable() {
        YamlAutoUpdater.FileUpdateResult configUpdateResult = syncConfigFile();
        reloadConfig();

        this.pluginConfig = new PluginConfig();
        this.pluginConfig.reload(getConfig());

        this.languageManager = new LanguageManager(
                getDataFolder().toPath(),
                getClass().getClassLoader(),
                getLogger()
        );
        this.languageManager.reload(this.pluginConfig.getLanguage());

        if (configUpdateResult.updated() && !configUpdateResult.addedKeys().isEmpty()) {
            getLogger().info(languageManager.get(
                    "plugin.config-updated",
                    "count", String.valueOf(configUpdateResult.addedKeys().size()),
                    "keys", String.join(", ", configUpdateResult.addedKeys())
            ));
        }

        String mcVersion = Bukkit.getMinecraftVersion();
        VersionAdapter adapter = AdapterFactory.resolve(mcVersion);
        if (adapter == null) {
            getLogger().severe(languageManager.get(
                    "plugin.unsupported-version",
                    "version", mcVersion,
                    "supported", AdapterFactory.getSupportedVersionsText()
            ));
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }
        getLogger().info(languageManager.get(
                "plugin.adapter-loaded",
                "version", mcVersion,
                "adapter", adapter.getTargetVersion()
        ));

        this.botManager = new BotManager(this, pluginConfig, adapter);
        this.botManager.loadAll();

        // 初始化 GitHub 自動更新器並清理前次更新遺留的舊 JAR（Windows 鎖檔保護）
        Path currentJar = resolveCurrentJarPath();
        UpdateStateStore updateStateStore = new UpdateStateStore(getDataFolder().toPath());
        if (updateStateStore.cleanupPendingOldJar(currentJar)) {
            getLogger().info(languageManager.get("plugin.updater-cleanup"));
        }
        this.updater = new GitHubUpdater(
                updateStateStore,
                currentJar,
                adapter.getTargetVersion(),
                getPluginMeta().getVersion()
        );

        DiscordBlueprintService discordService = new DiscordBlueprintService();

        // 註冊監聽器
        Bukkit.getPluginManager().registerEvents(new BotProtectionListener(botManager), this);
        Bukkit.getPluginManager().registerEvents(new GuiListener(botManager, discordService), this);
        Bukkit.getPluginManager().registerEvents(new UpdateNotifyListener(updater, pluginConfig, languageManager), this);

        // 註冊主指令 /avillager（別名 /abot）
        PluginCommand command = getCommand("avillager");
        if (command != null) {
            AvillagerCommand executor = new AvillagerCommand(this, botManager, discordService, updater, languageManager);
            command.setExecutor(executor);
            command.setTabCompleter(executor);
        }

        // 啟動隨從任務排程（每 1 tick 驅動一次）
        Bukkit.getScheduler().runTaskTimer(this, botManager::tickAll, 1L, 1L);

        // 啟動時非同步檢查更新
        if (pluginConfig.isUpdaterEnabled() && pluginConfig.isUpdaterCheckOnStartup()) {
            updater.checkForUpdateAsync(pluginConfig, null).thenAccept(result -> {
                if (!result.success()) {
                    getLogger().warning("[更新檢查] " + result.errorMessage());
                } else if (result.updateAvailable()) {
                    getLogger().info(languageManager.get(
                            "updater.console-found",
                            "channel", result.latest().channelLabel(),
                            "tag", result.latest().tagName(),
                            "mc_version", result.mcVersion()
                    ));
                } else {
                    getLogger().info(languageManager.get(
                            "updater.console-latest",
                            "channel", result.channel().getDisplayName(),
                            "tag", result.latest().tagName()
                    ));
                }
            });
        }

        getLogger().info(languageManager.get("plugin.enabled"));
    }

    @Override
    public void onDisable() {
        if (botManager != null) {
            botManager.saveAll();
        }
        String disabledMessage = (languageManager != null)
                ? languageManager.get("plugin.disabled")
                : "avillager（聰明的村名）已停用並完成資料存檔。";
        getLogger().info(disabledMessage);
    }

    private YamlAutoUpdater.FileUpdateResult syncConfigFile() {
        Path configPath = getDataFolder().toPath().resolve("config.yml");
        try (InputStream defaultIn = getResource("config.yml")) {
            return YamlAutoUpdater.updateFile(configPath, defaultIn);
        } catch (IOException ex) {
            getLogger().warning("自動更新 config.yml 失敗：" + ex.getMessage());
            saveDefaultConfig();
            return new YamlAutoUpdater.FileUpdateResult(false, false, java.util.List.of());
        }
    }

    public LanguageManager getLanguageManager() {
        return languageManager;
    }

    private Path resolveCurrentJarPath() {
        try {
            return Path.of(getFile().toURI()).toAbsolutePath().normalize();
        } catch (Exception ex) {
            return null;
        }
    }
}
