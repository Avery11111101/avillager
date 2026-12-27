package com.avery.avillager.core;

import com.avery.avillager.actions.ToolSelector;
import com.avery.avillager.actions.WeaponSelector;
import com.avery.avillager.api.InventoryMode;
import com.avery.avillager.api.VersionAdapter;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * 跨隨從背包協作服務：
 * - 在 {@link InventoryMode#INDEPENDENT} 模式下，允許同一玩家的隨從彼此偵測、消耗物資與借用工具／武器。
 * - 在所有模式下皆透過 {@link SharedItemLockManager} 鎖定使用中的格位，確保兩隻隨從不得同時使用同一把工具／武器或同一格位。
 */
public class PeerInventoryService {

    public record LockedToolRef(
            UUID lockOwnerId,
            BotInstance sourceBot,
            int slot,
            ItemStack item,
            float destroySpeed,
            boolean skippedLowDurability
    ) {
        public boolean hasTool() {
            return lockOwnerId != null && sourceBot != null && slot >= 0 && item != null && !item.getType().isAir();
        }
    }

    public record LockedWeaponRef(
            UUID lockOwnerId,
            BotInstance sourceBot,
            int slot,
            ItemStack item,
            double damage,
            int fireAspectLevel,
            int knockbackLevel,
            boolean skippedLowDurability
    ) {
        public boolean hasWeapon() {
            return lockOwnerId != null && sourceBot != null && slot >= 0 && item != null && !item.getType().isAir();
        }
    }

    private final SharedItemLockManager lockManager = new SharedItemLockManager();

    public SharedItemLockManager getLockManager() {
        return lockManager;
    }

    /**
     * 取得同一擁有者底下的所有隨從，並將 {@code requester} 排在首位（優先使用自己的背包）。
     */
    public List<BotInstance> getPeerBotsOrdered(BotManager botManager, BotInstance requester) {
        if (requester == null) {
            return List.of();
        }
        List<BotInstance> ordered = new ArrayList<>();
        ordered.add(requester);
        for (BotInstance sibling : botManager.getBotsByOwner(requester.getOwnerUuid())) {
            if (!sibling.getBotId().equals(requester.getBotId())) {
                ordered.add(sibling);
            }
        }
        return ordered;
    }

    /**
     * 合併同一擁有者所有可用隨從背包快照（供建築缺料統計使用）。
     * 在 {@link InventoryMode#INDEPENDENT} 模式下會加總全部隨從的獨立背包。
     */
    public ItemStack[] getCombinedInventorySnapshot(BotManager botManager, UUID ownerUuid, BotInstance preferredBot) {
        InventoryMode mode = botManager.getEffectiveInventoryMode(ownerUuid);
        if (mode != InventoryMode.INDEPENDENT) {
            if (preferredBot != null) {
                return botManager.getEffectiveInventory(preferredBot);
            }
            return botManager.getSharedInventory(ownerUuid);
        }

        List<BotInstance> peers = (preferredBot != null)
                ? getPeerBotsOrdered(botManager, preferredBot)
                : botManager.getBotsByOwner(ownerUuid);
        if (peers.isEmpty()) {
            return new ItemStack[0];
        }

        int totalSize = 0;
        for (BotInstance peer : peers) {
            ItemStack[] contents = peer.getInventoryContents();
            if (contents != null) {
                totalSize += contents.length;
            }
        }
        ItemStack[] combined = new ItemStack[totalSize];
        int offset = 0;
        for (BotInstance peer : peers) {
            ItemStack[] contents = peer.getInventoryContents();
            if (contents == null) {
                continue;
            }
            System.arraycopy(contents, 0, combined, offset, contents.length);
            offset += contents.length;
        }
        return combined;
    }

    /**
     * 檢查自己或同擁有者其他隨從的背包內是否持有任一指定材質（略過正被他人鎖定的格位）。
     */
    public boolean hasAnyMaterial(BotManager botManager, BotInstance requester, Collection<Material> materials) {
        if (requester == null || materials == null || materials.isEmpty()) {
            return false;
        }
        InventoryMode mode = botManager.getEffectiveInventoryMode(requester.getOwnerUuid());
        if (mode != InventoryMode.INDEPENDENT) {
            UUID lockOwnerId = requester.getOwnerUuid();
            ItemStack[] inv = botManager.getEffectiveInventory(requester);
            return containsUnlockedMaterial(inv, lockOwnerId, requester.getBotId(), materials);
        }
        for (BotInstance peer : getPeerBotsOrdered(botManager, requester)) {
            if (containsUnlockedMaterial(peer.getInventoryContents(), peer.getBotId(), requester.getBotId(), materials)) {
                return true;
            }
        }
        return false;
    }

    private boolean containsUnlockedMaterial(
            ItemStack[] inv,
            UUID lockOwnerId,
            UUID requesterBotId,
            Collection<Material> materials
    ) {
        if (inv == null) {
            return false;
        }
        for (int i = 0; i < inv.length; i++) {
            if (lockManager.isLockedByOther(lockOwnerId, i, requesterBotId)) {
                continue;
            }
            ItemStack item = inv[i];
            if (item != null && item.getAmount() > 0 && materials.contains(item.getType())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 消耗 1 個指定材質：先搜尋自己的背包，若沒有再依序搜尋同擁有者其他隨從的背包。
     * 會自動略過正被其他隨從鎖定的格位，消耗後同步更新來源隨從開啟中的背包介面。
     */
    public boolean consumeMaterial(BotManager botManager, BotInstance requester, Material material) {
        if (requester == null || material == null || material.isAir()) {
            return false;
        }
        InventoryMode mode = botManager.getEffectiveInventoryMode(requester.getOwnerUuid());
        if (mode != InventoryMode.INDEPENDENT) {
            UUID lockOwnerId = requester.getOwnerUuid();
            ItemStack[] inv = botManager.getEffectiveInventory(requester);
            boolean ok = InventoryHelper.consumeOne(
                    inv,
                    material,
                    slot -> lockManager.isLockedByOther(lockOwnerId, slot, requester.getBotId())
            );
            if (ok) {
                botManager.commitEffectiveInventory(requester, inv);
                botManager.markDirty();
            }
            return ok;
        }

        for (BotInstance source : getPeerBotsOrdered(botManager, requester)) {
            ItemStack[] inv = source.getInventoryContents();
            boolean ok = InventoryHelper.consumeOne(
                    inv,
                    material,
                    slot -> lockManager.isLockedByOther(source.getBotId(), slot, requester.getBotId())
            );
            if (ok) {
                source.setInventoryContents(inv, botManager.getConfig().getInventorySize());
                botManager.syncOpenInventoryViews(source);
                botManager.markDirty();
                return true;
            }
        }
        return false;
    }

    /**
     * 從自己或隊友背包搜尋並互斥鎖定最佳挖掘工具。
     */
    public LockedToolRef acquireBestTool(
            BotManager botManager,
            BotInstance requester,
            Block block,
            VersionAdapter adapter,
            int minDurabilityReserve
    ) {
        if (requester == null || block == null) {
            return new LockedToolRef(null, null, -1, null, 1.0f, false);
        }

        InventoryMode mode = botManager.getEffectiveInventoryMode(requester.getOwnerUuid());
        if (mode != InventoryMode.INDEPENDENT) {
            UUID lockOwnerId = requester.getOwnerUuid();
            ItemStack[] inv = botManager.getEffectiveInventory(requester);
            ToolSelector.SelectedTool selected = ToolSelector.selectBestTool(
                    inv,
                    block,
                    adapter,
                    minDurabilityReserve,
                    slot -> lockManager.isLockedByOther(lockOwnerId, slot, requester.getBotId())
            );
            if (selected.hasTool() && lockManager.tryAcquire(lockOwnerId, selected.slot(), requester.getBotId(), "MINE")) {
                return new LockedToolRef(lockOwnerId, requester, selected.slot(), selected.item(), selected.destroySpeed(), selected.skippedLowDurability());
            }
            return new LockedToolRef(null, null, -1, null, 1.0f, selected.skippedLowDurability());
        }

        boolean skippedLow = false;
        for (BotInstance source : getPeerBotsOrdered(botManager, requester)) {
            ItemStack[] inv = source.getInventoryContents();
            ToolSelector.SelectedTool selected = ToolSelector.selectBestTool(
                    inv,
                    block,
                    adapter,
                    minDurabilityReserve,
                    slot -> lockManager.isLockedByOther(source.getBotId(), slot, requester.getBotId())
            );
            if (selected.skippedLowDurability()) {
                skippedLow = true;
            }
            if (selected.hasTool() && lockManager.tryAcquire(source.getBotId(), selected.slot(), requester.getBotId(), "MINE")) {
                return new LockedToolRef(source.getBotId(), source, selected.slot(), selected.item(), selected.destroySpeed(), skippedLow);
            }
        }
        return new LockedToolRef(null, null, -1, null, 1.0f, skippedLow);
    }

    /**
     * 從自己或隊友背包搜尋並互斥鎖定最佳護衛武器。
     */
    public LockedWeaponRef acquireBestWeapon(
            BotManager botManager,
            BotInstance requester,
            LivingEntity target,
            int minDurabilityReserve,
            boolean ignoreDurabilityReserve
    ) {
        if (requester == null) {
            return new LockedWeaponRef(null, null, -1, null, 0.0, 0, 0, false);
        }

        InventoryMode mode = botManager.getEffectiveInventoryMode(requester.getOwnerUuid());
        if (mode != InventoryMode.INDEPENDENT) {
            UUID lockOwnerId = requester.getOwnerUuid();
            ItemStack[] inv = botManager.getEffectiveInventory(requester);
            WeaponSelector.SelectedWeapon selected = WeaponSelector.selectBestWeapon(
                    inv,
                    target,
                    minDurabilityReserve,
                    ignoreDurabilityReserve,
                    slot -> lockManager.isLockedByOther(lockOwnerId, slot, requester.getBotId())
            );
            if (selected.hasWeapon() && lockManager.tryAcquire(lockOwnerId, selected.slot(), requester.getBotId(), "GUARD")) {
                return new LockedWeaponRef(
                        lockOwnerId, requester, selected.slot(), selected.item(),
                        selected.damage(), selected.fireAspectLevel(), selected.knockbackLevel(),
                        selected.skippedLowDurability()
                );
            }
            return new LockedWeaponRef(null, null, -1, null, 0.0, 0, 0, selected.skippedLowDurability());
        }

        boolean skippedLow = false;
        for (BotInstance source : getPeerBotsOrdered(botManager, requester)) {
            ItemStack[] inv = source.getInventoryContents();
            WeaponSelector.SelectedWeapon selected = WeaponSelector.selectBestWeapon(
                    inv,
                    target,
                    minDurabilityReserve,
                    ignoreDurabilityReserve,
                    slot -> lockManager.isLockedByOther(source.getBotId(), slot, requester.getBotId())
            );
            if (selected.skippedLowDurability()) {
                skippedLow = true;
            }
            if (selected.hasWeapon() && lockManager.tryAcquire(source.getBotId(), selected.slot(), requester.getBotId(), "GUARD")) {
                return new LockedWeaponRef(
                        source.getBotId(), source, selected.slot(), selected.item(),
                        selected.damage(), selected.fireAspectLevel(), selected.knockbackLevel(),
                        skippedLow
                );
            }
        }
        return new LockedWeaponRef(null, null, -1, null, 0.0, 0, 0, skippedLow);
    }

    /**
     * 將耐久度消耗實際寫回工具／武器原本所屬的背包格位，並同步開啟中的背包 GUI。
     * 若物品損壞消失，會自動釋放格位鎖定。
     */
    public boolean applyDurabilityDamage(
            BotManager botManager,
            UUID lockOwnerId,
            BotInstance sourceBot,
            BotInstance borrowerBot,
            int slot,
            ItemStack expectedItem,
            Random random,
            Consumer<ItemStack> onUpdated
    ) {
        if (sourceBot == null || borrowerBot == null || slot < 0 || expectedItem == null) {
            return false;
        }
        InventoryMode mode = botManager.getEffectiveInventoryMode(sourceBot.getOwnerUuid());
        ItemStack[] liveInv = (mode == InventoryMode.INDEPENDENT)
                ? sourceBot.getInventoryContents()
                : botManager.getEffectiveInventory(sourceBot);
        if (liveInv == null || slot >= liveInv.length) {
            lockManager.release(lockOwnerId, slot, borrowerBot.getBotId());
            return false;
        }

        int targetSlot = (liveInv[slot] != null && liveInv[slot].isSimilar(expectedItem)) ? slot : -1;
        if (targetSlot < 0) {
            lockManager.release(lockOwnerId, slot, borrowerBot.getBotId());
            return false;
        }

        boolean damaged = ToolSelector.applyDurabilityDamage(liveInv, targetSlot, random);
        if (damaged) {
            if (mode == InventoryMode.INDEPENDENT) {
                sourceBot.setInventoryContents(liveInv, botManager.getConfig().getInventorySize());
                botManager.syncOpenInventoryViews(sourceBot);
            } else {
                botManager.commitEffectiveInventory(sourceBot, liveInv);
            }
            botManager.markDirty();
            ItemStack updated = (targetSlot < liveInv.length) ? liveInv[targetSlot] : null;
            if (updated == null || updated.getType().isAir()) {
                lockManager.release(lockOwnerId, targetSlot, borrowerBot.getBotId());
            }
            if (onUpdated != null) {
                onUpdated.accept(updated);
            }
            return true;
        }
        return false;
    }

    public void release(UUID lockOwnerId, int slot, UUID borrowerBotId) {
        lockManager.release(lockOwnerId, slot, borrowerBotId);
    }

    public void releaseAllByBorrower(UUID borrowerBotId) {
        lockManager.releaseAllByBorrower(borrowerBotId);
    }

    public void releaseAllForOwner(UUID lockOwnerId) {
        lockManager.releaseAllForOwner(lockOwnerId);
    }
}
