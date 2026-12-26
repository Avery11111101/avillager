package com.avery.avillager.v26_4_1;

import com.avery.avillager.api.BotMode;
import com.avery.avillager.api.DropPolicy;
import com.avery.avillager.api.VersionAdapter;
import com.destroystokyo.paper.profile.PlayerProfile;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import org.bukkit.Bukkit;
import org.bukkit.GameRules;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.entity.memory.MemoryKey;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.UUID;

/**
 * Paper 26.4.1 版本適配層。
 */
public class AdapterV26_4_1 implements VersionAdapter {

    @Override
    public String getTargetVersion() {
        return "26.4.1";
    }

    @Override
    public void setupBotEntity(
            LivingEntity entity,
            UUID botId,
            UUID ownerUuid,
            boolean invulnerable,
            BotMode mode,
            NamespacedKey botIdKey,
            NamespacedKey ownerKey
    ) {
        PersistentDataContainer pdc = entity.getPersistentDataContainer();
        pdc.set(botIdKey, PersistentDataType.STRING, botId.toString());
        pdc.set(ownerKey, PersistentDataType.STRING, ownerUuid.toString());

        entity.setInvulnerable(invulnerable);
        entity.setRemoveWhenFarAway(false);
        entity.setPersistent(true);
        entity.setSilent(false);

        if (entity instanceof Mannequin mannequin) {
            mannequin.setImmovable(false);
            mannequin.setDescription(null);
            mannequin.setProfile(Mannequin.defaultProfile());
        } else if (entity instanceof Villager villager) {
            villager.setAI(true);
            villager.setCanPickupItems(false);
            villager.setAdult();
            clearVanillaGoals(villager);
        }
    }

    @Override
    public void clearVanillaGoals(LivingEntity entity) {
        if (!(entity instanceof Villager villager)) {
            return;
        }
        // 移除原版 Goal，並清除 Brain 尋床/工作站/聚會記憶與刷新睡眠時間，保留 Pathfinder 移動能力
        Bukkit.getMobGoals().removeAllGoals(villager);
        villager.setMemory(MemoryKey.HOME, null);
        villager.setMemory(MemoryKey.JOB_SITE, null);
        villager.setMemory(MemoryKey.POTENTIAL_JOB_SITE, null);
        villager.setMemory(MemoryKey.MEETING_POINT, null);
        villager.setMemory(MemoryKey.LAST_SLEPT, villager.getWorld().getFullTime());
        if (villager.isSleeping()) {
            villager.wakeup();
        }
    }

    @Override
    public void setMainHandItem(LivingEntity entity, ItemStack item) {
        EntityEquipment equipment = entity.getEquipment();
        if (equipment != null) {
            equipment.setItemInMainHand(item);
        }
    }

    @Override
    public void applyPlayerSkin(
            Plugin plugin,
            LivingEntity entity,
            Player owner,
            String customSkinName,
            Runnable onApplied
    ) {
        if (!(entity instanceof Mannequin mannequin)) {
            return;
        }
        if (customSkinName == null || customSkinName.isBlank()) {
            if (owner != null) {
                PlayerProfile ownerProfile = owner.getPlayerProfile();
                mannequin.setProfile(ResolvableProfile.resolvableProfile(ownerProfile));
            } else {
                mannequin.setProfile(Mannequin.defaultProfile());
            }
            if (onApplied != null) {
                onApplied.run();
            }
            return;
        }

        String trimmed = customSkinName.trim();
        Player onlineTarget = Bukkit.getPlayerExact(trimmed);
        if (onlineTarget != null) {
            mannequin.setProfile(ResolvableProfile.resolvableProfile(onlineTarget.getPlayerProfile()));
            if (onApplied != null) {
                onApplied.run();
            }
            return;
        }

        PlayerProfile profile = Bukkit.createProfile(trimmed);
        profile.update().whenComplete((updated, ex) -> {
            if (plugin == null || !plugin.isEnabled()) {
                return;
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!mannequin.isValid()) {
                    return;
                }
                if (ex == null && updated != null) {
                    mannequin.setProfile(ResolvableProfile.resolvableProfile(updated));
                } else {
                    mannequin.setProfile(ResolvableProfile.resolvableProfile(profile));
                }
                if (onApplied != null) {
                    onApplied.run();
                }
            });
        });
    }

    @Override
    public boolean shouldDropInventoryOnDeath(World world, DropPolicy policy) {
        Boolean keepInventory = world.getGameRuleValue(GameRules.KEEP_INVENTORY);
        return policy.shouldDrop(Boolean.TRUE.equals(keepInventory));
    }

    @Override
    public float getDestroySpeed(ItemStack tool, Block block) {
        if (tool == null || tool.getType().isAir()) {
            return 1.0f;
        }
        return block.getDestroySpeed(tool, true);
    }
}
