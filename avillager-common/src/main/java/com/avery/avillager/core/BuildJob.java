package com.avery.avillager.core;

import com.avery.avillager.actions.HouseBlueprint;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 獨立於「目前任務（currentTask）」與單一隨從實體的建築施工工作紀錄。
 * - 保存於擁有者名下，即使隨從死亡、收回或伺服器重啟，進度仍會保留。
 * - 支援多隻隨從同時協作：透過方塊認領表避免重複搶放同一格。
 */
public class BuildJob {

    private final UUID jobId;
    private final String label;
    private final UUID worldUuid;
    private final List<HouseBlueprint.PlannedBlock> plan;
    private final long createdAtMillis;

    private final BitSet resolvedIndices = new BitSet();
    private final BitSet skippedIndices = new BitSet();
    private final Map<Integer, Long> deferredUntilMillis = new HashMap<>();
    private final Map<Integer, Integer> retryCountByIndex = new HashMap<>();
    private final Map<Integer, Integer> verifyReopenCountByIndex = new HashMap<>();
    private final Map<Integer, UUID> claimedByBot = new HashMap<>();
    private final Set<UUID> activeWorkers = new HashSet<>();
    private final Set<Integer> verifiedLayers = new HashSet<>();

    private int originX;
    private int originY;
    private int originZ;
    private boolean hasOrigin;

    private int index;
    private int placedCount;
    private boolean paused;
    private boolean completed;
    private boolean completionNotified;
    private long lastIdleWarnMillis;
    private long lastLayerWarnMillis;

    public record PendingSummary(int unresolved, int deferred, int claimedByOther) {
    }

    public BuildJob(UUID worldUuid, List<HouseBlueprint.PlannedBlock> plan, String label) {
        this(UUID.randomUUID(), worldUuid, plan, label, System.currentTimeMillis());
    }

    public BuildJob(UUID jobId, UUID worldUuid, List<HouseBlueprint.PlannedBlock> plan, String label, long createdAtMillis) {
        this.jobId = (jobId != null) ? jobId : UUID.randomUUID();
        this.worldUuid = worldUuid;
        this.plan = (plan == null) ? List.of() : new ArrayList<>(plan);
        this.label = (label == null || label.isBlank()) ? "建築藍圖" : label;
        this.createdAtMillis = createdAtMillis;
        this.index = 0;
        this.placedCount = 0;
        this.paused = false;
        this.completed = false;
        this.completionNotified = false;
        initOriginFromPlan();
    }

    private void initOriginFromPlan() {
        int[] min = getMinOrigin();
        if (min != null) {
            this.originX = min[0];
            this.originY = min[1];
            this.originZ = min[2];
            this.hasOrigin = true;
        }
    }

    public int getOriginX() { return originX; }
    public int getOriginY() { return originY; }
    public int getOriginZ() { return originZ; }
    public boolean hasOrigin() { return hasOrigin; }

    public void setFixedOrigin(int x, int y, int z) {
        this.originX = x;
        this.originY = y;
        this.originZ = z;
        this.hasOrigin = true;
    }

    public String formatOrigin() {
        if (!hasOrigin) {
            return "未設定";
        }
        return "(" + originX + ", " + originY + ", " + originZ + ")";
    }

    public UUID getJobId() { return jobId; }
    public String getLabel() { return label; }
    public UUID getWorldUuid() { return worldUuid; }
    public List<HouseBlueprint.PlannedBlock> getPlan() { return plan; }
    public long getCreatedAtMillis() { return createdAtMillis; }

    public int getIndex() { return index; }
    public void setIndex(int index) {
        this.index = Math.max(0, Math.min(index, plan.size()));
        if (this.index > 0) {
            resolvedIndices.set(0, this.index);
        }
    }
    public void advanceIndex() {
        markIndexResolved(this.index);
    }

    public int getPlacedCount() { return placedCount; }
    public void setPlacedCount(int placedCount) { this.placedCount = Math.max(0, placedCount); }
    public void incrementPlacedCount() { this.placedCount++; }

    public int getTotalCount() { return plan.size(); }
    public boolean isPaused() { return paused; }
    public void setPaused(boolean paused) { this.paused = paused; }

    public boolean isCompleted() { return completed || index >= plan.size(); }
    public void setCompleted(boolean completed) { this.completed = completed; }

