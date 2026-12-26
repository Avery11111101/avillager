package com.avery.avillager.actions;

import com.avery.avillager.api.BotMode;
import com.avery.avillager.compat.CoreProtectBridge;
import com.avery.avillager.compat.RegionProtectionBridge;
import com.avery.avillager.core.BotInstance;
import com.avery.avillager.core.BotManager;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.UUID;

/**
 * 村民移動輔助器：
 * - 除跟隨玩家外，嚴禁直接傳送村民到目標方塊。
 * - 當尋路卡住或高低差無法抵達時，會自動墊暫時方塊（優先取用背包土/圓石等，無可用時依設定使用暫時泥土）並爬升/搭橋過去。
 * - 移動完成或任務停止/暫停時，會自動挖回所有墊過的暫時方塊並歸還背包，同步寫入 CoreProtect 與檢查領地權限。
 */
public final class VillagerMover {

    private static final int STUCK_BEFORE_SCAFFOLD_TICKS = 16;
    private static final int SCAFFOLD_COOLDOWN_TICKS = 8;
    private static final double MIN_PROGRESS_DIST_SQ = 0.25;
    private static final int MAX_ACTIVE_SCAFFOLDS = 32;

    private static final List<Material> PREFERRED_SCAFFOLDS = List.of(
            Material.DIRT,
            Material.COBBLESTONE,
            Material.NETHERRACK,
            Material.COBBLED_DEEPSLATE,
            Material.OAK_PLANKS,
            Material.SPRUCE_PLANKS,
            Material.STONE
    );

    public record ScaffoldBlock(
            UUID worldUuid,
            int x,
            int y,
            int z,
            Material material,
            BlockData originalData,
            boolean consumedFromInventory
    ) {
    }

    private final Deque<ScaffoldBlock> placedScaffolds = new ArrayDeque<>();
    private final boolean allowFreeScaffold;

    private Location lastPosition = null;
    private int stuckTicks = 0;
    private int scaffoldCooldown = 0;

    public VillagerMover(boolean allowFreeScaffold) {
        this.allowFreeScaffold = allowFreeScaffold;
    }

    /**
     * 驅動村民朝目標座標移動（不傳送）。
     * 若距離已在 {@code reach} 內，會順手回收遠離腳下的舊墊方塊並回傳 true。
     */
    public boolean moveToward(
            BotInstance bot,
            Player owner,
            Location targetCenter,
            double reach,
            double speed,
            BotManager botManager,
            CoreProtectBridge coreProtect,
            RegionProtectionBridge protection
    ) {
        Villager villager = bot.getEntity();
        if (villager == null || targetCenter == null || targetCenter.getWorld() == null) {
            return false;
        }
        if (!villager.getWorld().equals(targetCenter.getWorld())) {
            return false;
        }

        if (scaffoldCooldown > 0) {
            scaffoldCooldown--;
        }

        Location current = villager.getLocation();
        double distSq = current.distanceSquared(targetCenter);
        if (distSq <= reach * reach) {
            villager.getPathfinder().stopPathfinding();
            stuckTicks = 0;
            lastPosition = null;
            return true;
        }

        // 先使用原版尋路嘗試靠近
        villager.getPathfinder().moveTo(targetCenter, speed);

        // 偵測是否原地卡住或無法爬升
        if (lastPosition != null && lastPosition.getWorld().equals(current.getWorld())
                && lastPosition.distanceSquared(current) < MIN_PROGRESS_DIST_SQ) {
            stuckTicks++;
        } else {
            stuckTicks = 0;
            lastPosition = current.clone();
            cleanupFarScaffolds(bot, owner, botManager, coreProtect, protection, 3.2);
        }

        if (stuckTicks >= STUCK_BEFORE_SCAFFOLD_TICKS && scaffoldCooldown <= 0) {
            tryPlaceScaffoldStep(bot, owner, villager, targetCenter, botManager, coreProtect, protection);
            stuckTicks = 0;
            scaffoldCooldown = SCAFFOLD_COOLDOWN_TICKS;
        }

        return false;
    }

