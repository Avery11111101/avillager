package com.avery.avillager.core;

import com.avery.avillager.api.BotEntityType;
import com.avery.avillager.api.DropPolicy;
import com.avery.avillager.api.InventoryMode;
import com.avery.avillager.i18n.LanguageManager;
import com.avery.avillager.updater.UpdateChannel;
import org.bukkit.configuration.file.FileConfiguration;

/**
 * 集中管理 config.yml 的設定值。
 */
public class PluginConfig {

    private String language = LanguageManager.DEFAULT_LANGUAGE;
    private BotEntityType entityType = BotEntityType.MANNEQUIN;
    private int maxBotsPerPlayer = 1;
    private int inventorySize = 27;
    private InventoryMode defaultInventoryMode = InventoryMode.SHARED;
    private boolean allowPlayerInventoryModeSwitch = true;

    private boolean invulnerable = false;
    private boolean preventOwnerDamage = true;
    private boolean disableTrading = true;
    private DropPolicy dropPolicy = DropPolicy.INHERIT;
    private boolean autoRespawnNearPlayer = true;
    private int respawnDelayTicks = 40;
    private boolean walkBackToDeathLocation = true;

    private double followDistance = 3.5;
    private double followTeleportDistance = 20.0;
    private boolean guardEnabled = true;
    private double guardRange = 12.0;
    private double guardAttackDamage = 4.0;
    private int guardAttackCooldownTicks = 20;
    private int fillIntervalTicks = 5;
    private double mineSpeedMultiplier = 1.0;
    private int toolMinDurabilityReserve = 1;
    private boolean allowFreeScaffold = true;
    private double dropAbsorbRadius = 2.5;
    private double pickupScanRadius = 12.0;
    private boolean requireLineOfSight = true;
    private double placeReach = 4.5;
    private double lookAngleTolerance = 25.0;
    private boolean checkBukkitProtectionEvents = true;

    private boolean discordEnabled = false;
    private String discordBotToken = "";
    private String discordChannelId = "";
    private String discordWebhookUrl = "";
    private int discordMaxFileBytes = 524_288;

    private boolean updaterEnabled = true;
    private UpdateChannel updaterChannel = UpdateChannel.RELEASE;
    private String updaterRepository = "Avery11111101/avillager";
    private boolean updaterCheckOnStartup = true;
    private boolean updaterNotifyAdminOnJoin = true;
    private long updaterMaxDownloadBytes = 52_428_800L;

    public void reload(FileConfiguration config) {
        this.language = LanguageManager.normalizeLanguageCode(
                config.getString("language", LanguageManager.DEFAULT_LANGUAGE)
        );
        this.entityType = BotEntityType.fromConfig(config.getString("appearance.entity-type", "mannequin"));
        this.maxBotsPerPlayer = Math.max(1, config.getInt("max-bots-per-player", 1));
        int rawSize = config.getInt("inventory-size", 27);
        this.inventorySize = (rawSize == 54) ? 54 : 27;
        this.defaultInventoryMode = InventoryMode.fromString(config.getString("inventory-mode", "shared"));
        this.allowPlayerInventoryModeSwitch = config.getBoolean("allow-player-inventory-mode-switch", true);

        this.invulnerable = config.getBoolean("protection.invulnerable", false);
        this.preventOwnerDamage = config.getBoolean("protection.prevent-owner-damage", true);
        this.disableTrading = config.getBoolean("protection.disable-trading", true);
        this.dropPolicy = DropPolicy.fromConfig(config.getString("protection.drop-inventory-on-death", "inherit"));
        this.autoRespawnNearPlayer = config.getBoolean("death.auto-respawn-near-player", true);
        this.respawnDelayTicks = Math.max(1, config.getInt("death.respawn-delay-ticks", 40));
        this.walkBackToDeathLocation = config.getBoolean("death.walk-back-to-death-location", true);

        this.followDistance = Math.max(1.5, config.getDouble("behavior.follow-distance", 3.5));
        this.followTeleportDistance = Math.max(8.0, config.getDouble("behavior.follow-teleport-distance", 20.0));
        this.guardEnabled = config.getBoolean("behavior.guard-enabled", true);
        this.guardRange = Math.max(4.0, config.getDouble("behavior.guard-range", 12.0));
        this.guardAttackDamage = Math.max(0.5, config.getDouble("behavior.guard-attack-damage", 4.0));
        this.guardAttackCooldownTicks = Math.max(5, config.getInt("behavior.guard-attack-cooldown-ticks", 20));
        this.fillIntervalTicks = Math.max(1, config.getInt("behavior.fill-interval-ticks", 5));
        this.mineSpeedMultiplier = Math.max(0.1, config.getDouble("behavior.mine-speed-multiplier", 1.0));
        this.toolMinDurabilityReserve = Math.max(0, config.getInt("behavior.tool-min-durability-reserve", 1));
        this.allowFreeScaffold = config.getBoolean("behavior.allow-free-scaffold", true);
        this.dropAbsorbRadius = Math.max(1.0, config.getDouble("behavior.drop-absorb-radius", 2.5));
        this.pickupScanRadius = Math.max(3.0, config.getDouble("behavior.pickup-scan-radius", 12.0));
        this.requireLineOfSight = config.getBoolean("behavior.require-line-of-sight", true);
        this.placeReach = Math.max(2.0, Math.min(8.0, config.getDouble("behavior.place-reach", 4.5)));
        this.lookAngleTolerance = Math.max(5.0, Math.min(90.0, config.getDouble("behavior.look-angle-tolerance", 25.0)));
        this.checkBukkitProtectionEvents = config.getBoolean("protection.check-bukkit-events", true);

        this.discordEnabled = config.getBoolean("discord.enabled", false);
        this.discordBotToken = config.getString("discord.bot-token", "");
        this.discordChannelId = config.getString("discord.channel-id", "");
        this.discordWebhookUrl = config.getString("discord.webhook-url", "");
        this.discordMaxFileBytes = Math.max(4096, config.getInt("discord.max-file-bytes", 524_288));

        this.updaterEnabled = config.getBoolean("updater.enabled", true);
        this.updaterChannel = UpdateChannel.fromKey(config.getString("updater.channel", "release"));
        this.updaterRepository = config.getString("updater.repository", "Avery11111101/avillager");
        this.updaterCheckOnStartup = config.getBoolean("updater.check-on-startup", true);
        this.updaterNotifyAdminOnJoin = config.getBoolean("updater.notify-admin-on-join", true);
        this.updaterMaxDownloadBytes = Math.max(1024L * 1024L, config.getLong("updater.max-download-bytes", 52_428_800L));
    }