    /**
     * 確保多隨從協作完成時，只會廣播一次完成通知。
     */
    public boolean tryMarkCompletedOnce() {
        if (this.completionNotified) {
            return false;
        }
        this.completionNotified = true;
        markCompleted();
        return true;
    }

    public boolean isCompletionNotified() { return completionNotified; }
    public void setCompletionNotified(boolean completionNotified) { this.completionNotified = completionNotified; }

    public void markCompleted() {
        this.completed = true;
        this.paused = false;
        this.index = plan.size();
        this.resolvedIndices.set(0, plan.size());
        this.claimedByBot.clear();
        this.activeWorkers.clear();
        this.deferredUntilMillis.clear();
        this.verifyReopenCountByIndex.clear();
        this.verifiedLayers.clear();
        this.lastIdleWarnMillis = 0L;
        this.lastLayerWarnMillis = 0L;
    }

    public void markSkipped(int blockIndex) {
        if (blockIndex >= 0 && blockIndex < plan.size()) {
            skippedIndices.set(blockIndex);
            deferredUntilMillis.remove(blockIndex);
            markIndexResolved(blockIndex);
        }
    }

    public boolean isSkipped(int blockIndex) {
        return blockIndex >= 0 && blockIndex < plan.size() && skippedIndices.get(blockIndex);
    }

    public int getSkippedCount() {
        return skippedIndices.cardinality();
    }

    /**
     * 將因視線暫時遮擋的方塊延後重試，而非直接永久跳過留下空洞。
     * 若重試超過 {@code maxRetries} 次，才標記為略過並回傳 {@code false}。
     */
    public boolean deferBlock(int blockIndex, UUID botId, long cooldownMillis, int maxRetries) {
        if (blockIndex < 0 || blockIndex >= plan.size()) {
            return false;
        }
        releaseClaim(blockIndex, botId);
        int retries = retryCountByIndex.merge(blockIndex, 1, Integer::sum);
        if (retries > maxRetries) {
            markSkipped(blockIndex);
            return false;
        }
        deferredUntilMillis.put(blockIndex, System.currentTimeMillis() + Math.max(200L, cooldownMillis));
        return true;
    }

    public boolean isDeferredNow(int blockIndex) {
        Long until = deferredUntilMillis.get(blockIndex);
        if (until == null) {
            return false;
        }
        if (System.currentTimeMillis() >= until) {
            deferredUntilMillis.remove(blockIndex);
            return false;
        }
        return true;
    }

    public boolean hasDeferredBlocks() {
        return !deferredUntilMillis.isEmpty();
    }

    /**
     * 清除所有暫緩重試的冷卻（例如玩家暫停後重新繼續施工時，立即重新嘗試）。
     */
    public void clearDeferred() {
        deferredUntilMillis.clear();
    }

    /**
     * 清理不在目前活躍隨從名單內的幽靈認領，避免某隻隨從異常中斷後永久鎖住方塊。
     */
    public int pruneStaleClaims() {
        int before = claimedByBot.size();
        claimedByBot.entrySet().removeIf(entry -> {
            int idx = entry.getKey();
            UUID holder = entry.getValue();
            return holder == null
                    || !activeWorkers.contains(holder)
                    || isIndexResolved(idx);
        });
        return before - claimedByBot.size();
    }

    /**
     * 取得游標之後所有尚未完成的方塊中最低的 Y 層；若已全數完成則回傳 {@code null}。
     * 確保單人與協作模式都必須完成並驗收該層後，才允許進入上一層。
     */
    public Integer getLowestUnresolvedLayerY() {
        Integer minY = null;
        for (int i = index; i < plan.size(); i++) {
            if (resolvedIndices.get(i)) {
                continue;
            }
            int y = plan.get(i).y();
            if (minY == null || y < minY) {
                minY = y;
            }
        }
        return minY;
    }

    /**
     * 取得指定 Y 層以下（不含 {@code maxExclusiveY}）尚未驗收的最低層；
     * 若全部較低樓層皆已驗收則回傳 {@code null}。
     */
    public Integer getUnverifiedLayerBelow(int maxExclusiveY) {
        Integer lowest = null;
        for (HouseBlueprint.PlannedBlock block : plan) {
            int y = block.y();
            if (y < maxExclusiveY && !verifiedLayers.contains(y)) {
                if (lowest == null || y < lowest) {
                    lowest = y;
                }
            }
        }
        return lowest;
    }

    public boolean isLayerVerified(int y) {
        return verifiedLayers.contains(y);
    }

