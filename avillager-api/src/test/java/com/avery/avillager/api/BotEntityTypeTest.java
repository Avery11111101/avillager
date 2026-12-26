package com.avery.avillager.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BotEntityTypeTest {

    @Test
    void defaultsToMannequin() {
        assertEquals(BotEntityType.MANNEQUIN, BotEntityType.fromConfig(null));
        assertEquals(BotEntityType.MANNEQUIN, BotEntityType.fromConfig(""));
        assertEquals(BotEntityType.MANNEQUIN, BotEntityType.fromConfig("mannequin"));
        assertEquals(BotEntityType.MANNEQUIN, BotEntityType.fromConfig("unknown"));
    }

    @Test
    void parsesVillagerExplicitly() {
        assertEquals(BotEntityType.VILLAGER, BotEntityType.fromConfig("villager"));
        assertEquals(BotEntityType.VILLAGER, BotEntityType.fromConfig(" VILLAGER "));
    }
}
