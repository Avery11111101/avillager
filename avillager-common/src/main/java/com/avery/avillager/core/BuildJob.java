package com.avery.avillager.core;

import com.avery.avillager.actions.HouseBlueprint;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 獨立於「目前任務（currentTask）」的建築施工工作紀錄。
 * 即使玩家暫時切換隨從去跟隨護衛或撿掉落物，建築進度仍會保留，可於建築管理面板隨時繼續。
 */
public class BuildJob {

    private final UUID jobId;
    private final String label;
    private final UUID worldUuid;
    private final List<HouseBlueprint.PlannedBlock> plan;
    private final long createdAtMillis;

    private int index;
    private int placedCount;
    private boolean paused;
    private boolean completed;

    public BuildJob(UUID worldUuid, List<HouseBlueprint.PlannedBlock> plan, String label) {
        this.jobId = UUID.randomUUID();
        this.worldUuid = worldUuid;
        this.plan = (plan == null) ? List.of() : new ArrayList<>(plan);
        this.label = (label == null || label.isBlank()) ? "建築藍圖" : label;
        this.createdAtMillis = System.currentTimeMillis();
        this.index = 0;
        this.placedCount = 0;
        this.paused = false;
        this.completed = false;
    }

    public UUID getJobId() { return jobId; }
    public String getLabel() { return label; }
    public UUID getWorldUuid() { return worldUuid; }
    public List<HouseBlueprint.PlannedBlock> getPlan() { return plan; }
    public long getCreatedAtMillis() { return createdAtMillis; }

    public int getIndex() { return index; }
    public void setIndex(int index) { this.index = Math.max(0, Math.min(index, plan.size())); }
    public void advanceIndex() { this.index = Math.min(this.index + 1, plan.size()); }

    public int getPlacedCount() { return placedCount; }
    public void setPlacedCount(int placedCount) { this.placedCount = Math.max(0, placedCount); }
    public void incrementPlacedCount() { this.placedCount++; }

    public int getTotalCount() { return plan.size(); }
    public boolean isPaused() { return paused; }
    public void setPaused(boolean paused) { this.paused = paused; }

    public boolean isCompleted() { return completed || index >= plan.size(); }
    public void markCompleted() {
        this.completed = true;
        this.paused = false;
        this.index = plan.size();
    }

    /**
     * 計算尚需但隨從背包不足的所有建材清單（回傳材質 → 缺少數量）。
     */
    public Map<Material, Integer> calculateMissingMaterials(World world, ItemStack[] inventory) {
        Map<Material, Integer> remainingNeeded = new LinkedHashMap<>();
        for (int i = index; i < plan.size(); i++) {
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
            remainingNeeded.merge(mat, 1, Integer::sum);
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
}
