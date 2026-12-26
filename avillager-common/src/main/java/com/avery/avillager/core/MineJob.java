package com.avery.avillager.core;

import org.bukkit.Material;
import org.jetbrains.annotations.Nullable;

import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 協作挖掘任務狀態模型：
 * 讓多隻隨從同時挖掘同一個 {@link BlockRegion}，透過認領表與分散挑選避免搶同一格。
 */
public class MineJob {

    private final UUID jobId;
    private final BlockRegion region;
    private final @Nullable Material targetFilter;
    private final List<BlockRegion.BlockCoord> queue;

    private final BitSet resolvedIndices = new BitSet();
    private final Map<Integer, UUID> claimedByBot = new HashMap<>();
    private final Set<UUID> activeWorkers = new HashSet<>();

    private int index = 0;
    private int minedCount = 0;
    private boolean paused = false;
    private boolean completed = false;
    private boolean completionNotified = false;

    public MineJob(BlockRegion region, @Nullable Material targetFilter) {
        this.jobId = UUID.randomUUID();
        this.region = region;
        this.targetFilter = targetFilter;
        this.queue = region.toTopDownCoords();
    }

    public UUID getJobId() { return jobId; }
    public BlockRegion getRegion() { return region; }
    public @Nullable Material getTargetFilter() { return targetFilter; }
    public List<BlockRegion.BlockCoord> getQueue() { return queue; }

    public int getIndex() { return index; }
    public int getMinedCount() { return minedCount; }
    public void incrementMinedCount() { this.minedCount++; }
    public int getTotalCount() { return queue.size(); }

    public boolean isPaused() { return paused; }
    public void setPaused(boolean paused) { this.paused = paused; }

    public boolean isCompleted() { return completed || index >= queue.size(); }

    public boolean tryMarkCompletedOnce() {
        if (this.completionNotified) {
            return false;
        }
        this.completionNotified = true;
        this.completed = true;
        this.paused = false;
        this.index = queue.size();
        this.resolvedIndices.set(0, queue.size());
        this.claimedByBot.clear();
        this.activeWorkers.clear();
        return true;
    }

    public void addWorker(UUID botId) {
        if (botId != null) {
            activeWorkers.add(botId);
        }
    }

    public void removeWorker(UUID botId) {
        if (botId != null) {
            activeWorkers.remove(botId);
            releaseClaims(botId);
        }
    }

    public int getActiveWorkerCount() {
        return activeWorkers.size();
    }

    public Set<UUID> getActiveWorkers() {
        return Collections.unmodifiableSet(new HashSet<>(activeWorkers));
    }

    public boolean isIndexResolved(int blockIndex) {
        return blockIndex < 0 || blockIndex >= queue.size() || resolvedIndices.get(blockIndex);
    }

    public boolean isClaimedByOther(int blockIndex, UUID botId) {
        UUID holder = claimedByBot.get(blockIndex);
        return holder != null && !holder.equals(botId);
    }

    public boolean claimIndex(int blockIndex, UUID botId) {
        if (botId == null || blockIndex < 0 || blockIndex >= queue.size() || isIndexResolved(blockIndex)) {
            return false;
        }
        UUID existing = claimedByBot.get(blockIndex);
        if (existing != null && !existing.equals(botId)) {
            return false;
        }
        claimedByBot.put(blockIndex, botId);
        return true;
    }

    public void releaseClaim(int blockIndex, UUID botId) {
        if (botId == null) {
            return;
        }
        UUID existing = claimedByBot.get(blockIndex);
        if (botId.equals(existing)) {
            claimedByBot.remove(blockIndex);
        }
    }

    public void releaseClaims(UUID botId) {
        if (botId == null) {
            return;
        }
        claimedByBot.entrySet().removeIf(entry -> botId.equals(entry.getValue()));
    }

    public void markIndexResolved(int blockIndex) {
        if (blockIndex >= 0 && blockIndex < queue.size()) {
            resolvedIndices.set(blockIndex);
            claimedByBot.remove(blockIndex);
        }
        while (index < queue.size() && resolvedIndices.get(index)) {
            index++;
        }
    }

    public String formatProgress() {
        return minedCount + "/" + queue.size();
    }

    public String formatLabel() {
        String filterText = (targetFilter == null) ? "全部方塊" : targetFilter.name();
        return "挖掘選區（" + filterText + "）";
    }
}
