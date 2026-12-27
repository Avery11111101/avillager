package com.avery.avillager.core;

import com.avery.avillager.api.BotEntityType;
import com.avery.avillager.api.BotMode;
import com.avery.avillager.api.InventoryMode;
import com.avery.avillager.api.VersionAdapter;
import com.avery.avillager.compat.CoreProtectBridge;
import com.avery.avillager.compat.RegionProtectionBridge;
import com.avery.avillager.gui.BotInventoryGui;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * 管理所有隨從實例、數量上限、權限驗證與 YAML 持久化儲存。
 */
public class BotManager {

    public static final String ADMIN_PERMISSION = "avillager.admin";

    private final JavaPlugin plugin;
    private final PluginConfig config;
    private final VersionAdapter adapter;
    private final CoreProtectBridge coreProtect;
    private final RegionProtectionBridge protection;
    private final NamespacedKey botIdKey;
    private final NamespacedKey ownerKey;
    private final File dataFile;

    private final Map<UUID, BotInstance> botsById = new HashMap<>();
    private final Map<UUID, List<UUID>> botsByOwner = new HashMap<>();
    private final Map<UUID, UUID> selectedBotByOwner = new HashMap<>();
    private final Map<UUID, ItemStack[]> sharedInventoriesByOwner = new HashMap<>();
    private final Map<UUID, InventoryMode> inventoryModeByOwner = new HashMap<>();
    private final Map<UUID, List<BuildJob>> buildProjectsByOwner = new HashMap<>();
    private final Map<UUID, UUID> activeBuildProjectByOwner = new HashMap<>();
    private final Map<UUID, Location> buildOriginByOwner = new HashMap<>();
    private final Map<UUID, Location> selectionPos1ByOwner = new HashMap<>();
    private final Map<UUID, Location> selectionPos2ByOwner = new HashMap<>();
    private final Map<UUID, MineJob> mineJobByOwner = new HashMap<>();
    private final Map<UUID, List<com.avery.avillager.actions.VillagerMover.ScaffoldBlock>> buildScaffoldsByOwner = new HashMap<>();
    private final PeerInventoryService peerInventoryService = new PeerInventoryService();

    public record DispatchResult(int newlySummoned, int joinedExisting, int totalWorkers, boolean hitLimit) {
    }

    public record ReturnResult(int returnedStacks, int droppedStacks) {
        public boolean hasItems() {
            return returnedStacks > 0 || droppedStacks > 0;
        }
    }

    public record DismissResult(boolean dismissed, ReturnResult items) {
    }

    public record DismissAllResult(int count, ReturnResult items) {
    }
    private int tickCounter = 0;
    private boolean dirty = false;

    public BotManager(JavaPlugin plugin, PluginConfig config, VersionAdapter adapter) {
        this.plugin = plugin;
        this.config = config;
        this.adapter = adapter;
        this.coreProtect = new CoreProtectBridge(plugin.getLogger());
        this.protection = new RegionProtectionBridge(plugin.getLogger(), config.isCheckBukkitProtectionEvents());
        this.botIdKey = new NamespacedKey(plugin, "avillager_id");
        this.ownerKey = new NamespacedKey(plugin, "owner_uuid");
        this.dataFile = new File(plugin.getDataFolder(), "data/bots.yml");
    }

    public NamespacedKey getBotIdKey() { return botIdKey; }
    public NamespacedKey getOwnerKey() { return ownerKey; }
    public PluginConfig getConfig() { return config; }
    public VersionAdapter getAdapter() { return adapter; }
    public CoreProtectBridge getCoreProtect() { return coreProtect; }
    public RegionProtectionBridge getProtection() { return protection; }
    public JavaPlugin getPlugin() { return plugin; }
    public PeerInventoryService getPeerInventoryService() { return peerInventoryService; }

    public void reloadProtectionSettings() {
        this.protection.setCheckBukkitEvents(config.isCheckBukkitProtectionEvents());
    }

    public boolean canAccess(Player player, BotInstance bot) {
        return player.getUniqueId().equals(bot.getOwnerUuid()) || player.hasPermission(ADMIN_PERMISSION);
    }

    public List<BotInstance> getBotsByOwner(UUID ownerUuid) {
        List<UUID> ids = botsByOwner.getOrDefault(ownerUuid, Collections.emptyList());
        List<BotInstance> result = new ArrayList<>();
        for (UUID id : ids) {
            BotInstance bot = botsById.get(id);
            if (bot != null) {
                result.add(bot);
            }
        }
        return result;
    }

    public BotInstance getPrimaryBot(UUID ownerUuid) {
        UUID selectedId = selectedBotByOwner.get(ownerUuid);
        if (selectedId != null) {
            BotInstance selected = botsById.get(selectedId);
            if (selected != null && selected.getOwnerUuid().equals(ownerUuid)) {
                return selected;
            }
            selectedBotByOwner.remove(ownerUuid);
        }
        List<BotInstance> list = getBotsByOwner(ownerUuid);
        return list.isEmpty() ? null : list.get(0);
    }

    public boolean isSelectedBot(BotInstance bot) {
        if (bot == null) {
            return false;
        }
        BotInstance primary = getPrimaryBot(bot.getOwnerUuid());
        return primary != null && primary.getBotId().equals(bot.getBotId());
    }

    public void selectBot(UUID ownerUuid, BotInstance bot) {
        if (ownerUuid == null || bot == null || !bot.getOwnerUuid().equals(ownerUuid)) {
            return;
        }
        selectedBotByOwner.put(ownerUuid, bot.getBotId());
        saveAll();
    }

    /**
     * 依編號（如 2、#2、@2）或自訂名稱搜尋玩家名下的隨從。
     */
    public BotInstance resolveBotTarget(UUID ownerUuid, String selector) {
        if (selector == null || selector.isBlank()) {
            return null;
        }
        String trimmed = selector.trim();
        if (trimmed.startsWith("@") || trimmed.startsWith("#")) {
            trimmed = trimmed.substring(1).trim();
        }
        List<BotInstance> list = getBotsByOwner(ownerUuid);
        // 先嘗試以編號比對
        try {
            int number = Integer.parseInt(trimmed);
            for (BotInstance bot : list) {
                if (bot.getBotNumber() == number) {
                    return bot;
                }
            }
        } catch (NumberFormatException ignored) {
            // 改以名稱比對
        }
        for (BotInstance bot : list) {
            if (bot.getNickname() != null && bot.getNickname().equalsIgnoreCase(trimmed)) {
                return bot;
            }
        }
        return null;
    }

    public int getNextBotNumber(UUID ownerUuid) {
        int max = 0;
        for (BotInstance bot : getBotsByOwner(ownerUuid)) {
            if (bot.getBotNumber() > max) {
                max = bot.getBotNumber();
            }
        }
        return max + 1;
    }

    public void renameBot(BotInstance bot, String nickname) {
        if (bot == null) {
            return;
        }
        bot.setNickname(nickname);
        updateVillagerDisplayName(bot);
        saveAll();
    }

    public void updateVillagerDisplayName(BotInstance bot) {
        LivingEntity entity = bot.getEntity();
        if (entity == null) {
            return;
        }
        String ownerName = Optional.ofNullable(Bukkit.getOfflinePlayer(bot.getOwnerUuid()).getName()).orElse("玩家");
        entity.customName(Component.text(bot.formatDisplayLabel(ownerName), NamedTextColor.GOLD));
        entity.setCustomNameVisible(true);
    }

    public boolean setBotSkin(BotInstance bot, String skinName, Player actor, Runnable onApplied) {
        if (bot == null) {
            return false;
        }
        bot.setSkinName(skinName);
        saveAll();
        LivingEntity entity = bot.getEntity();
        if (entity == null) {
            return false;
        }
        Player owner = Bukkit.getPlayer(bot.getOwnerUuid());
        adapter.applyPlayerSkin(plugin, entity, owner != null ? owner : actor, bot.getSkinName(), onApplied);
        return entity instanceof Mannequin;
    }

    public void reapplyOwnerBotSkins(Player owner) {
        if (owner == null) {
            return;
        }
        for (BotInstance bot : getBotsByOwner(owner.getUniqueId())) {
            LivingEntity entity = bot.getEntity();
            if (entity instanceof Mannequin) {
                adapter.applyPlayerSkin(plugin, entity, owner, bot.getSkinName(), null);
            }
        }
    }

    public InventoryMode getEffectiveInventoryMode(UUID ownerUuid) {
        return inventoryModeByOwner.getOrDefault(ownerUuid, config.getDefaultInventoryMode());
    }

    public void setPlayerInventoryMode(UUID ownerUuid, InventoryMode mode) {
        if (ownerUuid == null || mode == null) {
            return;
        }
        InventoryMode previous = getEffectiveInventoryMode(ownerUuid);
        inventoryModeByOwner.put(ownerUuid, mode);
        if (previous != mode) {
            peerInventoryService.releaseAllForOwner(ownerUuid);
            for (BotInstance b : getBotsByOwner(ownerUuid)) {
                peerInventoryService.releaseAllByBorrower(b.getBotId());
                peerInventoryService.releaseAllForOwner(b.getBotId());
            }
            invalidateAndCloseInventoryViews(
                    ownerUuid,
                    null,
                    "背包模式已切換為「" + mode.getDisplayName() + "」，已關閉原本開啟的隨從背包介面。"
            );
        }
        saveAll();
    }

    public ItemStack[] getSharedInventory(UUID ownerUuid) {
        return sharedInventoriesByOwner.computeIfAbsent(ownerUuid, k -> new ItemStack[config.getInventorySize()]);
    }

