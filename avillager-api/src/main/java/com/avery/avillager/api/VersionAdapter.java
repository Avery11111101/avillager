package com.avery.avillager.api;

import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.UUID;

/**
 * Paper 多版本適配層介面（26.3 / 26.4 / 26.4.1）。
 */
public interface VersionAdapter {

    /** 取得此適配器對應的 Minecraft 版本字串 */
    String getTargetVersion();

    /** 初始化隨從實體屬性、PDC 標籤並接管原版 AI Goal */
    void setupBotEntity(
            LivingEntity entity,
            UUID botId,
            UUID ownerUuid,
            boolean invulnerable,
            BotMode mode,
            NamespacedKey botIdKey,
            NamespacedKey ownerKey
    );

    /** 移除原版村民會造成亂跑、交易、尋床的 AI Goal（Mannequin 無需移除） */
    void clearVanillaGoals(LivingEntity entity);

    /** 設定隨從主手顯示物品 */
    void setMainHandItem(LivingEntity entity, ItemStack item);

    /**
     * 套用玩家皮膚到 Mannequin 實體：
     * - customSkinName 為 null 或空白時，預設跟隨擁有者 owner 的真實皮膚。
     * - customSkinName 有值時，非同步向伺服器解析該玩家名稱的皮膚並於主執行緒套用。
     */
    void applyPlayerSkin(
            Plugin plugin,
            LivingEntity entity,
            Player owner,
            String customSkinName,
            Runnable onApplied
    );

    /** 判斷隨從死亡時是否應掉落背包物品（預設繼承世界 keepInventory） */
    boolean shouldDropInventoryOnDeath(World world, DropPolicy policy);

    /** 取得指定工具對目標方塊的破壞速度倍率（供 Phase 2 使用） */
    float getDestroySpeed(ItemStack tool, Block block);
}
