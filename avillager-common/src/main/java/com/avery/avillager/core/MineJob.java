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

    public static final int DEFAULT_MAX_DEFER_RETRIES = 4;

    private final UUID jobId;
    private final BlockRegion region;
    private final @Nullable Material targetFilter;
    private final List<BlockRegion.BlockCoord> queue;

    private final BitSet resolvedIndices = new BitSet();
    private final BitSet skippedIndices = new BitSet();
    private final Map<Integer, UUID> claimedByBot = new HashMap<>();
    private final Map<Integer, Long> deferredUntilMs = new HashMap<>();
    private final Map<Integer, Integer> retryCountByIndex = new HashMap<>();
    private final Set<UUID> activeWorkers = new HashSet<>();

    private int index = 0;
    private int minedCount = 0;
    private int skippedProtectedCount = 0;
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
    public int getSkippedProtectedCount() { return skippedProtectedCount; }
    public void incrementSkippedProtectedCount() { this.skippedProtectedCount++; }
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
        this.deferredUntilMs.clear();
        this.retryCountByIndex.clear();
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
            deferredUntilMs.remove(blockIndex);
        }
        while (index < queue.size() && resolvedIndices.get(index)) {
            index++;
        }
    }

    public void markSkipped(int blockIndex) {
        if (blockIndex >= 0 && blockIndex < queue.size()) {
            boolean newlySkipped = !skippedIndices.get(blockIndex);
            skippedIndices.set(blockIndex);
            deferredUntilMs.remove(blockIndex);
            if (newlySkipped) {
                skippedProtectedCount++;
            }
            markIndexResolved(blockIndex);
        }
    }

    public boolean isSkipped(int blockIndex) {
        return blockIndex >= 0 && blockIndex < queue.size() && skippedIndices.get(blockIndex);
    }

    public int getSkippedCount() {
        return skippedIndices.cardinality();
    }

    /**
     * 將暫時無法挖掘（例如視線受阻）的方塊延後重試，使用預設重試上限（{@value #DEFAULT_MAX_DEFER_RETRIES} 次）。
     */
    public void deferBlock(int blockIndex, UUID botId, long cooldownMs) {
        deferBlock(blockIndex, botId, cooldownMs, DEFAULT_MAX_DEFER_RETRIES);
    }

    /**
     * 將暫時無法挖掘（例如視線受阻）的方塊延後重試，避免永久跳過造成殘留；
     * 若重試超過 {@code maxRetries} 次仍受阻，則標記為略過並計入 {@link #skippedProtectedCount}，回傳 {@code false}。
     */
    public boolean deferBlock(int blockIndex, UUID botId, long cooldownMs, int maxRetries) {
        if (blockIndex < 0 || blockIndex >= queue.size()) {
            return false;
        }
        releaseClaim(blockIndex, botId);
        if (resolvedIndices.get(blockIndex)) {
            return false;
        }
        int retries = retryCountByIndex.merge(blockIndex, 1, Integer::sum);
        if (retries > maxRetries) {
            markSkipped(blockIndex);
            return false;
        }
        deferredUntilMs.put(blockIndex, System.currentTimeMillis() + Math.max(0L, cooldownMs));
        return true;
    }

    public boolean isDeferred(int blockIndex) {
        Long until = deferredUntilMs.get(blockIndex);
        if (until == null) {
            return false;
        }
        if (System.currentTimeMillis() >= until) {
            deferredUntilMs.remove(blockIndex);
            return false;
        }
        return true;
    }

    /**
     * 重新開啟已標記完成但實際上仍殘留於世界中的方塊索引。
     */
    public void unresolveIndex(int blockIndex) {
        if (blockIndex < 0 || blockIndex >= queue.size()) {
            return;
        }
        resolvedIndices.clear(blockIndex);
        skippedIndices.clear(blockIndex);
        deferredUntilMs.remove(blockIndex);
        retryCountByIndex.remove(blockIndex);
        claimedByBot.remove(blockIndex);
        if (blockIndex < index) {
            index = blockIndex;
        }
        completed = false;
        completionNotified = false;
    }

    /**
     * 依 BlockRegion.toTopDownCoords() 的排列公式 O(1) 反查方塊座標對應的佇列索引。
     */
    public int indexOf(int x, int y, int z) {
        if (x < region.getMinX() || x > region.getMaxX()
                || y < region.getMinY() || y > region.getMaxY()
                || z < region.getMinZ() || z > region.getMaxZ()) {
            return -1;
        }
        int sizeX = region.getSizeX();
        int sizeZ = region.getSizeZ();
        int layer = region.getMaxY() - y;
        int dx = x - region.getMinX();
        int dz = z - region.getMinZ();
        int idx = layer * (sizeX * sizeZ) + dx * sizeZ + dz;
        return (idx >= 0 && idx < queue.size()) ? idx : -1;
    }

    public String formatProgress() {
        return minedCount + "/" + queue.size();
    }

    public String formatLabel() {
        String filterText = (targetFilter == null) ? "全部方塊" : targetFilter.name();
        return "挖掘選區（" + filterText + "）";
    }
}
