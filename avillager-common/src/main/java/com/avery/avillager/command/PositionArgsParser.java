package com.avery.avillager.command;

import java.util.Locale;

/**
 * 解析 /avillager pos1 與 /avillager pos2 的子參數：
 * - 無參數：取玩家腳下方塊
 * - h 開頭（如 h、hit、here、head）：取玩家準心看著的方塊
 * - <x> <y> <z>：指定整數或相對座標（支援 ~、~5、~-2）
 */
public final class PositionArgsParser {

    public static final int MAX_TARGET_DISTANCE = 120;

    private PositionArgsParser() {
    }

    public enum Mode {
        FOOT,
        TARGET_BLOCK,
        COORDINATES,
        INVALID
    }

    public record ParseResult(Mode mode, int x, int y, int z, String errorMessage) {
        public boolean isValid() {
            return mode != Mode.INVALID;
        }
    }

    public static ParseResult parse(String[] posArgs, int baseX, int baseY, int baseZ) {
        if (posArgs == null || posArgs.length == 0) {
            return new ParseResult(Mode.FOOT, baseX, baseY, baseZ, null);
        }

        if (posArgs.length == 1 && posArgs[0].toLowerCase(Locale.ROOT).startsWith("h")) {
            return new ParseResult(Mode.TARGET_BLOCK, 0, 0, 0, null);
        }

        if (posArgs.length == 3) {
            Integer x = parseCoord(posArgs[0], baseX);
            Integer y = parseCoord(posArgs[1], baseY);
            Integer z = parseCoord(posArgs[2], baseZ);
            if (x == null || y == null || z == null) {
                return new ParseResult(
                        Mode.INVALID, 0, 0, 0,
                        "座標格式錯誤，請輸入整數或相對座標（例如：100 64 -20 或 ~ ~1 ~-3）。"
                );
            }
            return new ParseResult(Mode.COORDINATES, x, y, z, null);
        }

        return new ParseResult(
                Mode.INVALID, 0, 0, 0,
                "參數格式錯誤！用法：pos1/pos2（腳下）、pos1/pos2 h...（看著的方塊）或 pos1/pos2 <x> <y> <z>。"
        );
    }

    private static Integer parseCoord(String token, int base) {
        if (token == null || token.isBlank()) {
            return null;
        }
        String trimmed = token.trim();
        try {
            if (trimmed.startsWith("~")) {
                String offset = trimmed.substring(1);
                if (offset.isEmpty()) {
                    return base;
                }
                return base + Integer.parseInt(offset);
            }
            return Integer.parseInt(trimmed);
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
