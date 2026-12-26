package com.avery.avillager.gui;

import com.avery.avillager.core.BotInstance;
import com.avery.avillager.core.BotManager;
import com.avery.avillager.core.BuildJob;
import com.avery.avillager.core.MineJob;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 協作大量派出子頁面：
 * 針對同一個建築專案（BUILD）或挖掘選區（MINE）一次大量派出隨從協作。
 */
public class CoopDispatchGui implements InventoryHolder {

    public enum TargetType {
        BUILD,
        MINE
    }

    public static final int SLOT_STATUS = 4;
    public static final int SLOT_DISPATCH_1 = 10;
    public static final int SLOT_DISPATCH_3 = 11;
    public static final int SLOT_DISPATCH_5 = 12;
    public static final int SLOT_DISPATCH_10 = 13;
    public static final int SLOT_DISPATCH_ALL = 15;
    public static final int SLOT_STOP_ALL = 22;
    public static final int SLOT_BACK = 26;

    private final UUID ownerUuid;
    private final @Nullable BotInstance bot;
    private final BotManager botManager;
    private final TargetType targetType;
    private final Inventory inventory;

    public CoopDispatchGui(UUID ownerUuid, @Nullable BotInstance bot, BotManager botManager, TargetType targetType) {
        this.ownerUuid = ownerUuid;
        this.bot = bot;
        this.botManager = botManager;
        this.targetType = targetType;
        String modeLabel = (targetType == TargetType.BUILD) ? "建築協作派出" : "挖掘協作派出";
        this.inventory = Bukkit.createInventory(this, 27, Component.text("聰明的村名 - " + modeLabel));
        populateItems();
    }

    private void populateItems() {
        ItemStack filler = buildButton(Material.GRAY_STAINED_GLASS_PANE, " ", NamedTextColor.DARK_GRAY, List.of());
        for (int i = 0; i < inventory.getSize(); i++) {
            inventory.setItem(i, filler);
        }

        int ownedCount = botManager.getBotsByOwner(ownerUuid).size();
        int maxCount = botManager.getConfig().getMaxBotsPerPlayer();
        String targetLabel;
        int workerCount;
        if (targetType == TargetType.BUILD) {
            BuildJob job = botManager.getBuildJob(ownerUuid);
            targetLabel = (job == null) ? "尚未選擇建築專案" : job.getLabel() + "（" + job.formatOrigin() + "）";
            workerCount = (job == null) ? 0 : job.getActiveWorkerCount();
        } else {
            MineJob job = botManager.getMineJob(ownerUuid);
            targetLabel = (job == null) ? "尚未建立挖掘任務" : job.formatLabel();
            workerCount = (job == null) ? 0 : job.getActiveWorkerCount();
        }

        inventory.setItem(SLOT_STATUS, buildButton(
                Material.BELL,
                "目標：" + targetLabel,
                NamedTextColor.GOLD,
                List.of(
                        "目前協作中：" + workerCount + " 隻",
                        "你目前擁有：" + ownedCount + " 隻（一般上限：" + maxCount + "，管理員無限制）",
                        "派出時會先調度閒置隨從，不足再自動召喚"
                )
        ));

        inventory.setItem(SLOT_DISPATCH_1, buildDispatchButton(1, Material.LIME_CONCRETE));
        inventory.setItem(SLOT_DISPATCH_3, buildDispatchButton(3, Material.GREEN_CONCRETE));
        inventory.setItem(SLOT_DISPATCH_5, buildDispatchButton(5, Material.CYAN_CONCRETE));
        inventory.setItem(SLOT_DISPATCH_10, buildDispatchButton(10, Material.LIGHT_BLUE_CONCRETE));

        inventory.setItem(SLOT_DISPATCH_ALL, buildButton(
                Material.BEACON,
                "派出全部現有隨從加入",
                NamedTextColor.AQUA,
                List.of("將你名下所有未參與的隨從", "全部調派至目前任務一同協作")
        ));

        inventory.setItem(SLOT_STOP_ALL, buildButton(
                Material.RED_CONCRETE,
                "停止此任務所有協作隨從",
                NamedTextColor.RED,
                List.of("讓所有正在執行此任務的隨從停止待命", "進度與專案會完整保留")
        ));

        inventory.setItem(SLOT_BACK, buildButton(
                Material.ARROW,
                targetType == TargetType.BUILD ? "返回藍圖管理面板" : "返回選區管理面板",
                NamedTextColor.GRAY,
                List.of("回到上一頁")
        ));
    }

    private ItemStack buildDispatchButton(int count, Material material) {
        return buildButton(
                material,
                "派出 +" + count + " 隻協作隨從",
                NamedTextColor.GREEN,
                List.of("優先調度現有閒置隨從", "數量不足時自動補充召喚")
        );
    }

    private ItemStack buildButton(Material material, String name, NamedTextColor color, List<String> loreLines) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text(name, color));
            List<Component> lore = new ArrayList<>();
            for (String line : loreLines) {
                lore.add(Component.text(line, NamedTextColor.GRAY));
            }
            meta.lore(lore);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    public UUID getOwnerUuid() { return ownerUuid; }
    public @Nullable BotInstance getBot() { return bot; }
    public TargetType getTargetType() { return targetType; }

    @Override
    public @NotNull Inventory getInventory() { return inventory; }

    public static void open(Player player, @Nullable BotInstance bot, BotManager botManager, TargetType targetType) {
        UUID owner = (bot != null) ? bot.getOwnerUuid() : player.getUniqueId();
        player.openInventory(new CoopDispatchGui(owner, bot, botManager, targetType).getInventory());
    }
}
