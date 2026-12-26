package com.avery.avillager.updater;

import com.avery.avillager.core.PluginConfig;
import com.avery.avillager.i18n.LanguageManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.jetbrains.annotations.Nullable;

/**
 * 當管理員登入伺服器且快取到可用更新時發送提示。
 */
public class UpdateNotifyListener implements Listener {

    private final GitHubUpdater updater;
    private final PluginConfig config;
    private final @Nullable LanguageManager languageManager;

    public UpdateNotifyListener(GitHubUpdater updater, PluginConfig config) {
        this(updater, config, null);
    }

    public UpdateNotifyListener(GitHubUpdater updater, PluginConfig config, @Nullable LanguageManager languageManager) {
        this.updater = updater;
        this.config = config;
        this.languageManager = languageManager;
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        if (!config.isUpdaterEnabled() || !config.isUpdaterNotifyAdminOnJoin()) {
            return;
        }
        Player player = event.getPlayer();
        if (!player.hasPermission("avillager.admin")) {
            return;
        }
        UpdateInfo latest = updater.getCachedLatest();
        if (latest == null) {
            return;
        }
        boolean available = GitHubReleaseParser.isUpdateAvailable(
                latest,
                player.getServer().getPluginManager().getPlugin("avillager") != null
                        ? player.getServer().getPluginManager().getPlugin("avillager").getPluginMeta().getVersion()
                        : "",
                updater.getStateStore().getLastInstalledTag()
        );
        if (!available) {
            return;
        }
        String channelKey = latest.prerelease() ? "prerelease" : "release";
        if (languageManager != null) {
            player.sendMessage(languageManager.component(
                    "updater.join-found", NamedTextColor.GOLD,
                    "channel", latest.channelLabel(),
                    "tag", latest.tagName(),
                    "mc_version", updater.getMcVersion()
            ));
            player.sendMessage(languageManager.component(
                    "updater.join-install-hint", NamedTextColor.YELLOW,
                    "channel_key", channelKey
            ));
            return;
        }
        player.sendMessage(Component.text(
                "[avillager] 偵測到新版本（" + latest.channelLabel() + "）："
                        + latest.tagName() + "（MC " + updater.getMcVersion() + "）",
                NamedTextColor.GOLD
        ));
        player.sendMessage(Component.text(
                "輸入 /avillager update install " + channelKey
                        + " 即可自動刪除舊檔並更新！",
                NamedTextColor.YELLOW
        ));
    }
}
