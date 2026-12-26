package com.avery.avillager.command;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PositionArgsParserTest {

    @Test
    void noArgsReturnsFoot() {
        PositionArgsParser.ParseResult result = PositionArgsParser.parse(new String[0], 10, 64, -5);
        assertTrue(result.isValid());
        assertEquals(PositionArgsParser.Mode.FOOT, result.mode());
        assertEquals(10, result.x());
        assertEquals(64, result.y());
        assertEquals(-5, result.z());
    }

    @Test
    void hPrefixReturnsTargetBlock() {
        for (String arg : new String[]{"h", "H", "here", "hit", "head"}) {
            PositionArgsParser.ParseResult result = PositionArgsParser.parse(new String[]{arg}, 0, 0, 0);
            assertTrue(result.isValid(), "預期有效參數：" + arg);
            assertEquals(PositionArgsParser.Mode.TARGET_BLOCK, result.mode());
        }
    }

    @Test
    void absoluteCoordinatesParsed() {
        PositionArgsParser.ParseResult result = PositionArgsParser.parse(new String[]{"120", "70", "-35"}, 0, 0, 0);
        assertTrue(result.isValid());
        assertEquals(PositionArgsParser.Mode.COORDINATES, result.mode());
        assertEquals(120, result.x());
        assertEquals(70, result.y());
        assertEquals(-35, result.z());
    }

    @Test
    void relativeCoordinatesParsed() {
        PositionArgsParser.ParseResult result = PositionArgsParser.parse(new String[]{"~", "~5", "~-3"}, 10, 64, 20);
        assertTrue(result.isValid());
        assertEquals(PositionArgsParser.Mode.COORDINATES, result.mode());
        assertEquals(10, result.x());
        assertEquals(69, result.y());
        assertEquals(17, result.z());
    }

    @Test
    void invalidArgsRejected() {
        assertFalse(PositionArgsParser.parse(new String[]{"abc"}, 0, 0, 0).isValid());
        assertFalse(PositionArgsParser.parse(new String[]{"10", "20"}, 0, 0, 0).isValid());
        assertFalse(PositionArgsParser.parse(new String[]{"10", "notnum", "30"}, 0, 0, 0).isValid());
        assertFalse(PositionArgsParser.parse(new String[]{"10", "20", "30", "40"}, 0, 0, 0).isValid());
    }
}
