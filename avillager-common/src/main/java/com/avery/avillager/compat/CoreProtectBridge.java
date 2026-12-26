package com.avery.avillager.compat;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.logging.Logger;

/**
 * CoreProtect 軟相依橋接層（純反射呼叫，無需在編譯期引入外部依賴）。
 * 所有村民放置與破壞方塊的動作會以 {@code #avillager:<玩家名>} 記錄，供 {@code /co i} 查詢。
 */
public final class CoreProtectBridge {

    private final Logger logger;
    private Object api;
    private Method logPlacementMethod;
    private Method logRemovalMethod;
    private boolean available;

    public CoreProtectBridge(Logger logger) {
        this.logger = logger;
        hook();
    }

    public void hook() {
        Plugin cpPlugin = Bukkit.getPluginManager().getPlugin("CoreProtect");
        if (cpPlugin == null || !cpPlugin.isEnabled()) {
            this.available = false;
            return;
        }
        try {
            Method getApi = cpPlugin.getClass().getMethod("getAPI");
            Object apiInstance = getApi.invoke(cpPlugin);
            if (apiInstance == null) {
                this.available = false;
                return;
            }
            Method isEnabled = apiInstance.getClass().getMethod("isEnabled");
            if (!Boolean.TRUE.equals(isEnabled.invoke(apiInstance))) {
                this.available = false;
                return;
            }
            this.api = apiInstance;
            this.logPlacementMethod = apiInstance.getClass().getMethod(
                    "logPlacement", String.class, Location.class, Material.class, BlockData.class
            );
            this.logRemovalMethod = apiInstance.getClass().getMethod(
                    "logRemoval", String.class, Location.class, Material.class, BlockData.class
            );
            this.available = true;
            if (logger != null) {
                logger.info("已成功掛鉤 CoreProtect，隨從方塊變更將寫入 /co i 紀錄。");
            }
        } catch (ReflectiveOperationException ex) {
            this.available = false;
            if (logger != null) {
                logger.warning("CoreProtect 掛鉤失敗：" + ex.getMessage());
            }
        }
    }

    public boolean isAvailable() {
        return available && api != null;
    }

    /**
     * 記錄村民放置方塊。
     */
    public void logPlacement(String ownerName, Location location, Material material, BlockData blockData) {
        if (!isAvailable() || location == null || material == null) {
            return;
        }
        try {
            logPlacementMethod.invoke(api, formatActorName(ownerName), location, material, blockData);
        } catch (ReflectiveOperationException ex) {
            if (logger != null) {
                logger.warning("CoreProtect logPlacement 呼叫失敗：" + ex.getMessage());
            }
        }
    }

    /**
     * 記錄村民破壞方塊。
     */
    public void logRemoval(String ownerName, Location location, Material material, BlockData blockData) {
        if (!isAvailable() || location == null || material == null) {
            return;
        }
        try {
            logRemovalMethod.invoke(api, formatActorName(ownerName), location, material, blockData);
        } catch (ReflectiveOperationException ex) {
            if (logger != null) {
                logger.warning("CoreProtect logRemoval 呼叫失敗：" + ex.getMessage());
            }
        }
    }

    public static String formatActorName(String ownerName) {
        String safe = (ownerName == null || ownerName.isBlank()) ? "unknown" : ownerName;
        return "#avillager:" + safe;
    }
}
