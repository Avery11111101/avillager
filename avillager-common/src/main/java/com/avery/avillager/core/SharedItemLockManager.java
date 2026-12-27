package com.avery.avillager.core;

import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 跨隨從背包格位互斥鎖管理器。
 * 確保多位隨從彼此可以借用對方背包內的物品或工具，但同一個格位在同一時間只能由一隻隨從持有使用。
 */
public class SharedItemLockManager {

    /**
     * 鎖定鍵值：{@code lockOwnerId} 為獨立背包的擁有者隨從 UUID（或共用／玩家背包的擁有者玩家 UUID），
     * {@code slot} 為該背包內的格位索引。
     */
    public record SlotKey(UUID lockOwnerId, int slot) {
    }

    public record LockEntry(UUID borrowerBotId, String purpose, long acquiredAtMillis) {
    }

    private final Map<SlotKey, LockEntry> locks = new ConcurrentHashMap<>();

    /**
     * 嘗試為指定隨從鎖定某個背包格位。
     * 若格位未被鎖定，或已由同一隻隨從鎖定（重入），則成功並回傳 {@code true}。
     */
    public boolean tryAcquire(UUID lockOwnerId, int slot, UUID borrowerBotId, String purpose) {
        if (lockOwnerId == null || borrowerBotId == null || slot < 0) {
            return false;
        }
        SlotKey key = new SlotKey(lockOwnerId, slot);
        long now = System.currentTimeMillis();
        LockEntry existing = locks.get(key);
        if (existing != null && !existing.borrowerBotId().equals(borrowerBotId)) {
            return false;
        }
        locks.put(key, new LockEntry(borrowerBotId, purpose == null ? "USE" : purpose, now));
        return true;
    }

    /**
     * 判斷指定格位是否正被「其他」隨從鎖定中。
     */
    public boolean isLockedByOther(UUID lockOwnerId, int slot, UUID requesterBotId) {
        if (lockOwnerId == null || slot < 0) {
            return false;
        }
        LockEntry entry = locks.get(new SlotKey(lockOwnerId, slot));
        if (entry == null) {
            return false;
        }
        return requesterBotId == null || !entry.borrowerBotId().equals(requesterBotId);
    }

    /**
     * 判斷指定格位是否正由該隨從鎖定中。
     */
    public boolean isLockedBy(UUID lockOwnerId, int slot, UUID requesterBotId) {
        if (lockOwnerId == null || requesterBotId == null || slot < 0) {
            return false;
        }
        LockEntry entry = locks.get(new SlotKey(lockOwnerId, slot));
        return entry != null && entry.borrowerBotId().equals(requesterBotId);
    }

    /**
     * 取得目前持有指定格位鎖定的隨從 UUID（無鎖定則回傳 {@code null}）。
     */
    public UUID getLockHolder(UUID lockOwnerId, int slot) {
        if (lockOwnerId == null || slot < 0) {
            return null;
        }
        LockEntry entry = locks.get(new SlotKey(lockOwnerId, slot));
        return entry != null ? entry.borrowerBotId() : null;
    }

    /**
     * 釋放指定格位鎖定（僅限鎖定持有者本人釋放）。
     */
    public void release(UUID lockOwnerId, int slot, UUID borrowerBotId) {
        if (lockOwnerId == null || borrowerBotId == null || slot < 0) {
            return;
        }
        SlotKey key = new SlotKey(lockOwnerId, slot);
        LockEntry entry = locks.get(key);
        if (entry != null && entry.borrowerBotId().equals(borrowerBotId)) {
            locks.remove(key, entry);
        }
    }

    /**
     * 釋放某隻隨從借用／持有的所有格位鎖定（例如停止任務、死亡或收回時）。
     */
    public void releaseAllByBorrower(UUID borrowerBotId) {
        if (borrowerBotId == null) {
            return;
        }
        Iterator<Map.Entry<SlotKey, LockEntry>> it = locks.entrySet().iterator();
        while (it.hasNext()) {
            if (borrowerBotId.equals(it.next().getValue().borrowerBotId())) {
                it.remove();
            }
        }
    }

    /**
     * 釋放屬於某個背包擁有者（隨從或共用池）的所有格位鎖定。
     */
    public void releaseAllForOwner(UUID lockOwnerId) {
        if (lockOwnerId == null) {
            return;
        }
        Iterator<Map.Entry<SlotKey, LockEntry>> it = locks.entrySet().iterator();
        while (it.hasNext()) {
            if (lockOwnerId.equals(it.next().getKey().lockOwnerId())) {
                it.remove();
            }
        }
    }

    public int size() {
        return locks.size();
    }

    public void clear() {
        locks.clear();
    }
}