    public String getLanguage() { return language; }
    public BotEntityType getEntityType() { return entityType; }
    public int getMaxBotsPerPlayer() { return maxBotsPerPlayer; }
    public int getInventorySize() { return inventorySize; }
    public InventoryMode getDefaultInventoryMode() { return defaultInventoryMode; }
    public boolean isAllowPlayerInventoryModeSwitch() { return allowPlayerInventoryModeSwitch; }
    public boolean isInvulnerable() { return invulnerable; }
    public boolean isPreventOwnerDamage() { return preventOwnerDamage; }
    public boolean isDisableTrading() { return disableTrading; }
    public DropPolicy getDropPolicy() { return dropPolicy; }
    public boolean isAutoRespawnNearPlayer() { return autoRespawnNearPlayer; }
    public int getRespawnDelayTicks() { return respawnDelayTicks; }
    public boolean isWalkBackToDeathLocation() { return walkBackToDeathLocation; }
    public double getFollowDistance() { return followDistance; }
    public double getFollowTeleportDistance() { return followTeleportDistance; }
    public boolean isGuardEnabled() { return guardEnabled; }
    public double getGuardRange() { return guardRange; }
    public double getGuardAttackDamage() { return guardAttackDamage; }
    public int getGuardAttackCooldownTicks() { return guardAttackCooldownTicks; }
    public int getFillIntervalTicks() { return fillIntervalTicks; }
    public double getMineSpeedMultiplier() { return mineSpeedMultiplier; }
    public int getToolMinDurabilityReserve() { return toolMinDurabilityReserve; }
    public boolean isAllowFreeScaffold() { return allowFreeScaffold; }
    public double getDropAbsorbRadius() { return dropAbsorbRadius; }
    public double getPickupScanRadius() { return pickupScanRadius; }
    public boolean isRequireLineOfSight() { return requireLineOfSight; }
    public double getPlaceReach() { return placeReach; }
    public double getLookAngleTolerance() { return lookAngleTolerance; }
    public boolean isCheckBukkitProtectionEvents() { return checkBukkitProtectionEvents; }
    public boolean isDiscordEnabled() { return discordEnabled; }
    public String getDiscordBotToken() { return discordBotToken; }
    public String getDiscordChannelId() { return discordChannelId; }
    public String getDiscordWebhookUrl() { return discordWebhookUrl; }
    public int getDiscordMaxFileBytes() { return discordMaxFileBytes; }
    public boolean isUpdaterEnabled() { return updaterEnabled; }
    public UpdateChannel getUpdaterChannel() { return updaterChannel; }
    public String getUpdaterRepository() { return updaterRepository; }
    public boolean isUpdaterCheckOnStartup() { return updaterCheckOnStartup; }
    public boolean isUpdaterNotifyAdminOnJoin() { return updaterNotifyAdminOnJoin; }
    public long getUpdaterMaxDownloadBytes() { return updaterMaxDownloadBytes; }
}
