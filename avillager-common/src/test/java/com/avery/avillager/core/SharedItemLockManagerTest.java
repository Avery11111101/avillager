package com.avery.avillager.core;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SharedItemLockManagerTest {

    @Test
    void preventsTwoBotsFromLockingSameSlotSimultaneously() {
        SharedItemLockManager manager = new SharedItemLockManager();
        UUID ownerBot = UUID.randomUUID();
        UUID botA = UUID.randomUUID();
        UUID botB = UUID.randomUUID();

        assertTrue(manager.tryAcquire(ownerBot, 3, botA, "MINE"));
        assertTrue(manager.isLockedBy(ownerBot, 3, botA));
        assertTrue(manager.isLockedByOther(ownerBot, 3, botB));
        assertFalse(manager.isLockedByOther(ownerBot, 3, botA));

        // 另一隻隨從無法同時取得相同格位
        assertFalse(manager.tryAcquire(ownerBot, 3, botB, "MINE"));
        assertEquals(botA, manager.getLockHolder(ownerBot, 3));

        // 同一隻隨從可重入
        assertTrue(manager.tryAcquire(ownerBot, 3, botA, "MINE"));

        // 非持有者無法釋放鎖定
        manager.release(ownerBot, 3, botB);
        assertEquals(botA, manager.getLockHolder(ownerBot, 3));

        // 持有者釋放後，另一隻隨從才可取得
        manager.release(ownerBot, 3, botA);
        assertNull(manager.getLockHolder(ownerBot, 3));
        assertTrue(manager.tryAcquire(ownerBot, 3, botB, "GUARD"));
        assertEquals(botB, manager.getLockHolder(ownerBot, 3));
    }

    @Test
    void allowsDifferentSlotsOfSameBackpackInParallel() {
        SharedItemLockManager manager = new SharedItemLockManager();
        UUID ownerBot = UUID.randomUUID();
        UUID botA = UUID.randomUUID();
        UUID botB = UUID.randomUUID();

        assertTrue(manager.tryAcquire(ownerBot, 0, botA, "MINE"));
        assertTrue(manager.tryAcquire(ownerBot, 1, botB, "GUARD"));
        assertEquals(2, manager.size());
    }

    @Test
    void releaseAllByBorrowerAndByOwnerClearOnlyMatchingLocks() {
        SharedItemLockManager manager = new SharedItemLockManager();
        UUID owner1 = UUID.randomUUID();
        UUID owner2 = UUID.randomUUID();
        UUID botA = UUID.randomUUID();
        UUID botB = UUID.randomUUID();

        manager.tryAcquire(owner1, 0, botA, "MINE");
        manager.tryAcquire(owner2, 1, botA, "GUARD");
        manager.tryAcquire(owner1, 2, botB, "MINE");
        manager.tryAcquire(owner2, 3, botB, "GUARD");

        manager.releaseAllByBorrower(botA);
        assertNull(manager.getLockHolder(owner1, 0));
        assertNull(manager.getLockHolder(owner2, 1));
        assertEquals(botB, manager.getLockHolder(owner1, 2));
        assertEquals(botB, manager.getLockHolder(owner2, 3));

        manager.releaseAllForOwner(owner1);
        assertNull(manager.getLockHolder(owner1, 2));
        assertEquals(botB, manager.getLockHolder(owner2, 3));
    }
}
