package com.avery.avillager.ai;

import com.avery.avillager.ai.CommandParser.CommandType;
import com.avery.avillager.ai.CommandParser.ParsedCommand;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommandParserTest {

    @Test
    void parsesBasicCommands() {
        ParsedCommand follow = CommandParser.parse("FOLLOW");
        assertTrue(follow.isValid());
        assertEquals(CommandType.FOLLOW, follow.type());

        ParsedCommand stop = CommandParser.parse("STOP");
        assertTrue(stop.isValid());
        assertEquals(CommandType.STOP, stop.type());

        ParsedCommand mineAny = CommandParser.parse("MINE");
        assertTrue(mineAny.isValid());
        assertEquals(CommandType.MINE, mineAny.type());
        assertNull(mineAny.material());

        ParsedCommand mineStone = CommandParser.parse("MINE stone");
        assertTrue(mineStone.isValid());
        assertEquals(CommandType.MINE, mineStone.type());
        assertEquals(Material.STONE, mineStone.material());

        ParsedCommand fillOak = CommandParser.parse("FILL oak_planks");
        assertTrue(fillOak.isValid());
        assertEquals(CommandType.FILL, fillOak.type());
        assertEquals(Material.OAK_PLANKS, fillOak.material());
    }

    @Test
    void parsesHouseWithFullAndDefaultArguments() {
        ParsedCommand full = CommandParser.parse("HOUSE cottage 9 7 4 gable oak_planks");
        assertTrue(full.isValid());
        assertEquals(CommandType.HOUSE, full.type());
        assertEquals("cottage", full.style());
        assertEquals(9, full.width());
        assertEquals(7, full.depth());
        assertEquals(4, full.wallHeight());
        assertEquals("gable", full.roofType());
        assertEquals(Material.OAK_PLANKS, full.material());

        ParsedCommand defaults = CommandParser.parse("HOUSE");
        assertTrue(defaults.isValid());
        assertEquals(CommandType.HOUSE, defaults.type());
        assertEquals("cottage", defaults.style());
        assertEquals(9, defaults.width());
        assertEquals(7, defaults.depth());
        assertEquals(4, defaults.wallHeight());
        assertEquals("gable", defaults.roofType());
        assertEquals(Material.OAK_PLANKS, defaults.material());
    }

    @Test
    void toleratesBackticksWhitespaceAndLowercase() {
        ParsedCommand cmd1 = CommandParser.parse("  `follow`  ");
        assertTrue(cmd1.isValid());
        assertEquals(CommandType.FOLLOW, cmd1.type());

        ParsedCommand cmd2 = CommandParser.parse("```fill oak_planks```");
        assertTrue(cmd2.isValid());
        assertEquals(CommandType.FILL, cmd2.type());
        assertEquals(Material.OAK_PLANKS, cmd2.material());

        ParsedCommand cmd3 = CommandParser.parse("`house modern 11 9 5 flat stone_bricks`");
        assertTrue(cmd3.isValid());
        assertEquals(CommandType.HOUSE, cmd3.type());
        assertEquals("modern", cmd3.style());
        assertEquals(11, cmd3.width());
        assertEquals(9, cmd3.depth());
        assertEquals(5, cmd3.wallHeight());
        assertEquals("flat", cmd3.roofType());
        assertEquals(Material.STONE_BRICKS, cmd3.material());
    }

    @Test
    void returnsErrorForInvalidInputs() {
        ParsedCommand empty = CommandParser.parse("   ");
        assertFalse(empty.isValid());
        assertEquals(CommandType.UNKNOWN, empty.type());
        assertNotNull(empty.errorMessage());
        assertFalse(empty.errorMessage().isBlank());

        ParsedCommand unknown = CommandParser.parse("FLY away");
        assertFalse(unknown.isValid());
        assertEquals(CommandType.UNKNOWN, unknown.type());
        assertNotNull(unknown.errorMessage());

        ParsedCommand missingFill = CommandParser.parse("FILL");
        assertFalse(missingFill.isValid());
        assertNotNull(missingFill.errorMessage());
        assertFalse(missingFill.errorMessage().isBlank());

        ParsedCommand invalidMaterial = CommandParser.parse("FILL not_a_real_block");
        assertFalse(invalidMaterial.isValid());
        assertNotNull(invalidMaterial.errorMessage());

        ParsedCommand nonBlockItem = CommandParser.parse("MINE diamond_sword");
        assertFalse(nonBlockItem.isValid());
        assertNotNull(nonBlockItem.errorMessage());

        ParsedCommand badNumber = CommandParser.parse("HOUSE cottage abc 7 4 gable oak_planks");
        assertFalse(badNumber.isValid());
        assertNotNull(badNumber.errorMessage());

        ParsedCommand negativeNumber = CommandParser.parse("HOUSE cottage 9 -3 4 gable oak_planks");
        assertFalse(negativeNumber.isValid());
        assertNotNull(negativeNumber.errorMessage());

        ParsedCommand invalidHouseMat = CommandParser.parse("HOUSE cottage 9 7 4 gable diamond_pickaxe");
        assertFalse(invalidHouseMat.isValid());
        assertNotNull(invalidHouseMat.errorMessage());
    }

    @Test
    void parseBatchSkipsBlankAndCommentLines() {
        String script = """
                # 這是註解行

                FOLLOW
                  # 中間的註解
                `mine stone`

                FILL oak_planks
                """;

        List<ParsedCommand> results = CommandParser.parseBatch(script);
        assertEquals(3, results.size());
        assertEquals(CommandType.FOLLOW, results.get(0).type());
        assertEquals(CommandType.MINE, results.get(1).type());
        assertEquals(Material.STONE, results.get(1).material());
        assertEquals(CommandType.FILL, results.get(2).type());
        assertEquals(Material.OAK_PLANKS, results.get(2).material());
    }
}
