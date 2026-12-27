package com.avery.avillager.core;

import com.avery.avillager.api.BotMode;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.ItemStack;

import java.util.UUID;

/**
 * 單一村民隨從的執行期狀態與持久化資料模型。
 */
public class BotInstance {

    private final UUID botId;
    private final UUID ownerUuid;
    private int botNumber;
    private String nickname;
    private String skinName;
    private UUID entityUuid;
    private BotMode mode;
    private ItemStack[] inventoryContents;
    private Location pos1;
    private Location pos2;
    private BotTask currentTask;
    private BuildJob buildJob;
    private boolean paused;
    private boolean pausedByChunkUnload;
    private boolean pendingRespawn;
    private Location pendingRespawnDeathLoc;
    private BotTask pendingRespawnTask;

    /** 近期攻擊擁有者的威脅實體 UUID 與過期時間戳（毫秒） */
    private UUID threatTargetUuid;
    private long threatExpireAtMillis;

    public BotInstance(UUID botId, UUID ownerUuid, UUID entityUuid, BotMode mode, int inventorySize) {
        this(botId, ownerUuid, 1, null, entityUuid, mode, inventorySize);
    }

    public BotInstance(UUID botId, UUID ownerUuid, int botNumber, String nickname,
                       UUID entityUuid, BotMode mode, int inventorySize) {
        this.botId = botId;
        this.ownerUuid = ownerUuid;
        this.botNumber = Math.max(1, botNumber);
        this.nickname = (nickname == null || nickname.isBlank()) ? null : nickname.trim();
        this.entityUuid = entityUuid;
        this.mode = (mode == null) ? BotMode.SURVIVAL : mode;
        this.inventoryContents = new ItemStack[inventorySize];
        this.paused = false;
    }

    public UUID getBotId() { return botId; }
    public UUID getOwnerUuid() { return ownerUuid; }
    public int getBotNumber() { return botNumber; }
    public void setBotNumber(int botNumber) { this.botNumber = Math.max(1, botNumber); }
    public String getNickname() { return nickname; }
    public void setNickname(String nickname) {
        this.nickname = (nickname == null || nickname.isBlank()) ? null : nickname.trim();
    }

    public String getSkinName() { return skinName; }
    public void setSkinName(String skinName) {
        this.skinName = (skinName == null || skinName.isBlank()) ? null : skinName.trim();
    }

    public String getShortLabel() {
        return (nickname != null) ? ("#" + botNumber + " " + nickname) : ("#" + botNumber);
    }

    public String formatDisplayLabel(String ownerName) {
        String base = ownerName + " #" + botNumber;
        if (nickname != null) {
            base += " (" + nickname + ")";
        }
        if (mode == BotMode.CREATIVE) {
            base += " [創造]";
        }
        return base;
    }

    public UUID getEntityUuid() { return entityUuid; }
    public void setEntityUuid(UUID entityUuid) { this.entityUuid = entityUuid; }

    public BotMode getMode() { return mode; }
    public void setMode(BotMode mode) { this.mode = (mode == null) ? BotMode.SURVIVAL : mode; }

    public ItemStack[] getInventoryContents() { return inventoryContents; }
    public void setInventoryContents(ItemStack[] contents, int expectedSize) {
        ItemStack[] normalized = new ItemStack[expectedSize];
        if (contents != null) {
            System.arraycopy(contents, 0, normalized, 0, Math.min(contents.length, expectedSize));
        }
        this.inventoryContents = normalized;
    }

    public Location getPos1() { return pos1; }
    public void setPos1(Location pos1) { this.pos1 = pos1; }
    public Location getPos2() { return pos2; }
    public void setPos2(Location pos2) { this.pos2 = pos2; }
    public BlockRegion getRegion() { return BlockRegion.fromLocations(pos1, pos2); }

    public BotTask getCurrentTask() { return currentTask; }
    public BuildJob getBuildJob() { return buildJob; }
    public void setBuildJob(BuildJob buildJob) { this.buildJob = buildJob; }
    public boolean isPaused() { return paused; }
    public void setPaused(boolean paused) {
        this.paused = paused;
        if (!paused) {
            this.pausedByChunkUnload = false;
        }
    }

    public boolean isPausedByChunkUnload() { return pausedByChunkUnload; }
    public void setPausedByChunkUnload(boolean pausedByChunkUnload) {
        this.pausedByChunkUnload = pausedByChunkUnload;
        if (pausedByChunkUnload) {
            this.paused = true;
        }
    }

    public boolean isPendingRespawn() { return pendingRespawn; }
    public void setPendingRespawn(boolean pendingRespawn) {
        this.pendingRespawn = pendingRespawn;
        if (!pendingRespawn) {
            this.pendingRespawnDeathLoc = null;
            this.pendingRespawnTask = null;
        }
    }

    public Location getPendingRespawnDeathLoc() {
        return pendingRespawnDeathLoc == null ? null : pendingRespawnDeathLoc.clone();
    }

    public void setPendingRespawnDeathLoc(Location pendingRespawnDeathLoc) {
        this.pendingRespawnDeathLoc = (pendingRespawnDeathLoc == null) ? null : pendingRespawnDeathLoc.clone();
    }

    public BotTask getPendingRespawnTask() { return pendingRespawnTask; }
    public void setPendingRespawnTask(BotTask pendingRespawnTask) { this.pendingRespawnTask = pendingRespawnTask; }

    public void setTask(BotTask newTask) {
        if (this.currentTask != null) {
            this.currentTask.stop(this);
        }
        this.currentTask = newTask;
        this.paused = false;
        this.pausedByChunkUnload = false;
        if (this.currentTask != null) {
            this.currentTask.start(this);
        }
    }

    public void tick() {
        if (!paused && currentTask != null) {
            currentTask.tick(this);
        }
    }

    public String getStatusText() {
        if (pendingRespawn) {
            return "等待重生中";
        }
        if (paused) {
            return "已暫停";
        }
        return (currentTask == null) ? "待命中" : currentTask.getStatusText();
    }

    public LivingEntity getEntity() {
        if (entityUuid == null) {
            return null;
        }
        Entity entity = Bukkit.getEntity(entityUuid);
        return (entity instanceof LivingEntity living && living.isValid()) ? living : null;
    }

    public void recordThreat(UUID attackerUuid, long durationMillis) {
        if (attackerUuid == null || attackerUuid.equals(ownerUuid)) {
            return;
        }
        this.threatTargetUuid = attackerUuid;
        this.threatExpireAtMillis = System.currentTimeMillis() + durationMillis;
    }

    public UUID getActiveThreatUuid() {
        if (threatTargetUuid == null || System.currentTimeMillis() > threatExpireAtMillis) {
            threatTargetUuid = null;
            return null;
        }
        return threatTargetUuid;
    }

    public void clearThreat() {
        this.threatTargetUuid = null;
        this.threatExpireAtMillis = 0L;
    }
}