    /**
     * 取得擁有者名下所有建築專案（會保留到使用者手動移除為止，含已完成專案）。
     */
    public List<BuildJob> getBuildProjects(UUID ownerUuid) {
        if (ownerUuid == null) {
            return List.of();
        }
        return Collections.unmodifiableList(buildProjectsByOwner.getOrDefault(ownerUuid, List.of()));
    }

    public BuildJob getBuildProjectById(UUID ownerUuid, UUID jobId) {
        if (ownerUuid == null || jobId == null) {
            return null;
        }
        for (BuildJob job : buildProjectsByOwner.getOrDefault(ownerUuid, List.of())) {
            if (job.getJobId().equals(jobId)) {
                return job;
            }
        }
        return null;
    }

    public void addBuildProject(UUID ownerUuid, BuildJob job, boolean setActive) {
        if (ownerUuid == null || job == null) {
            return;
        }
        List<BuildJob> list = buildProjectsByOwner.computeIfAbsent(ownerUuid, k -> new ArrayList<>());
        boolean exists = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).getJobId().equals(job.getJobId())) {
                list.set(i, job);
                exists = true;
                break;
            }
        }
        if (!exists) {
            list.add(job);
        }
        if (setActive || !activeBuildProjectByOwner.containsKey(ownerUuid)) {
            activeBuildProjectByOwner.put(ownerUuid, job.getJobId());
            for (BotInstance b : getBotsByOwner(ownerUuid)) {
                b.setBuildJob(job);
            }
        }
        markDirty();
    }

    public boolean selectBuildProject(UUID ownerUuid, UUID jobId) {
        BuildJob found = getBuildProjectById(ownerUuid, jobId);
        if (found == null) {
            return false;
        }
        activeBuildProjectByOwner.put(ownerUuid, found.getJobId());
        for (BotInstance b : getBotsByOwner(ownerUuid)) {
            b.setBuildJob(found);
        }
        saveAll();
        return true;
    }

    /**
     * 手動移除指定的建築專案（唯一會刪除專案的入口）。
     */
    public boolean removeBuildProject(UUID ownerUuid, UUID jobId) {
        if (ownerUuid == null || jobId == null) {
            return false;
        }
        List<BuildJob> list = buildProjectsByOwner.get(ownerUuid);
        if (list == null || list.isEmpty()) {
            return false;
        }
        BuildJob removed = null;
        for (Iterator<BuildJob> it = list.iterator(); it.hasNext(); ) {
            BuildJob j = it.next();
            if (j.getJobId().equals(jobId)) {
                removed = j;
                it.remove();
                break;
            }
        }
        if (removed == null) {
            return false;
        }
        for (BotInstance b : getBotsByOwner(ownerUuid)) {
            if (b.getCurrentTask() instanceof com.avery.avillager.actions.FillAction fill
                    && fill.getJob().getJobId().equals(jobId)) {
                b.setTask(null);
            }
            if (b.getBuildJob() != null && b.getBuildJob().getJobId().equals(jobId)) {
                b.setBuildJob(null);
            }
        }
        cleanupPersistedBuildScaffolds(ownerUuid, Bukkit.getPlayer(ownerUuid), removed);
        if (jobId.equals(activeBuildProjectByOwner.get(ownerUuid))) {
            if (list.isEmpty()) {
                activeBuildProjectByOwner.remove(ownerUuid);
            } else {
                BuildJob next = list.get(list.size() - 1);
                activeBuildProjectByOwner.put(ownerUuid, next.getJobId());
                for (BotInstance b : getBotsByOwner(ownerUuid)) {
                    b.setBuildJob(next);
                }
            }
        }
        if (list.isEmpty()) {
            buildProjectsByOwner.remove(ownerUuid);
        }
        saveAll();
        return true;
    }

    /**
     * 取得擁有者目前選中的建築專案（即使已完成也會保留，直到手動移除）。
     */
    public BuildJob getBuildJob(UUID ownerUuid) {
        if (ownerUuid == null) {
            return null;
        }
        UUID activeId = activeBuildProjectByOwner.get(ownerUuid);
        if (activeId != null) {
            BuildJob active = getBuildProjectById(ownerUuid, activeId);
            if (active != null) {
                return active;
            }
            activeBuildProjectByOwner.remove(ownerUuid);
        }
        List<BuildJob> list = buildProjectsByOwner.get(ownerUuid);
        if (list != null && !list.isEmpty()) {
            BuildJob last = list.get(list.size() - 1);
            activeBuildProjectByOwner.put(ownerUuid, last.getJobId());
            return last;
        }
        return null;
    }

    public void setBuildJob(UUID ownerUuid, BuildJob job) {
        if (ownerUuid == null) {
            return;
        }
        if (job == null) {
            activeBuildProjectByOwner.remove(ownerUuid);
            for (BotInstance b : getBotsByOwner(ownerUuid)) {
                b.setBuildJob(null);
            }
            markDirty();
            return;
        }
        addBuildProject(ownerUuid, job, true);
    }

    public void clearBuildJob(UUID ownerUuid) {
        if (ownerUuid == null) {
            return;
        }
        BuildJob active = getBuildJob(ownerUuid);
        if (active != null) {
            removeBuildProject(ownerUuid, active.getJobId());
        }
    }

    // ---- 擁有者層級選區（藍圖子頁面）與協作挖掘 ----

    public Location getSelectionPos1(UUID ownerUuid) {
        Location loc = selectionPos1ByOwner.get(ownerUuid);
        return loc == null ? null : loc.clone();
    }

    public Location getSelectionPos2(UUID ownerUuid) {
        Location loc = selectionPos2ByOwner.get(ownerUuid);
        return loc == null ? null : loc.clone();
    }

    public void setSelectionPos1(UUID ownerUuid, Location loc) {
        if (ownerUuid == null) return;
        if (loc == null) {
            selectionPos1ByOwner.remove(ownerUuid);
            clearMineJob(ownerUuid);
        } else {
            selectionPos1ByOwner.put(ownerUuid, loc.getBlock().getLocation());
            clearMineJobIfRegionChanged(ownerUuid);
        }
        for (BotInstance b : getBotsByOwner(ownerUuid)) {
            b.setPos1(loc == null ? null : loc.getBlock().getLocation());
        }
    }

    public void setSelectionPos2(UUID ownerUuid, Location loc) {
        if (ownerUuid == null) return;
        if (loc == null) {
            selectionPos2ByOwner.remove(ownerUuid);
            clearMineJob(ownerUuid);
        } else {
            selectionPos2ByOwner.put(ownerUuid, loc.getBlock().getLocation());
            clearMineJobIfRegionChanged(ownerUuid);
        }
        for (BotInstance b : getBotsByOwner(ownerUuid)) {
            b.setPos2(loc == null ? null : loc.getBlock().getLocation());
        }
    }

    private void clearMineJobIfRegionChanged(UUID ownerUuid) {
        MineJob existing = mineJobByOwner.get(ownerUuid);
        if (existing == null) {
            return;
        }
        BlockRegion current = getSelectionRegion(ownerUuid);
        if (current == null || !existing.getRegion().sameBounds(current)) {
            clearMineJob(ownerUuid);
        }
    }

    public BlockRegion getSelectionRegion(UUID ownerUuid) {
        return BlockRegion.fromLocations(selectionPos1ByOwner.get(ownerUuid), selectionPos2ByOwner.get(ownerUuid));
    }

    public void clearSelection(UUID ownerUuid) {
        setSelectionPos1(ownerUuid, null);
        setSelectionPos2(ownerUuid, null);
        clearMineJob(ownerUuid);
    }

    public MineJob getMineJob(UUID ownerUuid) {
        if (ownerUuid == null) return null;
        MineJob job = mineJobByOwner.get(ownerUuid);
        if (job != null && job.isCompleted()) {
            mineJobByOwner.remove(ownerUuid);
            return null;
        }
        return job;
    }

    public void setMineJob(UUID ownerUuid, MineJob job) {
        if (ownerUuid == null) return;
        if (job == null || job.isCompleted()) {
            mineJobByOwner.remove(ownerUuid);
        } else {
            mineJobByOwner.put(ownerUuid, job);
        }
    }

    public void clearMineJob(UUID ownerUuid) {
        if (ownerUuid == null) return;
        MineJob existing = mineJobByOwner.remove(ownerUuid);
        if (existing != null) {
            for (BotInstance b : getBotsByOwner(ownerUuid)) {
                if (b.getCurrentTask() instanceof com.avery.avillager.actions.MineAction mine
                        && mine.getJob() == existing) {
                    b.setTask(null);
                }
            }
        }
    }

    /**
     * 記錄建築期間放置的暫時墊腳方塊（例如泥土），支援伺服器重啟後仍能移除並還原原版方塊。
     */
    public void recordBuildScaffold(UUID ownerUuid, com.avery.avillager.actions.VillagerMover.ScaffoldBlock scaffold) {
        if (ownerUuid == null || scaffold == null) {
            return;
        }
        List<com.avery.avillager.actions.VillagerMover.ScaffoldBlock> list =
                buildScaffoldsByOwner.computeIfAbsent(ownerUuid, k -> new ArrayList<>());
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).samePosition(scaffold)) {
                list.set(i, scaffold);
                markDirty();
                return;
            }
        }
        list.add(scaffold);
        markDirty();
    }

    public void removeBuildScaffold(UUID ownerUuid, com.avery.avillager.actions.VillagerMover.ScaffoldBlock scaffold) {
        if (ownerUuid == null || scaffold == null) {
            return;
        }
        List<com.avery.avillager.actions.VillagerMover.ScaffoldBlock> list = buildScaffoldsByOwner.get(ownerUuid);
        if (list == null) {
            return;
        }
        if (list.removeIf(existing -> existing.samePosition(scaffold))) {
            if (list.isEmpty()) {
                buildScaffoldsByOwner.remove(ownerUuid);
            }
            markDirty();
        }
    }

    public int getPersistedBuildScaffoldCount(UUID ownerUuid) {
        List<com.avery.avillager.actions.VillagerMover.ScaffoldBlock> list = buildScaffoldsByOwner.get(ownerUuid);
        return list == null ? 0 : list.size();
    }

    /**
     * 檢查指定座標目前是否為該擁有者建築的暫時墊腳方塊（逐層驗收時略過，避免與鷹架互相衝突）。
     */
    public boolean isPersistedBuildScaffold(UUID ownerUuid, UUID worldUuid, int x, int y, int z) {
        List<com.avery.avillager.actions.VillagerMover.ScaffoldBlock> list = buildScaffoldsByOwner.get(ownerUuid);
        if (list == null || list.isEmpty() || worldUuid == null) {
            return false;
        }
        for (com.avery.avillager.actions.VillagerMover.ScaffoldBlock scaffold : list) {
            if (scaffold.x() == x && scaffold.y() == y && scaffold.z() == z
                    && worldUuid.equals(scaffold.worldUuid())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 檢查指定座標目前是否為該擁有者任一建築隨從暫時挖開待還原的障礙方塊。
     */
    public boolean isActiveTempObstacle(UUID ownerUuid, UUID worldUuid, int x, int y, int z) {
        if (ownerUuid == null || worldUuid == null) {
            return false;
        }
        for (BotInstance bot : getBotsByOwner(ownerUuid)) {
            if (bot.getCurrentTask() instanceof com.avery.avillager.actions.FillAction fillAction
                    && fillAction.hasTempObstacle(worldUuid, x, y, z)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 清除並還原該擁有者名下所有持久化的建築暫時墊腳方塊（若區塊未載入則保留待下次載入時清理）。
     */
    public void cleanupPersistedBuildScaffolds(Player owner, BuildJob keepJob) {
        if (owner != null) {
            cleanupPersistedBuildScaffolds(owner.getUniqueId(), owner, keepJob);
        }
    }

    public void cleanupPersistedBuildScaffolds(UUID ownerUuid, Player owner, BuildJob keepJob) {
        if (ownerUuid == null) {
            return;
        }
        List<com.avery.avillager.actions.VillagerMover.ScaffoldBlock> list = buildScaffoldsByOwner.get(ownerUuid);
        if (list == null || list.isEmpty()) {
            return;
        }
        List<com.avery.avillager.actions.VillagerMover.ScaffoldBlock> pending = new ArrayList<>();
        BotInstance returnBot = getPrimaryBot(ownerUuid);
        // 依 LIFO 順序（由後往前）拆回暫時墊腳方塊
        for (int i = list.size() - 1; i >= 0; i--) {
            com.avery.avillager.actions.VillagerMover.ScaffoldBlock s = list.get(i);
            org.bukkit.World world = Bukkit.getWorld(s.worldUuid());
            if (world == null || !world.isChunkLoaded(s.x() >> 4, s.z() >> 4)) {
                pending.add(s);
                continue;
            }
            org.bukkit.block.Block block = world.getBlockAt(s.x(), s.y(), s.z());
            if (block.getType() != s.material()) {
                continue;
            }
            if (isPlannedBlockMatch(keepJob, s.worldUuid(), s.x(), s.y(), s.z(), s.material())) {
                continue;
            }
            if (protection != null && owner != null && !protection.canBreak(owner, block)) {
                continue;
            }
            org.bukkit.block.data.BlockData oldScaffoldData = block.getBlockData();
            Location center = block.getLocation().add(0.5, 0.5, 0.5);
            if (s.originalData() != null) {
                block.setBlockData(s.originalData(), false);
            } else {
                block.setType(Material.AIR, false);
            }
            world.playSound(center, oldScaffoldData.getSoundGroup().getBreakSound(), SoundCategory.BLOCKS, 0.6f, 1.1f);
            if (coreProtect != null && owner != null) {
                coreProtect.logRemoval(owner.getName(), block.getLocation(), s.material(), oldScaffoldData);
            }
            if (s.consumedFromInventory() && returnBot != null) {
                ItemStack leftover = addItemToBot(returnBot, new ItemStack(s.material()));
                if (leftover != null && leftover.getAmount() > 0) {
                    world.dropItemNaturally(center, leftover);
                }
            }
        }
        if (pending.isEmpty()) {
            buildScaffoldsByOwner.remove(ownerUuid);
        } else {
            Collections.reverse(pending);
            buildScaffoldsByOwner.put(ownerUuid, pending);
        }
        markDirty();
    }

    private static boolean isPlannedBlockMatch(BuildJob job, UUID worldUuid, int x, int y, int z, Material material) {
        if (job == null || !job.getWorldUuid().equals(worldUuid)) {
            return false;
        }
        for (com.avery.avillager.actions.HouseBlueprint.PlannedBlock planned : job.getPlan()) {
            if (planned.x() == x && planned.y() == y && planned.z() == z && planned.material() == material) {
                return true;
            }
        }
        return false;
    }

    public Location getBuildOrigin(UUID ownerUuid) {
        if (ownerUuid == null) {
            return null;
        }
        Location origin = buildOriginByOwner.get(ownerUuid);
        return (origin == null) ? null : origin.clone();
    }

    public void setBuildOrigin(UUID ownerUuid, Location origin) {
        if (ownerUuid == null) {
            return;
        }
        if (origin == null) {
            buildOriginByOwner.remove(ownerUuid);
        } else {
            buildOriginByOwner.put(ownerUuid, origin.getBlock().getLocation());
        }
        saveAll();
    }

    /**
     * 決定新建藍圖時使用的起點：優先採用預先設定的建築起點，否則使用玩家目前腳下位置。
     */
    public Location resolveBuildOrigin(Player player) {
        Location preset = getBuildOrigin(player.getUniqueId());
        if (preset != null && preset.getWorld() != null) {
            return preset;
        }
        return player.getLocation().getBlock().getLocation();
    }

    /**
     * 讓玩家名下尚未參與此建築的隨從一併加入協作施工。
     */
    public int joinBotsToBuild(Player owner, BuildJob job) {
        return dispatchBotsToBuild(owner, job, Integer.MAX_VALUE, BotMode.SURVIVAL, false).joinedExisting();
    }

    /**
     * 大量派出隨從協作同一個建築專案：
     * 1. 優先調派現有未參與該專案的隨從。
     * 2. 若數量仍不足且允許召喚，自動補充召喚新隨從（一般玩家受 max-bots-per-player 限制，管理員無限制）。
     */
    public DispatchResult dispatchBotsToBuild(
            Player owner,
            BuildJob job,
            int requestedCount,
            BotMode summonMode,
            boolean allowSummonNew
    ) {
        if (owner == null || job == null || job.isCompleted()) {
            return new DispatchResult(0, 0, job == null ? 0 : job.getActiveWorkerCount(), false);
        }
        UUID ownerUuid = owner.getUniqueId();
        int remaining = Math.max(0, requestedCount);
        int joinedExisting = 0;
        int newlySummoned = 0;
        boolean hitLimit = false;

        for (BotInstance b : getBotsByOwner(ownerUuid)) {
            if (b.getCurrentTask() instanceof com.avery.avillager.actions.FillAction fill
                    && fill.getJob().getJobId().equals(job.getJobId())) {
                if (b.isPaused()) {
                    b.setPaused(false);
                }
                continue;
            }
            if (remaining <= 0) {
                break;
            }
            b.setTask(new com.avery.avillager.actions.FillAction(config, adapter, this, job));
            joinedExisting++;
            remaining--;
        }

        if (allowSummonNew) {
            boolean isAdmin = owner.hasPermission(ADMIN_PERMISSION);
            while (remaining > 0) {
                int currentCount = getBotsByOwner(ownerUuid).size();
                if (!isAdmin && currentCount >= config.getMaxBotsPerPlayer()) {
                    hitLimit = true;
                    break;
                }
                BotInstance extra = summonBot(owner, summonMode);
                if (extra == null) {
                    hitLimit = true;
                    break;
                }
                extra.setTask(new com.avery.avillager.actions.FillAction(config, adapter, this, job));
                newlySummoned++;
                remaining--;
            }
        }

        job.setPaused(false);
        saveAll();
        return new DispatchResult(newlySummoned, joinedExisting, job.getActiveWorkerCount(), hitLimit);
    }

    /**
     * 大量派出隨從協作同一個挖掘選區。
     */
    public DispatchResult dispatchBotsToMine(
            Player owner,
            MineJob job,
            int requestedCount,
            BotMode summonMode,
            boolean allowSummonNew
    ) {
        if (owner == null || job == null || job.isCompleted()) {
            return new DispatchResult(0, 0, job == null ? 0 : job.getActiveWorkerCount(), false);
        }
        UUID ownerUuid = owner.getUniqueId();
        int remaining = Math.max(0, requestedCount);
        int joinedExisting = 0;
        int newlySummoned = 0;
        boolean hitLimit = false;

        for (BotInstance b : getBotsByOwner(ownerUuid)) {
            if (b.getCurrentTask() instanceof com.avery.avillager.actions.MineAction mine
                    && mine.getJob() == job) {
                if (b.isPaused()) {
                    b.setPaused(false);
                }
                continue;
            }
            if (remaining <= 0) {
                break;
            }
            b.setTask(new com.avery.avillager.actions.MineAction(config, adapter, this, job));
            joinedExisting++;
            remaining--;
        }

        if (allowSummonNew) {
            boolean isAdmin = owner.hasPermission(ADMIN_PERMISSION);
            while (remaining > 0) {
                int currentCount = getBotsByOwner(ownerUuid).size();
                if (!isAdmin && currentCount >= config.getMaxBotsPerPlayer()) {
                    hitLimit = true;
                    break;
                }
                BotInstance extra = summonBot(owner, summonMode);
                if (extra == null) {
                    hitLimit = true;
                    break;
                }
                extra.setTask(new com.avery.avillager.actions.MineAction(config, adapter, this, job));
                newlySummoned++;
                remaining--;
            }
        }

        job.setPaused(false);
        return new DispatchResult(newlySummoned, joinedExisting, job.getActiveWorkerCount(), hitLimit);
    }

    public int pauseAllWorkersForBuild(UUID ownerUuid, BuildJob job) {
        if (ownerUuid == null || job == null) {
            return 0;
        }
        int pausedCount = 0;
        for (BotInstance b : getBotsByOwner(ownerUuid)) {
            if (b.getCurrentTask() instanceof com.avery.avillager.actions.FillAction fill
                    && fill.getJob().getJobId().equals(job.getJobId())) {
                if (!b.isPaused()) {
                    b.setPaused(true);
                    pausedCount++;
                }
            }
        }
        if (!job.isCompleted()) {
            job.setPaused(true);
        }
        return pausedCount;
    }

    public int resumeAllWorkersForBuild(UUID ownerUuid, BuildJob job) {
        if (ownerUuid == null || job == null || job.isCompleted()) {
            return 0;
        }
        job.setPaused(false);
        job.pruneStaleClaims();
        job.clearDeferred();
        int resumedCount = 0;
        for (BotInstance b : getBotsByOwner(ownerUuid)) {
            if (b.getCurrentTask() instanceof com.avery.avillager.actions.FillAction fill
                    && fill.getJob().getJobId().equals(job.getJobId())) {
                if (b.isPaused()) {
                    b.setPaused(false);
                }
                resumedCount++;
            }
        }
        return resumedCount;
    }

    public boolean hasPausedWorkersForBuild(UUID ownerUuid, BuildJob job) {
        if (ownerUuid == null || job == null) {
            return false;
        }
        if (job.isPaused()) {
            return true;
        }
        for (BotInstance b : getBotsByOwner(ownerUuid)) {
            if (b.getCurrentTask() instanceof com.avery.avillager.actions.FillAction fill
                    && fill.getJob().getJobId().equals(job.getJobId())
                    && b.isPaused()) {
                return true;
            }
        }
        return false;
    }

    public int stopAllWorkersForBuild(UUID ownerUuid, BuildJob job) {
        if (ownerUuid == null || job == null) return 0;
        int stopped = 0;
        for (BotInstance b : getBotsByOwner(ownerUuid)) {
            if (b.getCurrentTask() instanceof com.avery.avillager.actions.FillAction fill
                    && fill.getJob().getJobId().equals(job.getJobId())) {
                b.setTask(null);
                stopped++;
            }
        }
        if (!job.isCompleted()) {
            job.setPaused(true);
        }
        saveAll();
        return stopped;
    }

    public int stopAllWorkersForMine(UUID ownerUuid, MineJob job) {
        if (ownerUuid == null || job == null) return 0;
        int stopped = 0;
        for (BotInstance b : getBotsByOwner(ownerUuid)) {
            if (b.getCurrentTask() instanceof com.avery.avillager.actions.MineAction mine
                    && mine.getJob() == job) {
                b.setTask(null);
                stopped++;
            }
        }
        if (!job.isCompleted()) {
            job.setPaused(true);
        }
        return stopped;
    }

    /**
     * 依目前背包模式取得隨從實際操作的背包陣列：
     * - SHARED：同一玩家共用的虛擬背包池
     * - INDEPENDENT：該隨從獨立的虛擬背包
     * - PLAYER：直接回傳擁有者本體背包 storage contents（若離線則回傳快取）
     */
    public ItemStack[] getEffectiveInventory(BotInstance bot) {
        InventoryMode mode = getEffectiveInventoryMode(bot.getOwnerUuid());
        return switch (mode) {
            case SHARED -> getSharedInventory(bot.getOwnerUuid());
            case INDEPENDENT -> bot.getInventoryContents();
            case PLAYER -> {
                Player owner = Bukkit.getPlayer(bot.getOwnerUuid());
                if (owner != null && owner.isOnline()) {
                    yield owner.getInventory().getStorageContents();
                }
                yield getSharedInventory(bot.getOwnerUuid());
            }
        };
    }

    /**
     * 將修改後的背包陣列寫回對應儲存體（PLAYER 模式會即時寫回玩家本體背包）。
     */
    public void commitEffectiveInventory(BotInstance bot, ItemStack[] contents) {
        if (bot == null) {
            return;
        }
        commitEffectiveInventory(bot, contents, getEffectiveInventoryMode(bot.getOwnerUuid()));
    }

    /**
     * 將共用背包（或獨立模式下的共用物資空間）內容寫回並同步開啟中的共用介面。
     */
    public void commitSharedInventory(UUID ownerUuid, ItemStack[] contents) {
        if (ownerUuid == null) {
            return;
        }
        ItemStack[] normalized = normalizeArray(contents, config.getInventorySize());
        sharedInventoriesByOwner.put(ownerUuid, normalized);
        syncOpenSharedInventoryViews(ownerUuid);
    }

    /**
     * 依指定 {@link InventoryMode} 寫回背包內容，避免關閉舊 GUI 時跨模式覆蓋或因 54 > 36 造成崩潰。
     */
    public void commitEffectiveInventory(BotInstance bot, ItemStack[] contents, InventoryMode mode) {
        if (bot == null || mode == null) {
            return;
        }
        switch (mode) {
            case SHARED -> {
                ItemStack[] normalized = normalizeArray(contents, config.getInventorySize());
                sharedInventoriesByOwner.put(bot.getOwnerUuid(), normalized);
                syncOpenInventoryViews(bot);
            }
            case INDEPENDENT -> {
                bot.setInventoryContents(contents, config.getInventorySize());
                syncOpenInventoryViews(bot);
            }
            case PLAYER -> {
                Player owner = Bukkit.getPlayer(bot.getOwnerUuid());
                if (owner != null && owner.isOnline()) {
                    if (contents != null && contents.length <= 36) {
                        owner.getInventory().setStorageContents(contents);
                    }
                } else {
                    sharedInventoriesByOwner.put(bot.getOwnerUuid(), normalizeArray(contents, config.getInventorySize()));
                }
            }
        }
    }

    public ItemStack addItemToBot(BotInstance bot, ItemStack toAdd) {
        ItemStack[] inv = getEffectiveInventory(bot);
        ItemStack leftover = InventoryHelper.addItem(inv, toAdd);
        commitEffectiveInventory(bot, inv);
        return leftover;
    }

    public boolean consumeMaterialFromBot(BotInstance bot, Material material) {
        return peerInventoryService.consumeMaterial(this, bot, material);
    }

    public ItemStack[] getCombinedInventorySnapshot(UUID ownerUuid, BotInstance preferredBot) {
        return peerInventoryService.getCombinedInventorySnapshot(this, ownerUuid, preferredBot);
    }

    public boolean hasAnyMaterialInPeers(BotInstance bot, Collection<Material> materials) {
        return peerInventoryService.hasAnyMaterial(this, bot, materials);
    }

    public boolean hasSpaceInBot(BotInstance bot, ItemStack sample) {
        return InventoryHelper.hasSpaceFor(getEffectiveInventory(bot), sample);
    }

    private ItemStack[] normalizeArray(ItemStack[] contents, int expectedSize) {
        ItemStack[] normalized = new ItemStack[expectedSize];
        if (contents != null) {
            System.arraycopy(contents, 0, normalized, 0, Math.min(contents.length, expectedSize));
        }
        return normalized;
    }

    public BotInstance getBotById(UUID botId) {
        return botsById.get(botId);
    }

    public BotInstance getBotByEntity(Entity entity) {
        if (entity == null || !entity.getPersistentDataContainer().has(botIdKey, PersistentDataType.STRING)) {
            return null;
        }
        String rawId = entity.getPersistentDataContainer().get(botIdKey, PersistentDataType.STRING);
        if (rawId == null) {
            return null;
        }
        try {
            return botsById.get(UUID.fromString(rawId));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    public BotInstance summonBot(Player owner, BotMode requestedMode) {
        int currentCount = getBotsByOwner(owner.getUniqueId()).size();
        if (currentCount >= config.getMaxBotsPerPlayer() && !owner.hasPermission(ADMIN_PERMISSION)) {
            owner.sendMessage(Component.text(
                    "已達隨從召喚上限（" + config.getMaxBotsPerPlayer() + " 隻），請先使用 /avillager dismiss 收回舊隨從。",
                    NamedTextColor.RED
            ));
            return null;
        }

        BotMode effectiveMode = (requestedMode == BotMode.CREATIVE && owner.hasPermission(ADMIN_PERMISSION))
                ? BotMode.CREATIVE
                : BotMode.SURVIVAL;

        Location spawnLoc = owner.getLocation();
        UUID botId = UUID.randomUUID();
        int botNumber = getNextBotNumber(owner.getUniqueId());
        BotInstance bot = new BotInstance(botId, owner.getUniqueId(), botNumber, null, null, effectiveMode, config.getInventorySize());
        Class<? extends LivingEntity> entityClass = (config.getEntityType() == BotEntityType.VILLAGER)
                ? Villager.class
                : Mannequin.class;
        LivingEntity spawned = spawnLoc.getWorld().spawn(spawnLoc, entityClass, e -> {
            adapter.setupBotEntity(
                    e,
                    botId,
                    owner.getUniqueId(),
                    config.isInvulnerable(),
                    effectiveMode,
                    botIdKey,
                    ownerKey
            );
            e.customName(Component.text(bot.formatDisplayLabel(owner.getName()), NamedTextColor.GOLD));
            e.setCustomNameVisible(true);
        });
        if (spawned instanceof Mannequin) {
            adapter.applyPlayerSkin(plugin, spawned, owner, null, null);
        }

        bot.setEntityUuid(spawned.getUniqueId());
        BuildJob existingJob = getBuildJob(owner.getUniqueId());
        if (existingJob != null) {
            bot.setBuildJob(existingJob);
        }
        Location selPos1 = selectionPos1ByOwner.get(owner.getUniqueId());
        Location selPos2 = selectionPos2ByOwner.get(owner.getUniqueId());
        if (selPos1 != null) {
            bot.setPos1(selPos1.clone());
        }
        if (selPos2 != null) {
            bot.setPos2(selPos2.clone());
        }
        registerBot(bot);
        selectedBotByOwner.put(owner.getUniqueId(), botId);
        saveAll();
        return bot;
    }

    /**
     * 隨從死亡後於擁有者附近重新召喚出「原本那一隻」（保留編號、名稱、皮膚、模式與背包），
     * 並依設定步行返回死亡地點繼續原本的任務。
     */
    public BotInstance respawnExistingBot(BotInstance oldBot, Player owner, Location deathLoc, BotTask previousTask) {
        if (oldBot == null || owner == null || !owner.isOnline()) {
            return null;
        }

        Location effectiveDeathLoc = (deathLoc != null) ? deathLoc : oldBot.getPendingRespawnDeathLoc();
        BotTask effectiveTask = (previousTask != null) ? previousTask : oldBot.getPendingRespawnTask();

        Location spawnLoc = owner.getLocation();
        Class<? extends LivingEntity> entityClass = (config.getEntityType() == BotEntityType.VILLAGER)
                ? Villager.class
                : Mannequin.class;
        LivingEntity spawned = spawnLoc.getWorld().spawn(spawnLoc, entityClass, e -> {
            adapter.setupBotEntity(
                    e,
                    oldBot.getBotId(),
                    oldBot.getOwnerUuid(),
                    config.isInvulnerable(),
                    oldBot.getMode(),
                    botIdKey,
                    ownerKey
            );
            e.customName(Component.text(oldBot.formatDisplayLabel(owner.getName()), NamedTextColor.GOLD));
            e.setCustomNameVisible(true);
        });
        if (spawned instanceof Mannequin) {
            adapter.applyPlayerSkin(plugin, spawned, owner, oldBot.getSkinName(), null);
        }

        oldBot.setPendingRespawn(false);
        oldBot.setEntityUuid(spawned.getUniqueId());
        BuildJob ownerJob = getBuildJob(oldBot.getOwnerUuid());
        if (ownerJob != null) {
            oldBot.setBuildJob(ownerJob);
        }
        registerBot(oldBot);
        selectedBotByOwner.putIfAbsent(oldBot.getOwnerUuid(), oldBot.getBotId());

        if (effectiveTask != null) {
            if (config.isWalkBackToDeathLocation() && effectiveDeathLoc != null && effectiveDeathLoc.getWorld() != null) {
                oldBot.setTask(new com.avery.avillager.actions.ReturnAndResumeTask(this, effectiveDeathLoc, effectiveTask));
            } else {
                oldBot.setTask(effectiveTask);
            }
        } else if (ownerJob != null && !ownerJob.isCompleted() && !ownerJob.isPaused()) {
            BotTask resumeBuild = new com.avery.avillager.actions.FillAction(config, adapter, this, ownerJob);
            if (config.isWalkBackToDeathLocation() && effectiveDeathLoc != null && effectiveDeathLoc.getWorld() != null) {
                oldBot.setTask(new com.avery.avillager.actions.ReturnAndResumeTask(this, effectiveDeathLoc, resumeBuild));
            } else {
                oldBot.setTask(resumeBuild);
            }
        }

        saveAll();
        return oldBot;
    }

    /**
     * 玩家重新上線時，為名下所有處於待重生狀態（{@code pendingRespawn}）的隨從重新召喚實體。
     */
    public void respawnPendingBots(Player owner) {
        if (owner == null || !owner.isOnline()) {
            return;
        }
        for (BotInstance bot : getBotsByOwner(owner.getUniqueId())) {
            if (!bot.isPendingRespawn()) {
                continue;
            }
            BotInstance respawned = respawnExistingBot(bot, owner, null, null);
            if (respawned != null) {
                owner.sendMessage(Component.text(
                        "你的聰明的村名 " + respawned.getShortLabel() + " 已在你附近重新召喚！",
                        NamedTextColor.GREEN
                ));
            }
        }
    }

    /**
     * 恢復隨從當前暫停的任務；僅在隨從無任務時，才回退載入擁有者保留中的建築專案。
     */
    public void resumeTaskOrBuild(Player actor, BotInstance bot) {
        if (bot == null) {
            return;
        }
        BotTask current = bot.getCurrentTask();
        if (current != null) {
            if (current instanceof com.avery.avillager.actions.FillAction fill) {
                BuildJob job = fill.getJob();
                if (!hasPausedWorkersForBuild(bot.getOwnerUuid(), job)) {
                    if (actor != null) {
                        actor.sendMessage(Component.text("目前任務已在進行中：" + bot.getStatusText(), NamedTextColor.YELLOW));
                    }
                    return;
                }
                int workerCount = resumeAllWorkersForBuild(bot.getOwnerUuid(), job);
                if (actor != null) {
                    actor.sendMessage(Component.text(
                            "已繼續建築「" + job.getLabel() + "」（進度：" + job.formatProgress()
                                    + "，共 " + workerCount + " 隻協作隨從）。",
                            NamedTextColor.GREEN
                    ));
                }
                return;
            }
            if (!bot.isPaused()) {
                if (actor != null) {
                    actor.sendMessage(Component.text("目前任務已在進行中：" + bot.getStatusText(), NamedTextColor.YELLOW));
                }
                return;
            }
            if (current instanceof com.avery.avillager.actions.MineAction mine) {
                mine.getJob().setPaused(false);
            }
            bot.setPaused(false);
            if (actor != null) {
                actor.sendMessage(Component.text("已繼續目前任務：" + bot.getStatusText(), NamedTextColor.GREEN));
            }
            return;
        }
        BuildJob job = getBuildJob(bot.getOwnerUuid());
        if (job != null && !job.isCompleted()) {
            bot.setTask(new com.avery.avillager.actions.FillAction(config, adapter, this, job));
            int workerCount = resumeAllWorkersForBuild(bot.getOwnerUuid(), job);
            if (actor != null) {
                actor.sendMessage(Component.text(
                        "已繼續建築「" + job.getLabel() + "」（進度：" + job.formatProgress()
                                + "，共 " + workerCount + " 隻協作隨從）。",
                        NamedTextColor.GREEN
                ));
            }
        } else if (actor != null) {
            actor.sendMessage(Component.text("目前沒有可繼續的任務或保留建築。", NamedTextColor.YELLOW));
        }
    }

    public boolean dismissBot(BotInstance bot) {
        return dismissBotWithReturn(bot, null).dismissed();
    }

    /**
     * 收回單隻隨從，並依背包模式清空與歸還物資給擁有者（背包已滿則掉落於地上）。
     * - INDEPENDENT：歸還該隨從獨立背包；若為最後一隻，一併歸還共用物資空間。
     * - SHARED：若為最後一隻，歸還共用背包池。
     * - PLAYER：不更動玩家本體背包。
     */
    public DismissResult dismissBotWithReturn(BotInstance bot, Location fallbackLoc) {
        if (bot == null) {
            return new DismissResult(false, new ReturnResult(0, 0));
        }
        UUID ownerUuid = bot.getOwnerUuid();
        InventoryMode mode = getEffectiveInventoryMode(ownerUuid);
        boolean isLastBot = (getBotsByOwner(ownerUuid).size() <= 1);
        Location dropFallback = fallbackLoc;
        if (dropFallback == null && bot.getEntity() != null) {
            dropFallback = bot.getEntity().getLocation();
        }

        // 先使已開啟的背包介面失效並關閉，防止關閉事件將舊畫面寫回
        invalidateAndCloseInventoryViews(ownerUuid, (isLastBot ? null : bot), null);

        int returned = 0;
        int dropped = 0;
        if (mode == InventoryMode.INDEPENDENT) {
            ReturnResult r = returnAndClearInventory(ownerUuid, dropFallback, bot.getInventoryContents());
            returned += r.returnedStacks();
            dropped += r.droppedStacks();
            bot.setInventoryContents(new ItemStack[config.getInventorySize()], config.getInventorySize());
            if (isLastBot) {
                ItemStack[] shared = sharedInventoriesByOwner.get(ownerUuid);
                if (shared != null) {
                    ReturnResult sr = returnAndClearInventory(ownerUuid, dropFallback, shared);
                    returned += sr.returnedStacks();
                    dropped += sr.droppedStacks();
                    sharedInventoriesByOwner.remove(ownerUuid);
                }
            }
        } else if (mode == InventoryMode.SHARED && isLastBot) {
            ItemStack[] shared = sharedInventoriesByOwner.get(ownerUuid);
            if (shared != null) {
                ReturnResult sr = returnAndClearInventory(ownerUuid, dropFallback, shared);
                returned += sr.returnedStacks();
                dropped += sr.droppedStacks();
                sharedInventoriesByOwner.remove(ownerUuid);
            }
        }

        bot.setPendingRespawn(false);
        bot.setTask(null);
        LivingEntity entity = bot.getEntity();
        if (entity != null) {
            entity.remove();
        }
        unregisterBot(bot);
        saveAll();
        return new DismissResult(true, new ReturnResult(returned, dropped));
    }

    /**
     * 收回指定擁有者名下所有隨從，並清空歸還全部獨立背包與共用物資空間（背包滿則掉落）。
     */
    public DismissAllResult dismissAllBots(UUID ownerUuid, Location fallbackLoc) {
        if (ownerUuid == null) {
            return new DismissAllResult(0, new ReturnResult(0, 0));
        }
        List<BotInstance> all = new ArrayList<>(getBotsByOwner(ownerUuid));
        invalidateAndCloseInventoryViews(ownerUuid, null, null);

        InventoryMode mode = getEffectiveInventoryMode(ownerUuid);
        int returned = 0;
        int dropped = 0;

        for (BotInstance b : all) {
            Location dropLoc = fallbackLoc != null ? fallbackLoc : (b.getEntity() != null ? b.getEntity().getLocation() : null);
            if (mode == InventoryMode.INDEPENDENT) {
                ReturnResult r = returnAndClearInventory(ownerUuid, dropLoc, b.getInventoryContents());
                returned += r.returnedStacks();
                dropped += r.droppedStacks();
                b.setInventoryContents(new ItemStack[config.getInventorySize()], config.getInventorySize());
            }
            b.setPendingRespawn(false);
            b.setTask(null);
            LivingEntity entity = b.getEntity();
            if (entity != null) {
                entity.remove();
            }
            unregisterBot(b);
        }

        if (mode == InventoryMode.SHARED || mode == InventoryMode.INDEPENDENT) {
            ItemStack[] shared = sharedInventoriesByOwner.get(ownerUuid);
            if (shared != null) {
                ReturnResult sr = returnAndClearInventory(ownerUuid, fallbackLoc, shared);
                returned += sr.returnedStacks();
                dropped += sr.droppedStacks();
                sharedInventoriesByOwner.remove(ownerUuid);
            }
        }

        saveAll();
        return new DismissAllResult(all.size(), new ReturnResult(returned, dropped));
    }

    private ReturnResult returnAndClearInventory(UUID ownerUuid, Location fallbackLoc, ItemStack[] items) {
        if (items == null) {
            return new ReturnResult(0, 0);
        }
        Player owner = Bukkit.getPlayer(ownerUuid);
        boolean ownerOnline = (owner != null && owner.isOnline());
        int returned = 0;
        int dropped = 0;
        for (int i = 0; i < items.length; i++) {
            ItemStack item = items[i];
            if (item == null || item.getType().isAir() || item.getAmount() <= 0) {
                continue;
            }
            ItemStack clone = item.clone();
            items[i] = null;
            if (ownerOnline) {
                Map<Integer, ItemStack> leftover = owner.getInventory().addItem(clone);
                if (leftover.isEmpty()) {
                    returned++;
                } else {
                    if (leftover.size() == 1 && leftover.values().iterator().next().getAmount() == clone.getAmount()) {
                        // 完全放不下
                    } else {
                        returned++;
                    }
                    Location dropLoc = owner.getLocation();
                    for (ItemStack rem : leftover.values()) {
                        if (rem != null && !rem.getType().isAir() && rem.getAmount() > 0) {
                            dropLoc.getWorld().dropItemNaturally(dropLoc, rem);
                            dropped++;
                        }
                    }
                }
            } else if (fallbackLoc != null && fallbackLoc.getWorld() != null) {
                fallbackLoc.getWorld().dropItemNaturally(fallbackLoc, clone);
                dropped++;
            }
        }
        return new ReturnResult(returned, dropped);
    }

    public void removeBotRecord(BotInstance bot) {
        if (bot == null) {
            return;
        }
        bot.setTask(null);
        unregisterBot(bot);
        saveAll();
    }

    public void updateBotMode(BotInstance bot, BotMode newMode, Player actor) {
        bot.setMode(newMode);
        updateVillagerDisplayName(bot);
        saveAll();
        actor.sendMessage(Component.text("已切換隨從 " + bot.getShortLabel() + " 模式為：" + newMode.getDisplayName(), NamedTextColor.GREEN));
    }

    public void markDirty() {
        this.dirty = true;
    }

    public void tickAll() {
        tickCounter++;
        boolean refreshVanillaState = (tickCounter % 20 == 0);
        boolean absorbDrops = (tickCounter % 5 == 0);
        for (BotInstance bot : new ArrayList<>(botsById.values())) {
            LivingEntity entity = bot.getEntity();
            if (entity != null) {
                if (entity instanceof Villager villager && villager.isSleeping()) {
                    villager.wakeup();
                }
                if (refreshVanillaState) {
                    adapter.clearVanillaGoals(entity);
                }
                if (absorbDrops) {
                    absorbNearbyDrops(bot, entity);
                }
            }
            bot.tick();
        }
        if (dirty && tickCounter % 100 == 0) {
            saveAll();
        }
    }

    /**
     * 丟物品到村民身邊時，自動吸進背包（跨組堆疊並同步開啟中的背包 GUI）。
     */
    private void absorbNearbyDrops(BotInstance bot, LivingEntity entity) {
        if (getEffectiveInventoryMode(bot.getOwnerUuid()) == InventoryMode.PLAYER) {
            Player owner = Bukkit.getPlayer(bot.getOwnerUuid());
            if (owner == null || !owner.isOnline()) {
                return;
            }
        }
        double radius = config.getDropAbsorbRadius();
        boolean changed = false;
        for (Entity nearby : entity.getNearbyEntities(radius, radius, radius)) {
            if (!(nearby instanceof Item item) || !item.isValid() || item.isDead()) {
                continue;
            }
            ItemStack stack = item.getItemStack();
            if (stack.getType().isAir() || stack.getAmount() <= 0) {
                continue;
            }
            if (!hasSpaceInBot(bot, stack)) {
                continue;
            }
            ItemStack leftover = addItemToBot(bot, stack);
            if (leftover == null || leftover.getAmount() <= 0) {
                item.remove();
                changed = true;
            } else if (leftover.getAmount() < stack.getAmount()) {
                item.setItemStack(leftover);
                changed = true;
            }
        }
        if (changed) {
            entity.getWorld().playSound(entity.getLocation(), Sound.ENTITY_ITEM_PICKUP, SoundCategory.NEUTRAL, 0.7f, 1.2f);
            markDirty();
        }
    }

    /**
     * 若有玩家正開著該隨從（或共用背包池）的背包介面，立即同步內容避免關閉時覆蓋掉剛剛吸收或消耗的物品。
     */
    public void syncOpenInventoryViews(BotInstance bot) {
        InventoryMode mode = getEffectiveInventoryMode(bot.getOwnerUuid());
        if (mode == InventoryMode.PLAYER) {
            return;
        }
        ItemStack[] live = getEffectiveInventory(bot);
        for (Player online : Bukkit.getOnlinePlayers()) {
            InventoryHolder holder = online.getOpenInventory().getTopInventory().getHolder();
            if (holder instanceof BotInventoryGui invGui && !invGui.isInvalidated() && invGui.getOpenedMode() == mode) {
                if (invGui.isShared()) {
                    continue;
                }
                boolean sameBot = invGui.getBot().getBotId().equals(bot.getBotId());
                if (sameBot) {
                    InventoryHelper.syncToOpenInventory(
                            online.getOpenInventory().getTopInventory(),
                            live,
                            invGui.getStorageSize()
                    );
                }
            }
        }
        if (mode == InventoryMode.SHARED) {
            syncOpenSharedInventoryViews(bot.getOwnerUuid());
        }
    }

    /**
     * 同步所有正開啟指定擁有者「共用背包池／共用物資空間」的 GUI 介面。
     */
    public void syncOpenSharedInventoryViews(UUID ownerUuid) {
        if (ownerUuid == null) {
            return;
        }
        ItemStack[] shared = getSharedInventory(ownerUuid);
        for (Player online : Bukkit.getOnlinePlayers()) {
            InventoryHolder holder = online.getOpenInventory().getTopInventory().getHolder();
            if (holder instanceof BotInventoryGui invGui
                    && !invGui.isInvalidated()
                    && invGui.isShared()
                    && invGui.getBot().getOwnerUuid().equals(ownerUuid)) {
                InventoryHelper.syncToOpenInventory(
                        online.getOpenInventory().getTopInventory(),
                        shared,
                        invGui.getStorageSize()
                );
            }
        }
    }

    /**
     * 將開啟指定擁有者（或特定隨從）背包 GUI 的介面標記為失效並關閉，避免關閉時將舊畫面寫回造成物品複製或覆蓋。
     */
    public void invalidateAndCloseInventoryViews(UUID ownerUuid, BotInstance targetBot, String notice) {
        if (ownerUuid == null) {
            return;
        }
        for (Player online : Bukkit.getOnlinePlayers()) {
            InventoryHolder holder = online.getOpenInventory().getTopInventory().getHolder();
            if (!(holder instanceof BotInventoryGui invGui)) {
                continue;
            }
            if (!invGui.getBot().getOwnerUuid().equals(ownerUuid)) {
                continue;
            }
            if (targetBot != null && !invGui.getBot().getBotId().equals(targetBot.getBotId()) && !invGui.isShared()) {
                continue;
            }
            invGui.invalidate();
            online.closeInventory();
            if (notice != null && !notice.isBlank()) {
                online.sendMessage(Component.text(notice, NamedTextColor.YELLOW));
            }
        }
    }

    public void pauseOwnerBots(UUID ownerUuid) {
        for (BotInstance bot : getBotsByOwner(ownerUuid)) {
            if (bot.getCurrentTask() != null) {
                bot.setPaused(true);
            }
        }
        saveAll();
    }

    public void notifyOwnerAttacked(UUID ownerUuid, UUID attackerUuid) {
        for (BotInstance bot : getBotsByOwner(ownerUuid)) {
            bot.recordThreat(attackerUuid, 15_000L);
        }
    }

    public void saveAll() {
        if (!dataFile.getParentFile().exists()) {
            dataFile.getParentFile().mkdirs();
        }
        YamlConfiguration yaml = new YamlConfiguration();
        for (BotInstance bot : botsById.values()) {
            String path = "bots." + bot.getBotId();
            yaml.set(path + ".owner", bot.getOwnerUuid().toString());
            yaml.set(path + ".number", bot.getBotNumber());
            if (bot.getNickname() != null) {
                yaml.set(path + ".nickname", bot.getNickname());
            }
            if (bot.getSkinName() != null) {
                yaml.set(path + ".skin-name", bot.getSkinName());
            }
            if (bot.getEntityUuid() != null) {
                yaml.set(path + ".entity", bot.getEntityUuid().toString());
            }
            if (bot.isPendingRespawn()) {
                yaml.set(path + ".pending-respawn", true);
            }
            yaml.set(path + ".mode", bot.getMode().name());
            yaml.set(path + ".inventory", Arrays.asList(bot.getInventoryContents()));
        }
        Set<UUID> allOwners = new HashSet<>();
        allOwners.addAll(sharedInventoriesByOwner.keySet());
        allOwners.addAll(inventoryModeByOwner.keySet());
        allOwners.addAll(selectedBotByOwner.keySet());
        allOwners.addAll(buildProjectsByOwner.keySet());
        allOwners.addAll(activeBuildProjectByOwner.keySet());
        allOwners.addAll(buildOriginByOwner.keySet());
        allOwners.addAll(buildScaffoldsByOwner.keySet());
        for (UUID ownerUuid : allOwners) {
            String path = "players." + ownerUuid;
            if (inventoryModeByOwner.containsKey(ownerUuid)) {
                yaml.set(path + ".inventory-mode", inventoryModeByOwner.get(ownerUuid).name());
            }
            if (selectedBotByOwner.containsKey(ownerUuid)) {
                yaml.set(path + ".selected-bot", selectedBotByOwner.get(ownerUuid).toString());
            }
            if (sharedInventoriesByOwner.containsKey(ownerUuid)) {
                yaml.set(path + ".shared-inventory", Arrays.asList(sharedInventoriesByOwner.get(ownerUuid)));
            }
            UUID activeProjectId = activeBuildProjectByOwner.get(ownerUuid);
            if (activeProjectId != null) {
                yaml.set(path + ".active-build-project", activeProjectId.toString());
            }
            List<BuildJob> projects = buildProjectsByOwner.get(ownerUuid);
            if (projects != null && !projects.isEmpty()) {
                for (BuildJob project : projects) {
                    if (project != null && project.getWorldUuid() != null) {
                        serializeBuildJob(yaml, path + ".build-projects." + project.getJobId(), project);
                    }
                }
            }
            List<com.avery.avillager.actions.VillagerMover.ScaffoldBlock> scaffolds = buildScaffoldsByOwner.get(ownerUuid);
            if (scaffolds != null && !scaffolds.isEmpty()) {
                List<String> serializedScaffolds = new ArrayList<>(scaffolds.size());
                for (com.avery.avillager.actions.VillagerMover.ScaffoldBlock s : scaffolds) {
                    String originalStr = (s.originalData() != null) ? s.originalData().getAsString() : "minecraft:air";
                    serializedScaffolds.add(
                            s.worldUuid() + "|" + s.x() + "|" + s.y() + "|" + s.z()
                                    + "|" + s.material().name()
                                    + "|" + s.consumedFromInventory()
                                    + "|" + originalStr
                    );
                }
                yaml.set(path + ".build-scaffolds", serializedScaffolds);
            }
            Location origin = buildOriginByOwner.get(ownerUuid);
            if (origin != null && origin.getWorld() != null) {
                yaml.set(path + ".build-origin.world", origin.getWorld().getUID().toString());
                yaml.set(path + ".build-origin.x", origin.getBlockX());
                yaml.set(path + ".build-origin.y", origin.getBlockY());
                yaml.set(path + ".build-origin.z", origin.getBlockZ());
            }
        }
        try {
            yaml.save(dataFile);
            this.dirty = false;
        } catch (IOException ex) {
            plugin.getLogger().warning("儲存隨從資料失敗：" + ex.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    public void loadAll() {
        botsById.clear();
        botsByOwner.clear();
        selectedBotByOwner.clear();
        sharedInventoriesByOwner.clear();
        inventoryModeByOwner.clear();
        buildProjectsByOwner.clear();
        activeBuildProjectByOwner.clear();
        buildOriginByOwner.clear();
        buildScaffoldsByOwner.clear();
        if (!dataFile.exists()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(dataFile);
        Map<UUID, List<ConfigurationSection>> legacyBotJobsByOwner = new HashMap<>();
        ConfigurationSection section = yaml.getConfigurationSection("bots");
        if (section != null) {
            List<BotInstance> missingNumberBots = new ArrayList<>();
            Map<UUID, Set<Integer>> usedNumbers = new HashMap<>();
            for (String key : section.getKeys(false)) {
                try {
                    UUID botId = UUID.fromString(key);
                    String ownerStr = section.getString(key + ".owner");
                    if (ownerStr == null) {
                        continue;
                    }
                    UUID ownerUuid = UUID.fromString(ownerStr);
                    boolean hasNumber = section.contains(key + ".number");
                    int number = hasNumber ? Math.max(1, section.getInt(key + ".number", 1)) : 0;
                    String nickname = section.getString(key + ".nickname", null);
                    String skinName = section.getString(key + ".skin-name", null);
                    String entityStr = section.getString(key + ".entity");
                    UUID entityUuid = (entityStr != null) ? UUID.fromString(entityStr) : null;
                    BotMode mode = BotMode.fromString(section.getString(key + ".mode", "SURVIVAL"));

                    BotInstance bot = new BotInstance(botId, ownerUuid, number, nickname, entityUuid, mode, config.getInventorySize());
                    bot.setSkinName(skinName);
                    if (section.getBoolean(key + ".pending-respawn", false)) {
                        bot.setPendingRespawn(true);
                        bot.setEntityUuid(null);
                    }
                    List<?> rawInv = section.getList(key + ".inventory");
                    if (rawInv != null) {
                        ItemStack[] items = new ItemStack[config.getInventorySize()];
                        for (int i = 0; i < Math.min(rawInv.size(), items.length); i++) {
                            Object obj = rawInv.get(i);
                            if (obj instanceof ItemStack stack) {
                                items[i] = stack;
                            }
                        }
                        bot.setInventoryContents(items, config.getInventorySize());
                    }
                    // 暫存舊版 bots.<id>.build-job，待載入 players.<owner>.build-projects 後再決定是否進行一次性遷移
                    ConfigurationSection jobSec = section.getConfigurationSection(key + ".build-job");
                    if (jobSec != null) {
                        legacyBotJobsByOwner.computeIfAbsent(ownerUuid, k -> new ArrayList<>()).add(jobSec);
                    }
                    registerBot(bot);
                    if (hasNumber && usedNumbers.computeIfAbsent(ownerUuid, k -> new HashSet<>()).add(number)) {
                        // 已使用明確編號且未重複
                    } else {
                        missingNumberBots.add(bot);
                    }
                } catch (IllegalArgumentException ex) {
                    plugin.getLogger().warning("跳過無效的隨從紀錄：" + key);
                }
            }
            for (BotInstance bot : missingNumberBots) {
                Set<Integer> used = usedNumbers.computeIfAbsent(bot.getOwnerUuid(), k -> new HashSet<>());
                int candidate = 1;
                while (used.contains(candidate)) {
                    candidate++;
                }
                used.add(candidate);
                bot.setBotNumber(candidate);
            }
        }
        ConfigurationSection playersSection = yaml.getConfigurationSection("players");
        if (playersSection != null) {
            for (String key : playersSection.getKeys(false)) {
                try {
                    UUID ownerUuid = UUID.fromString(key);
                    String modeStr = playersSection.getString(key + ".inventory-mode");
                    if (modeStr != null) {
                        inventoryModeByOwner.put(ownerUuid, InventoryMode.fromString(modeStr));
                    }
                    String selectedStr = playersSection.getString(key + ".selected-bot");
                    if (selectedStr != null) {
                        selectedBotByOwner.put(ownerUuid, UUID.fromString(selectedStr));
                    }
                    List<?> rawShared = playersSection.getList(key + ".shared-inventory");
                    if (rawShared != null) {
                        ItemStack[] items = new ItemStack[config.getInventorySize()];
                        for (int i = 0; i < Math.min(rawShared.size(), items.length); i++) {
                            Object obj = rawShared.get(i);
                            if (obj instanceof ItemStack stack) {
                                items[i] = stack;
                            }
                        }
                        sharedInventoriesByOwner.put(ownerUuid, items);
                    }
                    ConfigurationSection projectsSec = playersSection.getConfigurationSection(key + ".build-projects");
                    if (projectsSec != null) {
                        for (String projKey : projectsSec.getKeys(false)) {
                            ConfigurationSection projSec = projectsSec.getConfigurationSection(projKey);
                            if (projSec == null) continue;
                            UUID parsedId = null;
                            try {
                                parsedId = UUID.fromString(projKey);
                            } catch (IllegalArgumentException ignored) {
                            }
                            BuildJob restored = deserializeBuildJob(projSec, parsedId);
                            if (restored != null) {
                                addBuildProject(ownerUuid, restored, false);
                            }
                        }
                    }
                    // 相容遷移舊版單一 build-job（僅在玩家尚無任何專案時遷移）
                    if (getBuildProjects(ownerUuid).isEmpty()) {
                        ConfigurationSection ownerJobSec = playersSection.getConfigurationSection(key + ".build-job");
                        if (ownerJobSec != null) {
                            BuildJob restored = deserializeBuildJob(ownerJobSec, null);
                            if (restored != null) {
                                addBuildProject(ownerUuid, restored, false);
                            }
                        }
                    }
                    String activeProjStr = playersSection.getString(key + ".active-build-project");
                    if (activeProjStr != null) {
                        try {
                            UUID activeProjId = UUID.fromString(activeProjStr);
                            if (getBuildProjectById(ownerUuid, activeProjId) != null) {
                                activeBuildProjectByOwner.put(ownerUuid, activeProjId);
                            }
                        } catch (IllegalArgumentException ignored) {
                        }
                    }
                    BuildJob activeJob = getBuildJob(ownerUuid);
                    if (activeJob != null) {
                        for (BotInstance b : getBotsByOwner(ownerUuid)) {
                            b.setBuildJob(activeJob);
                        }
                    }
                    ConfigurationSection originSec = playersSection.getConfigurationSection(key + ".build-origin");
                    if (originSec != null) {
                        String originWorldStr = originSec.getString("world");
                        if (originWorldStr != null) {
                            org.bukkit.World originWorld = Bukkit.getWorld(UUID.fromString(originWorldStr));
                            if (originWorld != null) {
                                buildOriginByOwner.put(ownerUuid, new Location(
                                        originWorld,
                                        originSec.getInt("x"),
                                        originSec.getInt("y"),
                                        originSec.getInt("z")
                                ));
                            }
                        }
                    }
                    List<String> rawScaffolds = playersSection.getStringList(key + ".build-scaffolds");
                    if (!rawScaffolds.isEmpty()) {
                        List<com.avery.avillager.actions.VillagerMover.ScaffoldBlock> restoredScaffolds =
                                new ArrayList<>(rawScaffolds.size());
                        for (String entry : rawScaffolds) {
                            com.avery.avillager.actions.VillagerMover.ScaffoldBlock sb = deserializeScaffold(entry);
                            if (sb != null) {
                                restoredScaffolds.add(sb);
                            }
                        }
                        if (!restoredScaffolds.isEmpty()) {
                            buildScaffoldsByOwner.put(ownerUuid, restoredScaffolds);
                        }
                    }
                } catch (IllegalArgumentException ex) {
                    plugin.getLogger().warning("跳過無效的玩家背包紀錄：" + key);
                }
            }
        }
        // 若遇舊版存檔且 players.<owner>.build-projects 沒有任何專案時，才從 bots.<id>.build-job 做一次性遷移
        for (Map.Entry<UUID, List<ConfigurationSection>> entry : legacyBotJobsByOwner.entrySet()) {
            UUID ownerUuid = entry.getKey();
            if (!getBuildProjects(ownerUuid).isEmpty()) {
                continue;
            }
            for (ConfigurationSection jobSec : entry.getValue()) {
                BuildJob restored = deserializeBuildJob(jobSec, null);
                if (restored != null) {
                    addBuildProject(ownerUuid, restored, !activeBuildProjectByOwner.containsKey(ownerUuid));
                    for (BotInstance b : getBotsByOwner(ownerUuid)) {
                        b.setBuildJob(restored);
                    }
                    break;
                }
            }
        }
        plugin.getLogger().info("已載入 " + botsById.size() + " 筆隨從資料。");
    }

    private BuildJob deserializeBuildJob(ConfigurationSection jobSec, UUID forcedId) {
        String worldStr = jobSec.getString("world");
        if (worldStr == null) {
            return null;
        }
        UUID worldUuid = UUID.fromString(worldStr);
        String label = jobSec.getString("label", "建築藍圖");
        long createdAt = jobSec.getLong("created-at", System.currentTimeMillis());
        List<String> rawPlan = jobSec.getStringList("plan");
        if (rawPlan.isEmpty()) {
            return null;
        }
        List<com.avery.avillager.actions.HouseBlueprint.PlannedBlock> plan = new ArrayList<>(rawPlan.size());
        for (String entry : rawPlan) {
            String[] parts = entry.split(",");
            if (parts.length != 4) {
                continue;
            }
            Material mat = Material.matchMaterial(parts[3]);
            if (mat == null) {
                continue;
            }
            plan.add(new com.avery.avillager.actions.HouseBlueprint.PlannedBlock(
                    Integer.parseInt(parts[0]),
                    Integer.parseInt(parts[1]),
                    Integer.parseInt(parts[2]),
                    mat
            ));
        }
        if (plan.isEmpty()) {
            return null;
        }
        BuildJob job = new BuildJob(forcedId, worldUuid, plan, label, createdAt);
        if (jobSec.contains("origin.x") && jobSec.contains("origin.y") && jobSec.contains("origin.z")) {
            job.setFixedOrigin(jobSec.getInt("origin.x"), jobSec.getInt("origin.y"), jobSec.getInt("origin.z"));
        }
        job.setIndex(jobSec.getInt("index", 0));
        job.setPlacedCount(jobSec.getInt("placed-count", 0));
        job.restoreResolvedIndices(jobSec.getIntegerList("resolved-indices"));
        boolean completed = jobSec.getBoolean("completed", false);
        if (completed) {
            job.markCompleted();
            job.setCompletionNotified(true);
        } else {
            job.setPaused(jobSec.getBoolean("paused", true));
        }
        // 已完成的專案同樣保留，直到使用者手動移除
        return job;
    }

    private void serializeBuildJob(YamlConfiguration yaml, String jobPath, BuildJob job) {
        yaml.set(jobPath + ".label", job.getLabel());
        yaml.set(jobPath + ".world", job.getWorldUuid().toString());
        yaml.set(jobPath + ".created-at", job.getCreatedAtMillis());
        if (job.hasOrigin()) {
            yaml.set(jobPath + ".origin.x", job.getOriginX());
            yaml.set(jobPath + ".origin.y", job.getOriginY());
            yaml.set(jobPath + ".origin.z", job.getOriginZ());
        }
        yaml.set(jobPath + ".index", job.getIndex());
        yaml.set(jobPath + ".placed-count", job.getPlacedCount());
        yaml.set(jobPath + ".paused", job.isPaused());
        yaml.set(jobPath + ".completed", job.isCompleted());
        List<Integer> resolvedAfterCursor = job.getResolvedIndicesAfterCursor();
        if (!resolvedAfterCursor.isEmpty()) {
            yaml.set(jobPath + ".resolved-indices", resolvedAfterCursor);
        }
        List<String> serializedPlan = new ArrayList<>(job.getPlan().size());
        for (com.avery.avillager.actions.HouseBlueprint.PlannedBlock block : job.getPlan()) {
            serializedPlan.add(block.x() + "," + block.y() + "," + block.z() + "," + block.material().name());
        }
        yaml.set(jobPath + ".plan", serializedPlan);
    }

    private com.avery.avillager.actions.VillagerMover.ScaffoldBlock deserializeScaffold(String entry) {
        if (entry == null || entry.isBlank()) {
            return null;
        }
        String[] parts = entry.split("\\|", 7);
        if (parts.length < 6) {
            return null;
        }
        try {
            UUID worldUuid = UUID.fromString(parts[0]);
            int x = Integer.parseInt(parts[1]);
            int y = Integer.parseInt(parts[2]);
            int z = Integer.parseInt(parts[3]);
            Material mat = Material.matchMaterial(parts[4]);
            if (mat == null) {
                return null;
            }
            boolean consumed = Boolean.parseBoolean(parts[5]);
            org.bukkit.block.data.BlockData originalData = null;
            if (parts.length >= 7 && !parts[6].isBlank()) {
                try {
                    originalData = Bukkit.createBlockData(parts[6]);
                } catch (IllegalArgumentException ignored) {
                    originalData = null;
                }
            }
            return new com.avery.avillager.actions.VillagerMover.ScaffoldBlock(
                    worldUuid, x, y, z, mat, originalData, consumed
            );
        } catch (IllegalArgumentException ex) {
            plugin.getLogger().warning("跳過無效的墊腳方塊紀錄：" + entry);
            return null;
        }
    }

    private void registerBot(BotInstance bot) {
        botsById.put(bot.getBotId(), bot);
        List<UUID> list = botsByOwner.computeIfAbsent(bot.getOwnerUuid(), k -> new ArrayList<>());
        if (!list.contains(bot.getBotId())) {
            list.add(bot.getBotId());
        }
    }

    private void unregisterBot(BotInstance bot) {
        peerInventoryService.releaseAllByBorrower(bot.getBotId());
        peerInventoryService.releaseAllForOwner(bot.getBotId());
        botsById.remove(bot.getBotId());
        UUID selected = selectedBotByOwner.get(bot.getOwnerUuid());
        if (bot.getBotId().equals(selected)) {
            selectedBotByOwner.remove(bot.getOwnerUuid());
        }
        List<UUID> list = botsByOwner.get(bot.getOwnerUuid());
        if (list != null) {
            list.remove(bot.getBotId());
            if (list.isEmpty()) {
                botsByOwner.remove(bot.getOwnerUuid());
            }
        }
    }
}