    private void tryPlaceScaffoldStep(
            BotInstance bot,
            Player owner,
            Villager villager,
            Location targetCenter,
            BotManager botManager,
            CoreProtectBridge coreProtect,
            RegionProtectionBridge protection
    ) {
        if (placedScaffolds.size() >= MAX_ACTIVE_SCAFFOLDS) {
            cleanupOldestScaffold(bot, owner, botManager, coreProtect, protection);
        }

        World world = villager.getWorld();
        Location loc = villager.getLocation();
        int bx = loc.getBlockX();
        int by = loc.getBlockY();
        int bz = loc.getBlockZ();

        double dy = targetCenter.getY() - loc.getY();
        double dx = targetCenter.getX() - loc.getX();
        double dz = targetCenter.getZ() - loc.getZ();

        // 1. 需要向上爬升：在腳下墊一格並往上跳一格
        if (dy > 1.2) {
            Block feetBlock = world.getBlockAt(bx, by, bz);
            if (isReplaceable(feetBlock) && canPlaceScaffold(owner, feetBlock, protection)) {
                placeScaffold(bot, owner, villager, feetBlock, botManager, coreProtect);
                villager.setVelocity(new Vector(0, 0.48, 0));
                return;
            }
            // 若腳下已有實心，嘗試往上抬升至相鄰側方格
            int stepX = Integer.compare((int) Math.round(dx), 0);
            int stepZ = Integer.compare((int) Math.round(dz), 0);
            Block aheadFeet = world.getBlockAt(bx + stepX, by, bz + stepZ);
            if (isReplaceable(aheadFeet) && canPlaceScaffold(owner, aheadFeet, protection)) {
                placeScaffold(bot, owner, villager, aheadFeet, botManager, coreProtect);
                villager.setVelocity(new Vector(stepX * 0.25, 0.42, stepZ * 0.25));
                return;
            }
        }

        // 2. 水平跨越缺口或低地：在前方腳下一格墊橋
        double horizLen = Math.hypot(dx, dz);
        if (horizLen > 0.5) {
            int stepX = (Math.abs(dx) >= Math.abs(dz)) ? (dx > 0 ? 1 : -1) : 0;
            int stepZ = (Math.abs(dz) > Math.abs(dx)) ? (dz > 0 ? 1 : -1) : 0;
            Block bridgeBlock = world.getBlockAt(bx + stepX, by - 1, bz + stepZ);
            if (isReplaceable(bridgeBlock) && canPlaceScaffold(owner, bridgeBlock, protection)) {
                placeScaffold(bot, owner, villager, bridgeBlock, botManager, coreProtect);
                villager.setVelocity(new Vector(stepX * 0.32, 0.18, stepZ * 0.32));
                return;
            }
            // 若前方有障礙物且目標更高，墊前方同一層幫助跨越
            Block stepBlock = world.getBlockAt(bx + stepX, by, bz + stepZ);
            if (dy >= -0.2 && isReplaceable(stepBlock) && canPlaceScaffold(owner, stepBlock, protection)) {
                placeScaffold(bot, owner, villager, stepBlock, botManager, coreProtect);
                villager.setVelocity(new Vector(stepX * 0.28, 0.42, stepZ * 0.28));
            }
        }
    }

    private boolean canPlaceScaffold(Player owner, Block block, RegionProtectionBridge protection) {
        if (protection == null || owner == null) {
            return true;
        }
        return protection.canPlace(owner, block, Material.DIRT);
    }

    private boolean placeScaffold(
            BotInstance bot,
            Player owner,
            Villager villager,
            Block block,
            BotManager botManager,
            CoreProtectBridge coreProtect
    ) {
        Material chosen = null;
        boolean consumed = false;

        if (bot.getMode() == BotMode.CREATIVE) {
            chosen = Material.DIRT;
        } else {
            for (Material candidate : PREFERRED_SCAFFOLDS) {
                if (botManager.consumeMaterialFromBot(bot, candidate)) {
                    chosen = candidate;
                    consumed = true;
                    break;
                }
            }
            if (chosen == null && allowFreeScaffold) {
                chosen = Material.DIRT;
                consumed = false;
            }
        }

        if (chosen == null) {
            return false;
        }

        BlockData originalData = block.getBlockData().clone();
        block.setType(chosen, false);
        villager.swingMainHand();
        Location center = block.getLocation().add(0.5, 0.5, 0.5);
        block.getWorld().playSound(center, block.getBlockSoundGroup().getPlaceSound(), SoundCategory.BLOCKS, 0.6f, 1.1f);
        if (coreProtect != null && owner != null) {
            coreProtect.logPlacement(owner.getName(), block.getLocation(), chosen, block.getBlockData());
        }

        placedScaffolds.push(new ScaffoldBlock(
                block.getWorld().getUID(),
                block.getX(),
                block.getY(),
                block.getZ(),
                chosen,
                originalData,
                consumed
        ));
        return true;
    }