    public boolean tryMarkLayerVerifiedOnce(int y) {
        return verifiedLayers.add(y);
    }

    public void clearLayerVerified(int y) {
        verifiedLayers.remove(y);
    }

    /**
     * 節流控制：每層驗收缺失提示冷卻。
     */
    public boolean tryConsumeLayerWarnCooldown(long cooldownMillis) {
        long now = System.currentTimeMillis();
        if (now - lastLayerWarnMillis < Math.max(1000L, cooldownMillis)) {
            return false;
        }
        lastLayerWarnMillis = now;
        return true;
    }

    /**
     * 統計游標之後尚未完成的方塊狀態（用於診斷是否全部陷入暫緩或被他人認領）。
     */
    public PendingSummary getPendingSummary(UUID botId) {
        return getPendingSummary(botId, null);
    }

    /**
     * 統計游標之後尚未完成的方塊狀態，可指定只統計特定 {@code layerY}。
     */
    public PendingSummary getPendingSummary(UUID botId, Integer layerY) {
        int unresolved = 0;
        int deferred = 0;
        int claimedByOther = 0;
        for (int i = index; i < plan.size(); i++) {
            if (resolvedIndices.get(i)) {
                continue;
            }
            if (layerY != null && plan.get(i).y() != layerY) {
                continue;
            }
            unresolved++;
            if (isDeferredNow(i)) {
                deferred++;
            } else if (isClaimedByOther(i, botId)) {
                claimedByOther++;
            }
        }
        return new PendingSummary(unresolved, deferred, claimedByOther);
    }

    /**
     * 節流控制：確保多隨從協作等待或視線受阻時，同一個建築專案在冷卻時間內只發送一次提示。
     */
    public boolean tryConsumeIdleWarnCooldown(long cooldownMillis) {
        long now = System.currentTimeMillis();
        if (now - lastIdleWarnMillis < Math.max(1000L, cooldownMillis)) {
            return false;
        }
        lastIdleWarnMillis = now;
        return true;
    }

    /**
     * 重新開啟尚未正確放置的方塊索引（用於最終驗證補洞）。
     */
    public void unresolveIndex(int blockIndex) {
        if (blockIndex < 0 || blockIndex >= plan.size()) {
            return;
        }
        resolvedIndices.clear(blockIndex);
        deferredUntilMillis.remove(blockIndex);
        verifiedLayers.remove(plan.get(blockIndex).y());
        if (blockIndex < this.index) {
            this.index = blockIndex;
        }
        this.completed = false;
        this.completionNotified = false;
    }

    /**
     * 逐層／最終驗收專用重開：限制同一格被重複重開的上限，
     * 避免因方塊物理更新（如草地變泥土、門/床/裝飾方塊脫落）導致整層永久死鎖。
     * 若重開次數超過 {@code maxReopens}，改為標記略過並回傳 {@code false}。
     */
    public boolean reopenForVerify(int blockIndex, int maxReopens) {
        if (blockIndex < 0 || blockIndex >= plan.size()) {
            return false;
        }
        int attempts = verifyReopenCountByIndex.merge(blockIndex, 1, Integer::sum);
        if (attempts > Math.max(0, maxReopens)) {
            markSkipped(blockIndex);
            return false;
        }
        unresolveIndex(blockIndex);
        return true;
    }

