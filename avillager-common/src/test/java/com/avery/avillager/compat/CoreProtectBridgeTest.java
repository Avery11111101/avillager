package com.avery.avillager.compat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CoreProtectBridgeTest {

    @Test
    void formatsActorNameWithAvillagerPrefix() {
        assertEquals("#avillager:Avery", CoreProtectBridge.formatActorName("Avery"));
        assertEquals("#avillager:unknown", CoreProtectBridge.formatActorName("  "));
        assertEquals("#avillager:unknown", CoreProtectBridge.formatActorName(null));
    }
}
