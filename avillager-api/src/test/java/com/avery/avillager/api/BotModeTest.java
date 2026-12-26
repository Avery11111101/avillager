package com.avery.avillager.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BotModeTest {

    @Test
    void parsesCreativeAndSurvivalAliases() {
        assertEquals(BotMode.CREATIVE, BotMode.fromString("creative"));
        assertEquals(BotMode.CREATIVE, BotMode.fromString("創造模式"));
        assertEquals(BotMode.SURVIVAL, BotMode.fromString("survival"));
        assertEquals(BotMode.SURVIVAL, BotMode.fromString(""));
        assertEquals(BotMode.SURVIVAL, BotMode.fromString(null));
    }
}