    /**
     * 協作建築：註冊或移除正在參與本建築的隨從。
     */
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
        return blockIndex < 0 || blockIndex >= plan.size() || resolvedIndices.get(blockIndex);
    }

    public boolean isClaimedByOther(int blockIndex, UUID botId) {
        UUID holder = claimedByBot.get(blockIndex);
        return holder != null && !holder.equals(botId);
    }

    /**
     * 取得目前由其他隨從認領中的方塊座標清單（用於協作分散施工）。
     */
    public List<HouseBlueprint.PlannedBlock> getOtherClaimedBlocks(UUID botId) {
        List<HouseBlueprint.PlannedBlock> result = new ArrayList<>();
        for (Map.Entry<Integer, UUID> entry : claimedByBot.entrySet()) {
            UUID holder = entry.getValue();
            int idx = entry.getKey();
            if (holder != null && !holder.equals(botId) && idx >= 0 && idx < plan.size() && !isIndexResolved(idx)) {
                result.add(plan.get(idx));
            }
        }
        return result;
    }

    /**
     * 計算候選方塊與其他隨從認領方塊的最小水平距離平方（XZ 平面）。
     */
    public static double minHorizontalDistSq(
            HouseBlueprint.PlannedBlock candidate,
            List<HouseBlueprint.PlannedBlock> others
    ) {
        if (others == null || others.isEmpty()) {
            return Double.MAX_VALUE;
        }
        double minDistSq = Double.MAX_VALUE;
        for (HouseBlueprint.PlannedBlock other : others) {
            double dx = candidate.x() - other.x();
            double dz = candidate.z() - other.z();
            double d2 = dx * dx + dz * dz;
            if (d2 < minDistSq) {
                minDistSq = d2;
            }
        }
        return minDistSq;
    }

    /**
     * 從候選方塊索引中挑選最適合分散施工的一格：
     * - 若無其他隨從認領方塊，回傳第一格以維持由下而上順序。
     * - 優先挑選與所有其他隨從水平距離 {@code >= minSeparation} 且離自己最近的方塊。
     * - 若候選區過小沒有滿足距離的格子，退而挑選與其他隨從最小距離最大（最分散）的方塊。
     */
    public int pickSpreadCandidate(
            List<Integer> eligibleIndices,
            UUID botId,
            double botX,
            double botZ,
            double minSeparation
    ) {
        if (eligibleIndices == null || eligibleIndices.isEmpty()) {
            return -1;
        }
        List<HouseBlueprint.PlannedBlock> others = getOtherClaimedBlocks(botId);
        if (others.isEmpty()) {
            return eligibleIndices.get(0);
        }

        double minSepSq = minSeparation * minSeparation;
        int bestSeparatedIndex = -1;
        double bestSeparatedDistToBotSq = Double.MAX_VALUE;

        int bestFallbackIndex = -1;
        double bestFallbackMinOtherDistSq = -1.0;
        double bestFallbackDistToBotSq = Double.MAX_VALUE;

        for (int idx : eligibleIndices) {
            if (idx < 0 || idx >= plan.size()) {
                continue;
            }
            HouseBlueprint.PlannedBlock candidate = plan.get(idx);
            double minOtherDistSq = minHorizontalDistSq(candidate, others);
            double dxBot = (candidate.x() + 0.5) - botX;
            double dzBot = (candidate.z() + 0.5) - botZ;
            double distToBotSq = dxBot * dxBot + dzBot * dzBot;

            if (minOtherDistSq >= minSepSq) {
                if (distToBotSq < bestSeparatedDistToBotSq) {
                    bestSeparatedDistToBotSq = distToBotSq;
                    bestSeparatedIndex = idx;
                }
            } else if (minOtherDistSq > bestFallbackMinOtherDistSq + 1e-6
                    || (Math.abs(minOtherDistSq - bestFallbackMinOtherDistSq) <= 1e-6
                    && distToBotSq < bestFallbackDistToBotSq)) {
                bestFallbackMinOtherDistSq = minOtherDistSq;
                bestFallbackDistToBotSq = distToBotSq;
                bestFallbackIndex = idx;
            }
        }
        return bestSeparatedIndex >= 0 ? bestSeparatedIndex : bestFallbackIndex;
    }

    public boolean claimIndex(int blockIndex, UUID botId) {
        if (botId == null || blockIndex < 0 || blockIndex >= plan.size() || isIndexResolved(blockIndex)) {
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

    /**
     * 標記指定索引方塊已完成或跳過，並將游標 {@link #index} 連續推進到下一個未完成方塊。
     */
    public void markIndexResolved(int blockIndex) {
        if (blockIndex >= 0 && blockIndex < plan.size()) {
            resolvedIndices.set(blockIndex);
            claimedByBot.remove(blockIndex);
        }
        while (index < plan.size() && resolvedIndices.get(index)) {
            index++;
        }
    }

    /**
     * 取得游標 {@link #index} 之後已完成（非連續）的方塊索引清單，供持久化儲存使用。
     */
    public List<Integer> getResolvedIndicesAfterCursor() {
        List<Integer> list = new ArrayList<>();
        for (int i = resolvedIndices.nextSetBit(index); i >= 0 && i < plan.size(); i = resolvedIndices.nextSetBit(i + 1)) {
            list.add(i);
        }
        return list;
    }

    /**
     * 從持久化資料還原游標之後已完成的非連續方塊索引。
     */
    public void restoreResolvedIndices(List<Integer> indices) {
        if (indices == null || indices.isEmpty()) {
            return;
        }
        for (Integer idx : indices) {
            if (idx != null && idx >= 0 && idx < plan.size()) {
                resolvedIndices.set(idx);
            }
        }
        while (index < plan.size() && resolvedIndices.get(index)) {
            index++;
        }
    }

    /**
     * 在尚未施工前平移整個建築藍圖至新的起點位置。
     */
    public boolean relocateOrigin(int newOriginX, int newOriginY, int newOriginZ) {
        if (placedCount > 0 || plan.isEmpty()) {
            return false;
        }
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        for (HouseBlueprint.PlannedBlock b : plan) {
            if (b.x() < minX) minX = b.x();
            if (b.y() < minY) minY = b.y();
            if (b.z() < minZ) minZ = b.z();
        }
        int dx = newOriginX - minX;
        int dy = newOriginY - minY;
        int dz = newOriginZ - minZ;
        if (dx == 0 && dy == 0 && dz == 0) {
            return true;
        }
        for (int i = 0; i < plan.size(); i++) {
            HouseBlueprint.PlannedBlock b = plan.get(i);
            plan.set(i, new HouseBlueprint.PlannedBlock(b.x() + dx, b.y() + dy, b.z() + dz, b.material()));
        }
        verifiedLayers.clear();
        verifyReopenCountByIndex.clear();
        setFixedOrigin(newOriginX, newOriginY, newOriginZ);
        return true;
    }

    /**
     * 計算藍圖目前參考起點（最小 X/Y/Z）。
     */
    public int[] getMinOrigin() {
        if (plan.isEmpty()) {
            return null;
        }
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        for (HouseBlueprint.PlannedBlock b : plan) {
            if (b.x() < minX) minX = b.x();
            if (b.y() < minY) minY = b.y();
            if (b.z() < minZ) minZ = b.z();
        }
        return new int[]{minX, minY, minZ};
    }

    /**
     * 計算目前尚未施工完成的藍圖所需建材總量（材質已正規化為對應背包物品）。
     */
    public Map<Material, Integer> getRemainingRequiredMaterials() {
        Map<Material, Integer> remainingNeeded = new LinkedHashMap<>();
        if (completed) {
            return remainingNeeded;
        }
        for (int i = index; i < plan.size(); i++) {
            if (resolvedIndices.get(i)) {
                continue;
            }
            Material mat = plan.get(i).material();
            if (mat == null || mat == Material.AIR || mat == Material.CAVE_AIR || mat == Material.VOID_AIR) {
                continue;
            }
            Material invMat = InventoryHelper.toInventoryMaterial(mat);
            remainingNeeded.merge(invMat, 1, Integer::sum);
        }
        return remainingNeeded;
    }

    /**
     * 計算尚需但隨從背包不足的所有建材清單（回傳材質 → 缺少數量）。
     */
    public Map<Material, Integer> calculateMissingMaterials(World world, ItemStack[] inventory) {
        Map<Material, Integer> remainingNeeded = new LinkedHashMap<>();
        for (int i = index; i < plan.size(); i++) {
            if (resolvedIndices.get(i)) {
                continue;
            }
            HouseBlueprint.PlannedBlock p = plan.get(i);
            Material mat = p.material();
            if (mat == null || mat.isAir()) {
                continue;
            }
            if (world != null && world.isChunkLoaded(p.x() >> 4, p.z() >> 4)) {
                if (world.getBlockAt(p.x(), p.y(), p.z()).getType() == mat) {
                    continue;
                }
            }
            Material invMat = InventoryHelper.toInventoryMaterial(mat);
            remainingNeeded.merge(invMat, 1, Integer::sum);
        }

        Map<Material, Integer> missing = new LinkedHashMap<>();
        for (Map.Entry<Material, Integer> entry : remainingNeeded.entrySet()) {
            Material mat = entry.getKey();
            int need = entry.getValue();
            int owned = InventoryHelper.countMaterial(inventory, mat);
            if (owned < need) {
                missing.put(mat, need - owned);
            }
        }
        return missing;
    }

    public String formatProgress() {
        return placedCount + "/" + plan.size();
    }

    public String getStatusLabel() {
        if (completed) {
            return getSkippedCount() > 0
                    ? "已完成（略過 " + getSkippedCount() + " 格）"
                    : "已完成（已保留）";
        }
        if (paused) {
            return "已暫停（保留中）";
        }
        return activeWorkers.isEmpty() ? "待命中（保留中）" : "施工中";
    }
}
