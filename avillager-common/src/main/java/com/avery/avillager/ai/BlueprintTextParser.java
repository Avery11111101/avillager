package com.avery.avillager.ai;

import com.avery.avillager.actions.HouseBlueprint;
import org.bukkit.Location;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 解析由 AI 產生並透過 Discord 上傳/讀取的建築藍圖文字：
 * - 支援 Markdown 程式碼區塊圍欄（自動剝除 ```）。
 * - 支援相對座標行：{@code BLOCK <dx> <dy> <dz> <material>} 或 {@code <dx> <dy> <dz> <material>}
 * - 支援逗號分隔：{@code dx,dy,dz,material}
 * - 支援既有單行 {@code HOUSE ...} 指令。
 */
public final class BlueprintTextParser {

    public static final int DEFAULT_MAX_BLOCKS = 50_000;

    public record ParseResult(
            boolean valid,
            String label,
            List<HouseBlueprint.PlannedBlock> blocks,
            String errorMessage
    ) {
    }

    private BlueprintTextParser() {
    }

    public static ParseResult parse(Location origin, String rawText, String fallbackLabel) {
        if (origin == null) {
            return new ParseResult(false, fallbackLabel, List.of(), "起點座標不可為 null。");
        }
        return parse(origin.getBlockX(), origin.getBlockY(), origin.getBlockZ(), rawText, fallbackLabel, DEFAULT_MAX_BLOCKS);
    }

    public static ParseResult parse(int originX, int originY, int originZ, String rawText, String fallbackLabel) {
        return parse(originX, originY, originZ, rawText, fallbackLabel, DEFAULT_MAX_BLOCKS);
    }

    public static ParseResult parse(int originX, int originY, int originZ, String rawText, String fallbackLabel, int maxBlocks) {
        if (rawText == null || rawText.isBlank()) {
            return new ParseResult(false, fallbackLabel, List.of(), "藍圖內容為空。");
        }
        if (maxBlocks <= 0) {
            return new ParseResult(false, fallbackLabel, List.of(), "藍圖方塊上限設定無效。");
        }

        List<HouseBlueprint.PlannedBlock> blocks = new ArrayList<>();
        String label = (fallbackLabel == null || fallbackLabel.isBlank()) ? "AI 藍圖建築" : fallbackLabel;
        String[] lines = rawText.split("\\r?\\n");
        int lineNum = 0;

        for (String rawLine : lines) {
            lineNum++;
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("//") || line.startsWith("```")) {
                continue;
            }

            if (line.toUpperCase().startsWith("NAME ")) {
                label = line.substring(5).trim();
                continue;
            }

            if (line.toUpperCase().startsWith("HOUSE ")) {
                CommandParser.ParsedCommand parsed = CommandParser.parse(line);
                if (!parsed.isValid()) {
                    return new ParseResult(false, label, List.of(), "第 " + lineNum + " 行 HOUSE 指令錯誤：" + parsed.errorMessage());
                }
                List<HouseBlueprint.PlannedBlock> generated = HouseBlueprint.generate(
                        originX, originY, originZ,
                        parsed.style(), parsed.width(), parsed.depth(), parsed.wallHeight(),
                        parsed.roofType(), parsed.material()
                );
                if (generated.size() > maxBlocks || blocks.size() > maxBlocks - generated.size()) {
                    return new ParseResult(false, label, List.of(),
                            "藍圖方塊數超過上限（" + maxBlocks + " 格），請縮小藍圖範圍。");
                }
                blocks.addAll(generated);
                label = "建造 " + parsed.style() + " 房屋（" + parsed.roofType() + "）";
                continue;
            }

            String normalized = line.replace(',', ' ');
            String[] tokens = normalized.split("\\s+");
            int offset = 0;
            if (tokens.length >= 5 && tokens[0].equalsIgnoreCase("BLOCK")) {
                offset = 1;
            }
            if (tokens.length - offset < 4) {
                continue;
            }

            Integer dx = parseInt(tokens[offset]);
            Integer dy = parseInt(tokens[offset + 1]);
            Integer dz = parseInt(tokens[offset + 2]);
            if (dx == null || dy == null || dz == null) {
                continue;
            }

            Material mat = resolveMaterial(tokens[offset + 3]);
            if (mat == null) {
                return new ParseResult(false, label, List.of(),
                        "第 " + lineNum + " 行有無效的方塊材質：" + tokens[offset + 3]);
            }

            if (blocks.size() >= maxBlocks) {
                return new ParseResult(false, label, List.of(),
                        "藍圖方塊數超過上限（" + maxBlocks + " 格），請縮小藍圖範圍。");
            }
            blocks.add(new HouseBlueprint.PlannedBlock(originX + dx, originY + dy, originZ + dz, mat));
        }

        if (blocks.isEmpty()) {
            return new ParseResult(false, label, List.of(),
                    "找不到有效的建築方塊資料。支援格式：`.litematic` 附件、`BLOCK <dx> <dy> <dz> <material>` 或 `HOUSE ...`。");
        }

        // 由下往上排序，確保地基優先建造
        blocks.sort(Comparator.comparingInt(HouseBlueprint.PlannedBlock::y)
                .thenComparingInt(HouseBlueprint.PlannedBlock::x)
                .thenComparingInt(HouseBlueprint.PlannedBlock::z));

        return new ParseResult(true, label, blocks, null);
    }

    private static Integer parseInt(String token) {
        try {
            return Integer.parseInt(token.trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static Material resolveMaterial(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        String cleaned = token.trim();
        if (cleaned.startsWith("minecraft:")) {
            cleaned = cleaned.substring("minecraft:".length());
        }
        Material mat = Material.matchMaterial(cleaned);
        if (mat == null) {
            return null;
        }
        try {
            return mat.isBlock() ? mat : null;
        } catch (IllegalStateException | LinkageError ignored) {
            return mat;
        }
    }
}
