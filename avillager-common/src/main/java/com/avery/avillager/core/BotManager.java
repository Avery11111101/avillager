package com.avery.avillager.core;

import com.avery.avillager.api.BotMode;
import com.avery.avillager.api.VersionAdapter;
import com.avery.avillager.compat.CoreProtectBridge;
import com.avery.avillager.compat.RegionProtectionBridge;
import com.avery.avillager.gui.BotInventoryGui;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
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
    private int tickCounter = 0;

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
        List<BotInstance> list = getBotsByOwner(ownerUuid);
        return list.isEmpty() ? null : list.get(0);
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
        Villager villager = spawnLoc.getWorld().spawn(spawnLoc, Villager.class, v -> {
            adapter.setupBotEntity(
                    v,
                    botId,
                    owner.getUniqueId(),
                    config.isInvulnerable(),
                    effectiveMode,
                    botIdKey,
                    ownerKey
            );
            String label = owner.getName() + " 的聰明村民"
                    + (effectiveMode == BotMode.CREATIVE ? " [創造]" : "");
            v.customName(Component.text(label, NamedTextColor.GOLD));
            v.setCustomNameVisible(true);
        });

        BotInstance bot = new BotInstance(botId, owner.getUniqueId(), villager.getUniqueId(), effectiveMode, config.getInventorySize());
        registerBot(bot);
        saveAll();
        return bot;
    }

    public boolean dismissBot(BotInstance bot) {
        if (bot == null) {
            return false;
        }
        bot.setTask(null);
        Villager villager = bot.getEntity();
        if (villager != null) {
            villager.remove();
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
        Villager villager = bot.getEntity();
        if (villager != null) {
            String ownerName = Optional.ofNullable(Bukkit.getOfflinePlayer(bot.getOwnerUuid()).getName()).orElse("玩家");
            String label = ownerName + " 的聰明村民"
                    + (newMode == BotMode.CREATIVE ? " [創造]" : "");
            villager.customName(Component.text(label, NamedTextColor.GOLD));
            villager.setCustomNameVisible(true);
        }
        saveAll();
        actor.sendMessage(Component.text("已切換隨從模式為：" + newMode.getDisplayName(), NamedTextColor.GREEN));
    }

    public void tickAll() {
        tickCounter++;
        boolean refreshVanillaState = (tickCounter % 20 == 0);
        boolean absorbDrops = (tickCounter % 5 == 0);
        for (BotInstance bot : botsById.values()) {
            Villager villager = bot.getEntity();
            if (villager != null) {
                if (villager.isSleeping()) {
                    villager.wakeup();
                }
                if (refreshVanillaState) {
                    adapter.clearVanillaGoals(villager);
                }
                if (absorbDrops) {
                    absorbNearbyDrops(bot, villager);
                }
            }
            bot.tick();
        }
    }

    /**
     * 丟物品到村民身邊時，自動吸進 27 格背包（跨組堆疊並同步開啟中的背包 GUI）。
     */
    private void absorbNearbyDrops(BotInstance bot, Villager villager) {
        double radius = config.getDropAbsorbRadius();
        boolean changed = false;
        for (Entity entity : villager.getNearbyEntities(radius, radius, radius)) {
            if (!(entity instanceof Item item) || !item.isValid() || item.isDead()) {
                continue;
            }
            ItemStack stack = item.getItemStack();
            if (stack.getType().isAir() || stack.getAmount() <= 0) {
                continue;
            }
            if (!InventoryHelper.hasSpaceFor(bot.getInventoryContents(), stack)) {
                continue;
            }
            ItemStack leftover = InventoryHelper.addItem(bot.getInventoryContents(), stack);
            if (leftover == null || leftover.getAmount() <= 0) {
                item.remove();
                changed = true;
            } else if (leftover.getAmount() < stack.getAmount()) {
                item.setItemStack(leftover);
                changed = true;
            }
        }
        if (changed) {
            villager.getWorld().playSound(villager.getLocation(), Sound.ENTITY_ITEM_PICKUP, SoundCategory.NEUTRAL, 0.7f, 1.2f);
            syncOpenInventoryViews(bot);
            saveAll();
        }
    }

    /**
     * 若有玩家正開著該隨從的背包介面，立即同步內容避免關閉時覆蓋掉剛剛吸收或消耗的物品。
     */
    public void syncOpenInventoryViews(BotInstance bot) {
        for (Player online : Bukkit.getOnlinePlayers()) {
            InventoryHolder holder = online.getOpenInventory().getTopInventory().getHolder();
            if (holder instanceof BotInventoryGui invGui && invGui.getBot().getBotId().equals(bot.getBotId())) {
                InventoryHelper.syncToOpenInventory(online.getOpenInventory().getTopInventory(), bot.getInventoryContents());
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
            if (bot.getEntityUuid() != null) {
                yaml.set(path + ".entity", bot.getEntityUuid().toString());
            }
            yaml.set(path + ".mode", bot.getMode().name());
            yaml.set(path + ".inventory", Arrays.asList(bot.getInventoryContents()));
        }
        try {
            yaml.save(dataFile);
        } catch (IOException ex) {
            plugin.getLogger().warning("儲存隨從資料失敗：" + ex.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    public void loadAll() {
        botsById.clear();
        botsByOwner.clear();
        if (!dataFile.exists()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(dataFile);
        ConfigurationSection section = yaml.getConfigurationSection("bots");
        if (section == null) {
            return;
        }
        for (String key : section.getKeys(false)) {
            try {
                UUID botId = UUID.fromString(key);
                String ownerStr = section.getString(key + ".owner");
                if (ownerStr == null) {
                    continue;
                }
                UUID ownerUuid = UUID.fromString(ownerStr);
                String entityStr = section.getString(key + ".entity");
                UUID entityUuid = (entityStr != null) ? UUID.fromString(entityStr) : null;
                BotMode mode = BotMode.fromString(section.getString(key + ".mode", "SURVIVAL"));

                BotInstance bot = new BotInstance(botId, ownerUuid, entityUuid, mode, config.getInventorySize());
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
                registerBot(bot);
            } catch (IllegalArgumentException ex) {
                plugin.getLogger().warning("跳過無效的隨從紀錄：" + key);
            }
        }
        plugin.getLogger().info("已載入 " + botsById.size() + " 筆隨從資料。");
    }

    private void registerBot(BotInstance bot) {
        botsById.put(bot.getBotId(), bot);
        botsByOwner.computeIfAbsent(bot.getOwnerUuid(), k -> new ArrayList<>()).add(bot.getBotId());
    }

    private void unregisterBot(BotInstance bot) {
        botsById.remove(bot.getBotId());
        List<UUID> list = botsByOwner.get(bot.getOwnerUuid());
        if (list != null) {
            list.remove(bot.getBotId());
            if (list.isEmpty()) {
                botsByOwner.remove(bot.getOwnerUuid());
            }
        }
    }
}
