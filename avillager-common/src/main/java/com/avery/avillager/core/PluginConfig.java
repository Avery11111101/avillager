package com.avery.avillager.core;

import com.avery.avillager.api.DropPolicy;
import org.bukkit.configuration.file.FileConfiguration;

/**
 * 集中管理 config.yml 的設定值。
 */
public class PluginConfig {

    private int maxBotsPerPlayer = 1;
    private int inventorySize = 27;

    private boolean invulnerable = false;
    private boolean preventOwnerDamage = true;
    private boolean disableTrading = true;
    private DropPolicy dropPolicy = DropPolicy.INHERIT;

    private double followDistance = 3.5;
    private double followTeleportDistance = 20.0;
    private boolean guardEnabled = true;
    private double guardRange = 12.0;
    private double guardAttackDamage = 4.0;
    private int guardAttackCooldownTicks = 20;
    private int fillIntervalTicks = 5;
    private double mineSpeedMultiplier = 1.0;
    private int toolMinDurabilityReserve = 1;

    public void reload(FileConfiguration config) {
        this.maxBotsPerPlayer = Math.max(1, config.getInt("max-bots-per-player", 1));
        int rawSize = config.getInt("inventory-size", 27);
        this.inventorySize = (rawSize == 54) ? 54 : 27;

        this.invulnerable = config.getBoolean("protection.invulnerable", false);
        this.preventOwnerDamage = config.getBoolean("protection.prevent-owner-damage", true);
        this.disableTrading = config.getBoolean("protection.disable-trading", true);
        this.dropPolicy = DropPolicy.fromConfig(config.getString("protection.drop-inventory-on-death", "inherit"));

        this.followDistance = Math.max(1.5, config.getDouble("behavior.follow-distance", 3.5));
        this.followTeleportDistance = Math.max(8.0, config.getDouble("behavior.follow-teleport-distance", 20.0));
        this.guardEnabled = config.getBoolean("behavior.guard-enabled", true);
        this.guardRange = Math.max(4.0, config.getDouble("behavior.guard-range", 12.0));
        this.guardAttackDamage = Math.max(0.5, config.getDouble("behavior.guard-attack-damage", 4.0));
        this.guardAttackCooldownTicks = Math.max(5, config.getInt("behavior.guard-attack-cooldown-ticks", 20));
        this.fillIntervalTicks = Math.max(1, config.getInt("behavior.fill-interval-ticks", 5));
        this.mineSpeedMultiplier = Math.max(0.1, config.getDouble("behavior.mine-speed-multiplier", 1.0));
        this.toolMinDurabilityReserve = Math.max(0, config.getInt("behavior.tool-min-durability-reserve", 1));
    }

    public int getMaxBotsPerPlayer() { return maxBotsPerPlayer; }
    public int getInventorySize() { return inventorySize; }
    public boolean isInvulnerable() { return invulnerable; }
    public boolean isPreventOwnerDamage() { return preventOwnerDamage; }
    public boolean isDisableTrading() { return disableTrading; }
    public DropPolicy getDropPolicy() { return dropPolicy; }
    public double getFollowDistance() { return followDistance; }
    public double getFollowTeleportDistance() { return followTeleportDistance; }
    public boolean isGuardEnabled() { return guardEnabled; }
    public double getGuardRange() { return guardRange; }
    public double getGuardAttackDamage() { return guardAttackDamage; }
    public int getGuardAttackCooldownTicks() { return guardAttackCooldownTicks; }
    public int getFillIntervalTicks() { return fillIntervalTicks; }
    public double getMineSpeedMultiplier() { return mineSpeedMultiplier; }
    public int getToolMinDurabilityReserve() { return toolMinDurabilityReserve; }
}
