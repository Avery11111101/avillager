package com.avery.avillager.ai;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BlueprintTextParserTest {

    @Test
    void parsesBlockLinesAndIgnoresMarkdownFences() {
        String raw = """
                # 測試 AI 藍圖
                NAME 小木屋
                ```text
                BLOCK 0 0 0 cobblestone
                0 1 0 oak_planks
                1, 2, 0, spruce_planks
                ```
                """;
        BlueprintTextParser.ParseResult result = BlueprintTextParser.parse(10, 64, -5, raw, "預設");
        assertTrue(result.valid());
        assertEquals("小木屋", result.label());
        assertEquals(3, result.blocks().size());
        assertEquals(64, result.blocks().get(0).y());
        assertEquals(Material.COBBLESTONE, result.blocks().get(0).material());
        assertEquals(65, result.blocks().get(1).y());
        assertEquals(Material.OAK_PLANKS, result.blocks().get(1).material());
        assertEquals(66, result.blocks().get(2).y());
        assertEquals(Material.SPRUCE_PLANKS, result.blocks().get(2).material());
    }

    @Test
    void parsesHouseCommandLine() {
        String raw = "HOUSE cottage 7 7 4 gable oak_planks";
        BlueprintTextParser.ParseResult result = BlueprintTextParser.parse(0, 64, 0, raw, "預設");
        assertTrue(result.valid());
        assertFalse(result.blocks().isEmpty());
        assertTrue(result.label().contains("cottage"));
    }

    @Test
    void rejectsEmptyInput() {
        BlueprintTextParser.ParseResult result = BlueprintTextParser.parse(0, 64, 0, "   ", "預設");
        assertFalse(result.valid());
        assertNotNull(result.errorMessage());
    }

    @Test
    void rejectsExcessiveBlocksFromHouseExpansion() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            sb.append("HOUSE cottage 7 7 4 gable oak_planks\n");
        }
        BlueprintTextParser.ParseResult result = BlueprintTextParser.parse(0, 64, 0, sb.toString(), "預設", 200);
        assertFalse(result.valid());
        assertTrue(result.errorMessage().contains("超過上限"));
    }
}
