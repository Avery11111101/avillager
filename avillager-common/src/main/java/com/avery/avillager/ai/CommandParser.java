package com.avery.avillager.ai;

import org.bukkit.Material;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 純 Java 指令解析器（不依賴 live Bukkit server），負責將 AI 回傳的短指令轉為結構化資料。
 */
public final class CommandParser {

    /**
     * 支援的短指令類型。
     */
    public enum CommandType {
        FOLLOW,
        STOP,
        PICKUP,
        MINE,
        FILL,
        HOUSE,
        UNKNOWN
    }

    /**
     * 單行指令解析結果。
     */
    public record ParsedCommand(
            CommandType type,
            Material material,
            String style,
            int width,
            int depth,
            int wallHeight,
            String roofType,
            String rawInput,
            String errorMessage
    ) {
        /**
         * @return 指令是否合法且無解析錯誤
         */
        public boolean isValid() {
            return type != CommandType.UNKNOWN && (errorMessage == null || errorMessage.isBlank());
        }
    }

    private static final String DEFAULT_HOUSE_STYLE = "cottage";
    private static final int DEFAULT_HOUSE_WIDTH = 9;
    private static final int DEFAULT_HOUSE_DEPTH = 7;
    private static final int DEFAULT_HOUSE_WALL_HEIGHT = 4;
    private static final String DEFAULT_HOUSE_ROOF_TYPE = "gable";
    private static final Material DEFAULT_HOUSE_MATERIAL = Material.OAK_PLANKS;

    private CommandParser() {
    }

    /**
     * 解析單行 AI 短指令。會自動忽略前後空白、反引號包裹與大小寫差異。
     *
     * @param rawInput 原始指令字串
     * @return 解析結果（失敗時 {@link ParsedCommand#isValid()} 為 {@code false} 且帶繁中錯誤訊息）
     */
    public static ParsedCommand parse(String rawInput) {
        String normalized = normalizeInput(rawInput);
        if (normalized.isEmpty()) {
            return error(CommandType.UNKNOWN, rawInput, "指令內容不可為空");
        }

        String[] tokens = normalized.split("\\s+");
        String keyword = tokens[0].toUpperCase(Locale.ROOT);

        return switch (keyword) {
            case "FOLLOW" -> new ParsedCommand(
                    CommandType.FOLLOW, null, null, 0, 0, 0, null, rawInput, null
            );
            case "STOP" -> new ParsedCommand(
                    CommandType.STOP, null, null, 0, 0, 0, null, rawInput, null
            );
            case "PICKUP" -> new ParsedCommand(
                    CommandType.PICKUP, null, null, 0, 0, 0, null, rawInput, null
            );
            case "MINE" -> parseMine(tokens, rawInput);
            case "FILL" -> parseFill(tokens, rawInput);
            case "HOUSE" -> parseHouse(tokens, rawInput);
            default -> error(CommandType.UNKNOWN, rawInput, "不支援的指令：" + tokens[0]);
        };
    }

