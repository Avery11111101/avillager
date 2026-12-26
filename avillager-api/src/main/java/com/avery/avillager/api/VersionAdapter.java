package com.avery.avillager.api;

import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.ItemStack;

import java.util.UUID;

/**
 * Paper 多版本適配層介面（26.3 / 26.4 / 26.4.1）。
 */
public interface VersionAdapter {

    /** 取得此適配器對應的 Minecraft 版本字串 */
    String getTargetVersion();

    /** 初始化隨從實體屬性、PDC 標籤並接管原版 AI Goal */
    void setupBotEntity(
            Villager villager,
            UUID botId,
            UUID ownerUuid,
            boolean invulnerable,
            BotMode mode,
            NamespacedKey botIdKey,
            NamespacedKey ownerKey
    );

    /** 移除原版村民會造成亂跑、交易、尋床的 AI Goal */
    void clearVanillaGoals(Villager villager);

    /** 設定村民主手顯示物品 */
    void setMainHandItem(Villager villager, ItemStack item);

    /** 判斷隨從死亡時是否應掉落背包物品（預設繼承世界 keepInventory） */
    boolean shouldDropInventoryOnDeath(World world, DropPolicy policy);

    /** 取得指定工具對目標方塊的破壞速度倍率（供 Phase 2 使用） */
    float getDestroySpeed(ItemStack tool, Block block);
}
