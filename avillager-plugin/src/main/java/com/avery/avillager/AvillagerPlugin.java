package com.avery.avillager;

import com.avery.avillager.ai.DiscordBlueprintService;
import com.avery.avillager.api.VersionAdapter;
import com.avery.avillager.command.AvillagerCommand;
import com.avery.avillager.core.BotManager;
import com.avery.avillager.core.PluginConfig;
import com.avery.avillager.gui.GuiListener;
import com.avery.avillager.listener.BotProtectionListener;
import com.avery.avillager.updater.GitHubUpdater;
import com.avery.avillager.updater.UpdateNotifyListener;
import com.avery.avillager.updater.UpdateStateStore;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

import java.nio.file.Path;

/**
 * avillager（聰明的村名）插件主入口。
 */
public final class AvillagerPlugin extends JavaPlugin {

    private PluginConfig pluginConfig;
    private BotManager botManager;
    private GitHubUpdater updater;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        String mcVersion = Bukkit.getMinecraftVersion();
        VersionAdapter adapter = AdapterFactory.resolve(mcVersion);
        if (adapter == null) {
            getLogger().severe("不支援的伺服器版本：" + mcVersion
                    + "！本插件目前僅支援：" + AdapterFactory.getSupportedVersionsText());
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }
        getLogger().info("偵測到 Minecraft 版本 " + mcVersion + "，已載入適配層：" + adapter.getTargetVersion());

        this.pluginConfig = new PluginConfig();
        this.pluginConfig.reload(getConfig());

        this.botManager = new BotManager(this, pluginConfig, adapter);
        this.botManager.loadAll();

        // 初始化 GitHub 自動更新器並清理前次更新遺留的舊 JAR（Windows 鎖檔保護）
        Path currentJar = resolveCurrentJarPath();
        UpdateStateStore updateStateStore = new UpdateStateStore(getDataFolder().toPath());
        if (updateStateStore.cleanupPendingOldJar(currentJar)) {
            getLogger().info("已自動清除前次更新遺留的舊版本插件檔案。");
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
        Bukkit.getPluginManager().registerEvents(new UpdateNotifyListener(updater, pluginConfig), this);

        // 註冊主指令 /avillager（別名 /abot）
        PluginCommand command = getCommand("avillager");
        if (command != null) {
            AvillagerCommand executor = new AvillagerCommand(this, botManager, discordService, updater);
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
                    getLogger().info("[更新檢查] 發現新版本（" + result.latest().channelLabel() + "）："
                            + result.latest().tagName() + "（MC " + result.mcVersion() + "），輸入 /avillager update install 即可更新。");
                } else {
                    getLogger().info("[更新檢查] 目前已是 " + result.channel().getDisplayName()
                            + " 最新版本（" + result.latest().tagName() + "）。");
                }
            });
        }

        getLogger().info("avillager（聰明的村名）已成功啟用！");
    }

    @Override
    public void onDisable() {
        if (botManager != null) {
            botManager.saveAll();
        }
        getLogger().info("avillager（聰明的村名）已停用並完成資料存檔。");
    }

    private Path resolveCurrentJarPath() {
        try {
            return Path.of(getFile().toURI()).toAbsolutePath().normalize();
        } catch (Exception ex) {
            return null;
        }
    }
}
