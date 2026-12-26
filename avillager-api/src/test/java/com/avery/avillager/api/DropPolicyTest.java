package com.avery.avillager.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DropPolicyTest {

    @Test
    void inheritFollowsWorldKeepInventory() {
        DropPolicy policy = DropPolicy.fromConfig("inherit");
        assertEquals(DropPolicy.INHERIT, policy);
        assertTrue(policy.shouldDrop(false));
        assertFalse(policy.shouldDrop(true));
    }

    @Test
    void explicitTrueAlwaysDrops() {
        DropPolicy policy = DropPolicy.fromConfig("true");
        assertEquals(DropPolicy.ALWAYS_DROP, policy);
        assertTrue(policy.shouldDrop(true));
        assertTrue(policy.shouldDrop(false));
    }

    @Test
    void explicitFalseAlwaysKeeps() {
        DropPolicy policy = DropPolicy.fromConfig("false");
        assertEquals(DropPolicy.KEEP, policy);
        assertFalse(policy.shouldDrop(true));
        assertFalse(policy.shouldDrop(false));
    }
}
