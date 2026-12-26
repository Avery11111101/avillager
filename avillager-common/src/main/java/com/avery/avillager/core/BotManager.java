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
    private final Map<UUID, BuildJob> buildJobByOwner = new HashMap<>();
    private final Map<UUID, Location> buildOriginByOwner = new HashMap<>();
    private final Map<UUID, List<com.avery.avillager.actions.VillagerMover.ScaffoldBlock>> buildScaffoldsByOwner = new HashMap<>();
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
        inventoryModeByOwner.put(ownerUuid, mode);
        saveAll();
    }

    public ItemStack[] getSharedInventory(UUID ownerUuid) {
        return sharedInventoriesByOwner.computeIfAbsent(ownerUuid, k -> new ItemStack[config.getInventorySize()]);
    }

    /**
     * 取得擁有者名下持久保留的建築工作（即使隨從死亡或收回也不會遺失）。
     */
    public BuildJob getBuildJob(UUID ownerUuid) {
        if (ownerUuid == null) {
            return null;
        }
        BuildJob job = buildJobByOwner.get(ownerUuid);
        if (job != null && job.isCompleted()) {
            buildJobByOwner.remove(ownerUuid);
            return null;
        }
        return job;
    }

    public void setBuildJob(UUID ownerUuid, BuildJob job) {
        if (ownerUuid == null) {
            return;
        }
        if (job == null || job.isCompleted()) {
            buildJobByOwner.remove(ownerUuid);
        } else {
            buildJobByOwner.put(ownerUuid, job);
        }
        for (BotInstance b : getBotsByOwner(ownerUuid)) {
            b.setBuildJob(job);
        }
        markDirty();
    }

    public void clearBuildJob(UUID ownerUuid) {
        if (ownerUuid == null) {
            return;
        }
        BuildJob existing = buildJobByOwner.remove(ownerUuid);
        for (BotInstance b : getBotsByOwner(ownerUuid)) {
            if (b.getCurrentTask() instanceof com.avery.avillager.actions.FillAction) {
                b.setTask(null);
            }
            b.setBuildJob(null);
        }
        cleanupPersistedBuildScaffolds(ownerUuid, Bukkit.getPlayer(ownerUuid), existing);
        if (existing != null) {
            existing.markCompleted();
        }
        saveAll();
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
        if (owner == null || job == null || job.isCompleted()) {
            return 0;
        }
        int joined = 0;
        for (BotInstance b : getBotsByOwner(owner.getUniqueId())) {
            if (b.getCurrentTask() instanceof com.avery.avillager.actions.FillAction fill
                    && fill.getJob() == job) {
                if (b.isPaused()) {
                    b.setPaused(false);
                }
                continue;
            }
            b.setTask(new com.avery.avillager.actions.FillAction(config, adapter, this, job));
            joined++;
        }
        job.setPaused(false);
        saveAll();
        return joined;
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
        InventoryMode mode = getEffectiveInventoryMode(bot.getOwnerUuid());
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
                    owner.getInventory().setStorageContents(contents);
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
        ItemStack[] inv = getEffectiveInventory(bot);
        boolean ok = InventoryHelper.consumeOne(inv, material);
        if (ok) {
            commitEffectiveInventory(bot, inv);
        }
        return ok;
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

        oldBot.setEntityUuid(spawned.getUniqueId());
        BuildJob ownerJob = getBuildJob(oldBot.getOwnerUuid());
        if (ownerJob != null) {
            oldBot.setBuildJob(ownerJob);
        }
        registerBot(oldBot);
        selectedBotByOwner.putIfAbsent(oldBot.getOwnerUuid(), oldBot.getBotId());

        if (previousTask != null) {
            if (config.isWalkBackToDeathLocation() && deathLoc != null && deathLoc.getWorld() != null) {
                oldBot.setTask(new com.avery.avillager.actions.ReturnAndResumeTask(this, deathLoc, previousTask));
            } else {
                oldBot.setTask(previousTask);
            }
        } else if (ownerJob != null && !ownerJob.isCompleted() && !ownerJob.isPaused()) {
            BotTask resumeBuild = new com.avery.avillager.actions.FillAction(config, adapter, this, ownerJob);
            if (config.isWalkBackToDeathLocation() && deathLoc != null && deathLoc.getWorld() != null) {
                oldBot.setTask(new com.avery.avillager.actions.ReturnAndResumeTask(this, deathLoc, resumeBuild));
            } else {
                oldBot.setTask(resumeBuild);
            }
        }

        saveAll();
        return oldBot;
    }

    public boolean dismissBot(BotInstance bot) {
        if (bot == null) {
            return false;
        }
        bot.setTask(null);
        LivingEntity entity = bot.getEntity();
        if (entity != null) {
            entity.remove();
        }
        unregisterBot(bot);
        saveAll();
        return true;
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
            if (holder instanceof BotInventoryGui invGui) {
                boolean sameBot = invGui.getBot().getBotId().equals(bot.getBotId());
                boolean sameSharedPool = (mode == InventoryMode.SHARED)
                        && invGui.isShared()
                        && invGui.getBot().getOwnerUuid().equals(bot.getOwnerUuid());
                if (sameBot || sameSharedPool) {
                    InventoryHelper.syncToOpenInventory(online.getOpenInventory().getTopInventory(), live);
                }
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
            yaml.set(path + ".mode", bot.getMode().name());
            yaml.set(path + ".inventory", Arrays.asList(bot.getInventoryContents()));
            BuildJob job = bot.getBuildJob();
            if (job != null && !job.isCompleted() && job.getWorldUuid() != null) {
                serializeBuildJob(yaml, path + ".build-job", job);
            }
        }
        Set<UUID> allOwners = new HashSet<>();
        allOwners.addAll(sharedInventoriesByOwner.keySet());
        allOwners.addAll(inventoryModeByOwner.keySet());
        allOwners.addAll(selectedBotByOwner.keySet());
        allOwners.addAll(buildJobByOwner.keySet());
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
            BuildJob ownerJob = getBuildJob(ownerUuid);
            if (ownerJob != null && ownerJob.getWorldUuid() != null) {
                serializeBuildJob(yaml, path + ".build-job", ownerJob);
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
        buildJobByOwner.clear();
        buildOriginByOwner.clear();
        buildScaffoldsByOwner.clear();
        if (!dataFile.exists()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(dataFile);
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
                    ConfigurationSection jobSec = section.getConfigurationSection(key + ".build-job");
                    if (jobSec != null) {
                        BuildJob restored = deserializeBuildJob(jobSec);
                        if (restored != null) {
                            bot.setBuildJob(restored);
                            buildJobByOwner.putIfAbsent(ownerUuid, restored);
                        }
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
                    ConfigurationSection ownerJobSec = playersSection.getConfigurationSection(key + ".build-job");
                    if (ownerJobSec != null) {
                        BuildJob restored = deserializeBuildJob(ownerJobSec);
                        if (restored != null) {
                            buildJobByOwner.put(ownerUuid, restored);
                            for (BotInstance b : getBotsByOwner(ownerUuid)) {
                                b.setBuildJob(restored);
                            }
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
        plugin.getLogger().info("已載入 " + botsById.size() + " 筆隨從資料。");
    }

    private BuildJob deserializeBuildJob(ConfigurationSection jobSec) {
        String worldStr = jobSec.getString("world");
        if (worldStr == null) {
            return null;
        }
        UUID worldUuid = UUID.fromString(worldStr);
        String label = jobSec.getString("label", "建築藍圖");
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
        BuildJob job = new BuildJob(worldUuid, plan, label);
        job.setIndex(jobSec.getInt("index", 0));
        job.setPlacedCount(jobSec.getInt("placed-count", 0));
        job.restoreResolvedIndices(jobSec.getIntegerList("resolved-indices"));
        job.setPaused(jobSec.getBoolean("paused", true));
        return job.isCompleted() ? null : job;
    }

    private void serializeBuildJob(YamlConfiguration yaml, String jobPath, BuildJob job) {
        yaml.set(jobPath + ".label", job.getLabel());
        yaml.set(jobPath + ".world", job.getWorldUuid().toString());
        yaml.set(jobPath + ".index", job.getIndex());
        yaml.set(jobPath + ".placed-count", job.getPlacedCount());
        yaml.set(jobPath + ".paused", job.isPaused());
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
        botsByOwner.computeIfAbsent(bot.getOwnerUuid(), k -> new ArrayList<>()).add(bot.getBotId());
    }

    private void unregisterBot(BotInstance bot) {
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
