package com.avery.avillager;

import com.avery.avillager.ai.DiscordBlueprintService;
import com.avery.avillager.api.VersionAdapter;
import com.avery.avillager.command.AvillagerCommand;
import com.avery.avillager.core.BotManager;
import com.avery.avillager.core.PluginConfig;
import com.avery.avillager.gui.GuiListener;
import com.avery.avillager.listener.BotProtectionListener;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * avillager（聰明的村名）插件主入口。
 */
public final class AvillagerPlugin extends JavaPlugin {

    private PluginConfig pluginConfig;
    private BotManager botManager;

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

        DiscordBlueprintService discordService = new DiscordBlueprintService();

        // 註冊監聽器
        Bukkit.getPluginManager().registerEvents(new BotProtectionListener(botManager), this);
        Bukkit.getPluginManager().registerEvents(new GuiListener(botManager, discordService), this);

        // 註冊主指令 /avillager（別名 /abot）
        PluginCommand command = getCommand("avillager");
        if (command != null) {
            AvillagerCommand executor = new AvillagerCommand(this, botManager, discordService);
            command.setExecutor(executor);
            command.setTabCompleter(executor);
        }

        // 啟動隨從任務排程（每 1 tick 驅動一次）
        Bukkit.getScheduler().runTaskTimer(this, botManager::tickAll, 1L, 1L);

        getLogger().info("avillager（聰明的村名）已成功啟用！");
    }

    @Override
    public void onDisable() {
        if (botManager != null) {
            botManager.saveAll();
        }
        getLogger().info("avillager（聰明的村名）已停用並完成資料存檔。");
    }
}
