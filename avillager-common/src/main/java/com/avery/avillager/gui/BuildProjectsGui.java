package com.avery.avillager.gui;

import com.avery.avillager.core.BotInstance;
import com.avery.avillager.core.BotManager;
import com.avery.avillager.core.BuildJob;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 建築專案列表子頁面：
 * 所有建築專案會一直保留（包含各自固定的起始點），直到使用者手動 Shift + 左鍵 移除。
 */
public class BuildProjectsGui implements InventoryHolder {

    public static final int MAX_PROJECT_SLOTS = 45;
    public static final int SLOT_INFO = 49;
    public static final int SLOT_BACK = 53;

    private final UUID ownerUuid;
    private final @Nullable BotInstance bot;
    private final BotManager botManager;
    private final Inventory inventory;
    private final Map<Integer, UUID> slotToProjectId = new HashMap<>();

    public BuildProjectsGui(UUID ownerUuid, @Nullable BotInstance bot, BotManager botManager) {
        this.ownerUuid = ownerUuid;
        this.bot = bot;
        this.botManager = botManager;
        this.inventory = org.bukkit.Bukkit.createInventory(this, 54, Component.text("聰明的村名 - 建築專案列表"));
        populateItems();
    }

    private void populateItems() {
        ItemStack filler = buildButton(Material.GRAY_STAINED_GLASS_PANE, " ", NamedTextColor.DARK_GRAY, List.of());
        for (int i = MAX_PROJECT_SLOTS; i < inventory.getSize(); i++) {
            inventory.setItem(i, filler);
        }

        List<BuildJob> projects = botManager.getBuildProjects(ownerUuid);
        BuildJob active = botManager.getBuildJob(ownerUuid);

        int slot = 0;
        for (BuildJob job : projects) {
            if (slot >= MAX_PROJECT_SLOTS) {
                break;
            }
            boolean isActive = (active != null && active.getJobId().equals(job.getJobId()));
            Material icon = job.isCompleted()
                    ? Material.EMERALD_BLOCK
                    : (isActive ? Material.BRICKS : Material.OAK_PLANKS);
            NamedTextColor titleColor = isActive
                    ? NamedTextColor.GOLD
                    : (job.isCompleted() ? NamedTextColor.GREEN : NamedTextColor.WHITE);
            String titlePrefix = isActive ? "[目前選中] " : "";

            inventory.setItem(slot, buildButton(
                    icon,
                    titlePrefix + job.getLabel(),
                    titleColor,
                    List.of(
                            "狀態：" + job.getStatusLabel(),
                            "固定起點：" + job.formatOrigin(),
                            "進度：" + job.formatProgress() + " 格｜協作：" + job.getActiveWorkerCount() + " 隻",
                            "左鍵：切換為目前管理專案",
                            "Shift + 左鍵：手動移除此專案"
                    )
            ));
            slotToProjectId.put(slot, job.getJobId());
            slot++;
        }

        inventory.setItem(SLOT_INFO, buildButton(
                Material.BOOK,
                "已保留專案數：" + projects.size(),
                NamedTextColor.AQUA,
                List.of(
                        "每個建築會保存各自固定起始點",
                        "完成後不會自動刪除，需手動移除"
                )
        ));

        inventory.setItem(SLOT_BACK, buildButton(
                Material.ARROW,
                "返回藍圖管理面板",
                NamedTextColor.GRAY,
                List.of("回到聰明的村名建築與藍圖管理")
        ));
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
    public UUID getProjectIdAtSlot(int slot) { return slotToProjectId.get(slot); }

    @Override
    public @NotNull Inventory getInventory() { return inventory; }

    public static void open(Player player, @Nullable BotInstance bot, BotManager botManager) {
        UUID owner = (bot != null) ? bot.getOwnerUuid() : player.getUniqueId();
        player.openInventory(new BuildProjectsGui(owner, bot, botManager).getInventory());
    }
}