    /**
     * 回收距離村民已經夠遠的墊方塊（保持現場整潔）。
     */
    public void cleanupFarScaffolds(
            BotInstance bot,
            Player owner,
            BotManager botManager,
            CoreProtectBridge coreProtect,
            RegionProtectionBridge protection,
            double minDistance
    ) {
        Villager villager = bot.getEntity();
        if (villager == null || placedScaffolds.isEmpty()) {
            return;
        }
        Location vLoc = villager.getLocation();
        double minDistSq = minDistance * minDistance;
        Deque<ScaffoldBlock> keep = new ArrayDeque<>();
        while (!placedScaffolds.isEmpty()) {
            ScaffoldBlock s = placedScaffolds.pop();
            World w = Bukkit.getWorld(s.worldUuid());
            if (w == null || !w.isChunkLoaded(s.x() >> 4, s.z() >> 4)) {
                keep.addLast(s);
                continue;
            }
            Location sLoc = new Location(w, s.x() + 0.5, s.y() + 0.5, s.z() + 0.5);
            if (!vLoc.getWorld().equals(w) || vLoc.distanceSquared(sLoc) >= minDistSq) {
                removeScaffoldBlock(bot, owner, s, botManager, coreProtect, protection);
            } else {
                keep.addLast(s);
            }
        }
        placedScaffolds.addAll(keep);
    }

    private void cleanupOldestScaffold(
            BotInstance bot,
            Player owner,
            BotManager botManager,
            CoreProtectBridge coreProtect,
            RegionProtectionBridge protection
    ) {
        ScaffoldBlock oldest = placedScaffolds.pollLast();
        if (oldest != null) {
            removeScaffoldBlock(bot, owner, oldest, botManager, coreProtect, protection);
        }
    }

    /**
     * 任務結束、暫停或收回隨從時，依 LIFO 順序挖回所有暫時墊方塊並歸還背包。
     */
    public void cleanupAll(
            BotInstance bot,
            Player owner,
            BotManager botManager,
            CoreProtectBridge coreProtect,
            RegionProtectionBridge protection
    ) {
        Deque<ScaffoldBlock> pending = new ArrayDeque<>();
        while (!placedScaffolds.isEmpty()) {
            ScaffoldBlock s = placedScaffolds.pop();
            if (!removeScaffoldBlock(bot, owner, s, botManager, coreProtect, protection)) {
                pending.addLast(s);
            }
        }
        placedScaffolds.addAll(pending);
        stuckTicks = 0;
        lastPosition = null;
    }

    private boolean removeScaffoldBlock(
            BotInstance bot,
            Player owner,
            ScaffoldBlock s,
            BotManager botManager,
            CoreProtectBridge coreProtect,
            RegionProtectionBridge protection
    ) {
        World world = Bukkit.getWorld(s.worldUuid());
        if (world == null || !world.isChunkLoaded(s.x() >> 4, s.z() >> 4)) {
            return false;
        }
        Block block = world.getBlockAt(s.x(), s.y(), s.z());
        if (block.getType() != s.material()) {
            return true;
        }
        if (protection != null) {
            if (owner == null) {
                return false;
            }
            if (!protection.canBreak(owner, block)) {
                return true;
            }
        }
        BlockData data = block.getBlockData();
        Location center = block.getLocation().add(0.5, 0.5, 0.5);
        if (s.originalData() != null) {
            block.setBlockData(s.originalData(), false);
        } else {
            block.setType(Material.AIR, false);
        }
        world.playSound(center, data.getSoundGroup().getBreakSound(), SoundCategory.BLOCKS, 0.6f, 1.1f);
        if (coreProtect != null && owner != null) {
            coreProtect.logRemoval(owner.getName(), block.getLocation(), s.material(), data);
        }
        if (s.consumedFromInventory()) {
            ItemStack leftover = botManager.addItemToBot(bot, new ItemStack(s.material()));
            if (leftover != null && leftover.getAmount() > 0) {
                world.dropItemNaturally(center, leftover);
            }
        }
        return true;
    }

    private static boolean isReplaceable(Block block) {
        Material type = block.getType();
        return type.isAir() || block.isLiquid() || type == Material.SHORT_GRASS || type == Material.TALL_GRASS
                || type == Material.FERN || type == Material.SNOW;
    }

    public int getActiveScaffoldCount() {
        return placedScaffolds.size();
    }
}
