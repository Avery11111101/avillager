package com.avery.avillager.ai;

import com.avery.avillager.actions.HouseBlueprint;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class LitematicParserTest {

    @Test
    void detectsLitematicFileNamesWithQueryParams() {
        assertTrue(LitematicParser.isLitematicFileName("12-26.litematic"));
        assertTrue(LitematicParser.isLitematicFileName("https://cdn.discordapp.com/attachments/1/2/12-26.litematic?ex=abc&is=def&hm=ghi"));
        assertTrue(LitematicParser.isLitematicFileName("house.LITEMATIC#frag"));
        assertFalse(LitematicParser.isLitematicFileName("blueprint.txt"));
        assertFalse(LitematicParser.isLitematicFileName(null));
    }

    @Test
    void parsesBasicGzippedLitematicAndAlignsOrigin() throws IOException {
        // 2x2x2 region: palette = [air, cobblestone, oak_planks], bitsPerEntry = 2
        int[] indices = new int[]{
                1, 0, // y=0, z=0, x=0..1 -> cobblestone at (0,0,0)
                0, 2, // y=0, z=1, x=0..1 -> oak_planks at (1,0,1)
                0, 0, // y=1, z=0
                1, 0  // y=1, z=1, x=0 -> cobblestone at (0,1,1)
        };
        byte[] nbt = buildLitematic(
                "測試小屋",
                5, 10, -3,
                2, 2, 2,
                List.of("minecraft:air", "minecraft:cobblestone", "minecraft:oak_planks"),
                indices
        );

        assertTrue(NbtReader.isGzip(nbt));
        BlueprintTextParser.ParseResult result = LitematicParser.parse(100, 64, 200, nbt, "12-26.litematic");
        assertTrue(result.valid(), result.errorMessage());
        assertEquals("測試小屋", result.label());
        assertEquals(3, result.blocks().size());

        assertEquals(new HouseBlueprint.PlannedBlock(100, 64, 200, Material.COBBLESTONE), result.blocks().get(0));
        assertEquals(new HouseBlueprint.PlannedBlock(101, 64, 201, Material.OAK_PLANKS), result.blocks().get(1));
        assertEquals(new HouseBlueprint.PlannedBlock(100, 65, 201, Material.COBBLESTONE), result.blocks().get(2));
    }

    @Test
    void handlesNegativeRegionSizeAndCrossLongBitPacking() throws IOException {
        // 5 palette entries -> bitsPerEntry = 3; 25 blocks -> 75 bits (crosses 64-bit boundary at index 21)
        List<String> palette = List.of(
                "minecraft:air",
                "minecraft:stone",
                "minecraft:oak_planks",
                "minecraft:spruce_planks",
                "minecraft:cobblestone"
        );
        int[] indices = new int[25];
        indices[0] = 1;  // stone at local (0,0,0)
        indices[21] = 4; // cobblestone spanning bits 63..65
        indices[22] = 3; // spruce_planks in second long

        byte[] nbt = buildLitematic(
                "負尺寸測試",
                10, 70, 10,
                -5, 1, -5,
                palette,
                indices
        );

        BlueprintTextParser.ParseResult result = LitematicParser.parse(0, 64, 0, nbt, "neg.litematic");
        assertTrue(result.valid(), result.errorMessage());
        assertEquals(3, result.blocks().size());
        assertEquals(Material.STONE, result.blocks().get(0).material());
        assertEquals(64, result.blocks().get(0).y());
        assertTrue(result.blocks().stream().anyMatch(b -> b.material() == Material.COBBLESTONE));
        assertTrue(result.blocks().stream().anyMatch(b -> b.material() == Material.SPRUCE_PLANKS));
    }

    @Test
    void rejectsEmptyOrCorruptInput() {
        assertFalse(LitematicParser.parse(0, 64, 0, new byte[0], "empty.litematic").valid());
        assertFalse(LitematicParser.parse(0, 64, 0, new byte[]{1, 2, 3, 4}, "bad.litematic").valid());
    }

    @Test
    void rejectsGzipBombOverDecompressedLimit() throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(baos);
             DataOutputStream out = new DataOutputStream(gzip)) {
            out.writeByte(NbtReader.TAG_COMPOUND);
            out.writeUTF("");
            out.writeByte(NbtReader.TAG_BYTE_ARRAY);
            out.writeUTF("Big");
            // 寫入超過 32 MB 的位元組串流，驗證外層計數串流能於中途立即中斷
            int totalBytes = 33 * 1024 * 1024;
            out.writeInt(totalBytes);
            byte[] chunk = new byte[65536];
            for (int written = 0; written < totalBytes; written += chunk.length) {
                out.write(chunk, 0, Math.min(chunk.length, totalBytes - written));
            }
            out.writeByte(NbtReader.TAG_END);
        }
        assertThrows(IOException.class, () -> NbtReader.readRootCompound(baos.toByteArray()));
    }

    @Test
    void rejectsMinValueSizeAndExcessiveRegionVolume() throws IOException {
        byte[] minValNbt = buildLitematic(
                "溢位測試",
                0, 0, 0,
                Integer.MIN_VALUE, 2, 2,
                List.of("minecraft:air", "minecraft:stone"),
                new int[]{1}
        );
        BlueprintTextParser.ParseResult minResult = LitematicParser.parse(0, 64, 0, minValNbt, "min.litematic");
        assertFalse(minResult.valid());
        assertTrue(minResult.errorMessage().contains("溢位"));

        byte[] hugeVolNbt = buildLitematic(
                "超大體積測試",
                0, 0, 0,
                1000, 1000, 1,
                List.of("minecraft:air", "minecraft:stone"),
                new int[]{1}
        );
        BlueprintTextParser.ParseResult volResult = LitematicParser.parse(0, 64, 0, hugeVolNbt, "huge.litematic");
        assertFalse(volResult.valid());
        assertTrue(volResult.errorMessage().contains("上限"));
    }

    private static byte[] buildLitematic(
            String name,
            int posX, int posY, int posZ,
            int sizeX, int sizeY, int sizeZ,
            List<String> palette,
            int[] blockIndices
    ) throws IOException {
        int bitsPerEntry = Math.max(2, 32 - Integer.numberOfLeadingZeros(palette.size() - 1));
        int totalBits = blockIndices.length * bitsPerEntry;
        int longCount = (totalBits + 63) / 64;
        long[] packed = new long[longCount];
        long mask = (1L << bitsPerEntry) - 1L;
        for (int i = 0; i < blockIndices.length; i++) {
            long bitOffset = (long) i * bitsPerEntry;
            int startLong = (int) (bitOffset >>> 6);
            int startBit = (int) (bitOffset & 63L);
            long val = blockIndices[i] & mask;
            packed[startLong] |= (val << startBit);
            if (startBit + bitsPerEntry > 64) {
                packed[startLong + 1] |= (val >>> (64 - startBit));
            }
        }

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(baos);
             DataOutputStream out = new DataOutputStream(gzip)) {
            // Root Compound
            out.writeByte(NbtReader.TAG_COMPOUND);
            out.writeUTF("");

            // Metadata
            out.writeByte(NbtReader.TAG_COMPOUND);
            out.writeUTF("Metadata");
            writeString(out, "Name", name);
            out.writeByte(NbtReader.TAG_END);

            // Regions
            out.writeByte(NbtReader.TAG_COMPOUND);
            out.writeUTF("Regions");

            // Single region "main"
            out.writeByte(NbtReader.TAG_COMPOUND);
            out.writeUTF("main");

            writeVec3(out, "Position", posX, posY, posZ);
            writeVec3(out, "Size", sizeX, sizeY, sizeZ);

            // BlockStatePalette
            out.writeByte(NbtReader.TAG_LIST);
            out.writeUTF("BlockStatePalette");
            out.writeByte(NbtReader.TAG_COMPOUND);
            out.writeInt(palette.size());
            for (String matName : palette) {
                writeString(out, "Name", matName);
                out.writeByte(NbtReader.TAG_END);
            }

            // BlockStates
            out.writeByte(NbtReader.TAG_LONG_ARRAY);
            out.writeUTF("BlockStates");
            out.writeInt(packed.length);
            for (long l : packed) {
                out.writeLong(l);
            }

            out.writeByte(NbtReader.TAG_END); // end region
            out.writeByte(NbtReader.TAG_END); // end Regions
            out.writeByte(NbtReader.TAG_END); // end root
        }
        return baos.toByteArray();
    }

    private static void writeVec3(DataOutputStream out, String key, int x, int y, int z) throws IOException {
        out.writeByte(NbtReader.TAG_COMPOUND);
        out.writeUTF(key);
        writeInt(out, "x", x);
        writeInt(out, "y", y);
        writeInt(out, "z", z);
        out.writeByte(NbtReader.TAG_END);
    }

    private static void writeInt(DataOutputStream out, String key, int value) throws IOException {
        out.writeByte(NbtReader.TAG_INT);
        out.writeUTF(key);
        out.writeInt(value);
    }

    private static void writeString(DataOutputStream out, String key, String value) throws IOException {
        out.writeByte(NbtReader.TAG_STRING);
        out.writeUTF(key);
        out.writeUTF(value);
    }
}
