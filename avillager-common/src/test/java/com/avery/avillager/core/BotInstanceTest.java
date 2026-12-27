package com.avery.avillager.core;

import com.avery.avillager.api.BotMode;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotInstanceTest {

    @Test
    void pausedByChunkUnloadClearsWhenUnpausedOrTaskChanged() {
        BotInstance bot = new BotInstance(UUID.randomUUID(), UUID.randomUUID(), null, BotMode.SURVIVAL, 27);

        bot.setPausedByChunkUnload(true);
        assertTrue(bot.isPaused());
        assertTrue(bot.isPausedByChunkUnload());

        bot.setPaused(false);
        assertFalse(bot.isPaused());
        assertFalse(bot.isPausedByChunkUnload());

        bot.setPausedByChunkUnload(true);
        bot.setTask(null);
        assertFalse(bot.isPaused());
        assertFalse(bot.isPausedByChunkUnload());
    }

    @Test
    void pendingRespawnUpdatesStatusAndClearsStoredState() {
        BotInstance bot = new BotInstance(UUID.randomUUID(), UUID.randomUUID(), null, BotMode.SURVIVAL, 27);
        BotTask dummyTask = new BotTask() {
            @Override public void start(BotInstance b) {}
            @Override public void tick(BotInstance b) {}
            @Override public void stop(BotInstance b) {}
            @Override public String getName() { return "DUMMY"; }
            @Override public String getStatusText() { return "測試中"; }
        };

        bot.setPendingRespawn(true);
        bot.setPendingRespawnTask(dummyTask);
        assertTrue(bot.isPendingRespawn());
        assertEquals("等待重生中", bot.getStatusText());

        bot.setPendingRespawn(false);
        assertFalse(bot.isPendingRespawn());
        assertNull(bot.getPendingRespawnTask());
        assertNull(bot.getPendingRespawnDeathLoc());
        assertEquals("待命中", bot.getStatusText());
    }
}
