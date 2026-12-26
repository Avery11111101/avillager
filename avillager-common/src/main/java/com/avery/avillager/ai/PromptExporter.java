package com.avery.avillager.ai;

import com.avery.avillager.core.BlockRegion;
import com.avery.avillager.core.BotInstance;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.ItemStack;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 將隨從目前狀態、選區與虛擬背包整理為可一鍵複製的 AI 提示詞。
 */
public final class PromptExporter {

    private PromptExporter() {
    }

    /**
     * 產生包含完整上下文的 AI 提示詞純文字。
     *
     * @param bot 目標隨從實例
     * @return 可直接貼給 AI 的繁體中文提示詞
     */
    public static String buildPromptText(BotInstance bot) {
        Objects.requireNonNull(bot, "隨從實例不可為 null");

        StringBuilder sb = new StringBuilder();
        sb.append("你是 Minecraft 聰明村民隨從的指令助理。請根據以下現況，規劃下一步行動。\n\n");

        sb.append("【隨從狀態】\n");
        sb.append("- 模式：").append(bot.getMode().getDisplayName()).append('\n');
        sb.append("- 狀態：").append(bot.getStatusText()).append('\n');
        sb.append("- 座標：").append(formatLocation(bot.getEntity())).append('\n');

        sb.append("\n【選區範圍】\n");
        sb.append("- ").append(formatRegionSummary(bot)).append('\n');

        sb.append("\n【隨從背包（27 格）】\n");
        sb.append("- ").append(formatInventorySummary(bot.getInventoryContents())).append('\n');

        sb.append("\n【回覆格式要求】\n");
        sb.append("請只輸出一行短指令，不要加上多餘說明或 Markdown 程式碼區塊：\n");
        sb.append("- FOLLOW（跟隨主人）\n");
        sb.append("- STOP（停止目前任務）\n");
        sb.append("- MINE [material]（挖掘選區方塊，可選指定材質）\n");
        sb.append("- FILL <material>（以指定方塊填滿選區）\n");
        sb.append("- HOUSE <style> <width> <depth> <wallHeight> <roofType> <material>（依參數建造房屋）\n");
        sb.append("範例：HOUSE cottage 9 7 4 gable oak_planks");

        return sb.toString();
    }

    /**
     * 建立可於聊天欄點擊複製提示詞的 Adventure 訊息元件。
     *
     * @param bot 目標隨從實例
     * @return 具備點擊複製與懸停說明的 Component
     */
    public static Component createCopyComponent(BotInstance bot) {
        String promptText = buildPromptText(bot);
        return Component.text("[點此複製 AI 提示詞]", NamedTextColor.AQUA, TextDecoration.BOLD)
                .clickEvent(ClickEvent.copyToClipboard(promptText))
                .hoverEvent(HoverEvent.showText(
                        Component.text("點擊將隨從狀態、選區與背包資訊複製到剪貼簿", NamedTextColor.GRAY)
                ));
    }

    private static String formatLocation(LivingEntity entity) {
        if (entity == null) {
            return "實體離線或尚未載入";
        }
        Location loc = entity.getLocation();
        String worldName = (loc.getWorld() != null) ? loc.getWorld().getName() : "unknown";
        return String.format(Locale.ROOT, "X=%d, Y=%d, Z=%d (%s)",
                loc.getBlockX(), loc.getBlockY(), loc.getBlockZ(), worldName);
    }

    private static String formatRegionSummary(BotInstance bot) {
        BlockRegion region = bot.getRegion();
        if (region != null) {
            return region.formatSummary()
                    + "（尺寸 " + region.getSizeX() + "x" + region.getSizeY() + "x" + region.getSizeZ() + "）";
        }
        Location pos1 = bot.getPos1();
        Location pos2 = bot.getPos2();
        if (pos1 == null && pos2 == null) {
            return "尚未設定選區（pos1 / pos2 皆未指定）";
        }
        if (pos1 != null && pos2 == null) {
            return "僅設定 pos1=" + formatPoint(pos1) + "，尚未設定 pos2";
        }
        if (pos1 == null) {
            return "僅設定 pos2=" + formatPoint(pos2) + "，尚未設定 pos1";
        }
        return "pos1 與 pos2 位於不同世界（pos1=" + formatPoint(pos1) + "，pos2=" + formatPoint(pos2) + "）";
    }

    private static String formatPoint(Location loc) {
        return "(" + loc.getBlockX() + "," + loc.getBlockY() + "," + loc.getBlockZ() + ")";
    }

    private static String formatInventorySummary(ItemStack[] contents) {
        if (contents == null || contents.length == 0) {
            return "空背包";
        }

        Map<Material, Integer> counts = new EnumMap<>(Material.class);
        for (ItemStack item : contents) {
            if (item == null || item.getAmount() <= 0) {
                continue;
            }
            Material type = item.getType();
            if (type.isAir()) {
                continue;
            }
            counts.merge(type, item.getAmount(), Integer::sum);
        }

        if (counts.isEmpty()) {
            return "空背包";
        }

        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (Map.Entry<Material, Integer> entry : counts.entrySet()) {
            if (!first) {
                sb.append(", ");
            }
            sb.append(entry.getKey().name().toLowerCase(Locale.ROOT))
                    .append(" x")
                    .append(entry.getValue());
            first = false;
        }
        return sb.toString();
    }
}