    /**
     * 批次解析多行指令（預留給未來書與筆長格式指令）。
     * 會自動跳過空白行與以 {@code #} 開頭的註解行。
     *
     * @param multilineText 多行指令文字
     * @return 每條有效行的解析結果清單
     */
    public static List<ParsedCommand> parseBatch(String multilineText) {
        if (multilineText == null || multilineText.isBlank()) {
            return List.of();
        }

        String[] lines = multilineText.split("\\r?\\n");
        List<ParsedCommand> results = new ArrayList<>();
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            results.add(parse(trimmed));
        }
        return results;
    }

    private static ParsedCommand parseMine(String[] tokens, String rawInput) {
        if (tokens.length < 2) {
            return new ParsedCommand(
                    CommandType.MINE, null, null, 0, 0, 0, null, rawInput, null
            );
        }
        Material material = resolveBlockMaterial(tokens[1], false);
        if (material == null) {
            return error(CommandType.MINE, rawInput, "無效的挖掘方塊材質：" + tokens[1]);
        }
        return new ParsedCommand(
                CommandType.MINE, material, null, 0, 0, 0, null, rawInput, null
        );
    }

    private static ParsedCommand parseFill(String[] tokens, String rawInput) {
        if (tokens.length < 2) {
            return error(CommandType.FILL, rawInput, "FILL 指令缺少必填參數：<material>");
        }
        Material material = resolveBlockMaterial(tokens[1], true);
        if (material == null) {
            return error(CommandType.FILL, rawInput, "無效的填充方塊材質：" + tokens[1]);
        }
        return new ParsedCommand(
                CommandType.FILL, material, null, 0, 0, 0, null, rawInput, null
        );
    }

    private static ParsedCommand parseHouse(String[] tokens, String rawInput) {
        String style = (tokens.length >= 2) ? tokens[1].toLowerCase(Locale.ROOT) : DEFAULT_HOUSE_STYLE;

        int width = DEFAULT_HOUSE_WIDTH;
        if (tokens.length >= 3) {
            Integer parsed = parsePositiveInt(tokens[2]);
            if (parsed == null) {
                return error(CommandType.HOUSE, rawInput, "房屋寬度必須為正整數：" + tokens[2]);
            }
            width = parsed;
        }

        int depth = DEFAULT_HOUSE_DEPTH;
        if (tokens.length >= 4) {
            Integer parsed = parsePositiveInt(tokens[3]);
            if (parsed == null) {
                return error(CommandType.HOUSE, rawInput, "房屋深度必須為正整數：" + tokens[3]);
            }
            depth = parsed;
        }

        int wallHeight = DEFAULT_HOUSE_WALL_HEIGHT;
        if (tokens.length >= 5) {
            Integer parsed = parsePositiveInt(tokens[4]);
            if (parsed == null) {
                return error(CommandType.HOUSE, rawInput, "牆高必須為正整數：" + tokens[4]);
            }
            wallHeight = parsed;
        }

        String roofType = (tokens.length >= 6) ? tokens[5].toLowerCase(Locale.ROOT) : DEFAULT_HOUSE_ROOF_TYPE;

        Material material = DEFAULT_HOUSE_MATERIAL;
        if (tokens.length >= 7) {
            material = resolveBlockMaterial(tokens[6], false);
            if (material == null) {
                return error(CommandType.HOUSE, rawInput, "無效的房屋建材方塊：" + tokens[6]);
            }
        }

        return new ParsedCommand(
                CommandType.HOUSE, material, style, width, depth, wallHeight, roofType, rawInput, null
        );
    }

    private static String normalizeInput(String rawInput) {
        if (rawInput == null) {
            return "";
        }
        String trimmed = rawInput.trim();
        // 剝除前後成對的反引號（支援單反引號與三反引號包裹）
        while (trimmed.length() >= 2 && trimmed.startsWith("`") && trimmed.endsWith("`")) {
            trimmed = trimmed.substring(1, trimmed.length() - 1).trim();
        }
        return trimmed;
    }

    private static Material resolveBlockMaterial(String token, boolean allowAir) {
        if (token == null || token.isBlank()) {
            return null;
        }
        Material material = Material.matchMaterial(token.trim());
        if (material == null) {
            return null;
        }
        boolean isAir = (material == Material.AIR
                || material == Material.CAVE_AIR
                || material == Material.VOID_AIR);
        if (!allowAir && isAir) {
            return null;
        }
        if (!isBlockSafe(material)) {
            return null;
        }
        return material;
    }

    /**
     * 判斷 Material 是否為方塊。
     * 在 Paper 執行期優先使用 {@link Material#isBlock()}；
     * 若處於無 live server 的純單元測試環境（RegistryAccess 尚未初始化），則改以常見非方塊特徵過濾。
     */
    private static boolean isBlockSafe(Material material) {
        try {
            return material.isBlock();
        } catch (IllegalStateException | LinkageError ignored) {
            return !looksLikeNonBlockItem(material.name());
        }
    }

    private static boolean looksLikeNonBlockItem(String name) {
        return name.endsWith("_SWORD")
                || name.endsWith("_PICKAXE")
                || name.endsWith("_AXE")
                || name.endsWith("_SHOVEL")
                || name.endsWith("_HOE")
                || name.endsWith("_HELMET")
                || name.endsWith("_CHESTPLATE")
                || name.endsWith("_LEGGINGS")
                || name.endsWith("_BOOTS")
                || name.endsWith("_INGOT")
                || name.endsWith("_NUGGET")
                || name.endsWith("_BOTTLE")
                || name.endsWith("_BUCKET")
                || name.endsWith("_SPAWN_EGG")
                || name.equals("APPLE")
                || name.equals("BREAD")
                || name.equals("STICK")
                || name.equals("DIAMOND")
                || name.equals("EMERALD")
                || name.equals("COAL")
                || name.equals("SHEARS")
                || name.equals("BOW")
                || name.equals("CROSSBOW")
                || name.equals("BOOK")
                || name.equals("PAPER")
                || name.equals("FEATHER");
    }

    private static Integer parsePositiveInt(String token) {
        try {
            int value = Integer.parseInt(token.trim());
            return (value > 0) ? value : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static ParsedCommand error(CommandType type, String rawInput, String message) {
        return new ParsedCommand(type, null, null, 0, 0, 0, null, rawInput, message);
    }
}
