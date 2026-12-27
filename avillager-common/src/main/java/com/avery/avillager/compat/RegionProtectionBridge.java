package com.avery.avillager.compat;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.logging.Logger;

/**
 * 領地與世界保護權限檢查橋接層：
 * 先依序驗證「擁有者玩家」是否具備破壞/放置權限，再限制村民能否執行動作。
 * 支援 WorldGuard、Residence（純反射軟相依）與可選的 Bukkit 事件模擬檢查。
 */
public final class RegionProtectionBridge {

    private static final long REFLECTION_WARN_INTERVAL_MS = 60_000L;

    private final Logger logger;
    private long lastWgWarnTimeMs = 0L;
    private long lastResWarnTimeMs = 0L;
    private boolean worldGuardAvailable;
    private Object worldGuardPlugin;
    private Method wgCreateQuery;
    private Method wgWrapPlayer;
    private Method wgTestPlace;
    private Method wgTestBreak;
    private Method wgTestBuild;
    private WgMode wgMode = WgMode.NONE;

    private enum WgMode {
        NONE,
        PLAYER_BLOCK,
        PLAYER_LOC_MAT,
        TEST_BUILD_PLAYER,
        TEST_BUILD_LOCAL_PLAYER
    }

    private boolean residenceAvailable;
    private Object residenceManager;
    private Method resGetByLoc;
    private Method resGetPermissions;

    private boolean checkBukkitEvents;

    public RegionProtectionBridge(Logger logger, boolean checkBukkitEvents) {
        this.logger = logger;
        this.checkBukkitEvents = checkBukkitEvents;
        hookWorldGuard();
        hookResidence();
    }

    public void setCheckBukkitEvents(boolean checkBukkitEvents) {
        this.checkBukkitEvents = checkBukkitEvents;
    }

    private void hookWorldGuard() {
        Plugin wg = Bukkit.getPluginManager().getPlugin("WorldGuard");
        if (wg == null || !wg.isEnabled()) {
            return;
        }
        try {
            this.worldGuardPlugin = wg;
            this.wgCreateQuery = wg.getClass().getMethod("createProtectionQuery");
            Object query = wgCreateQuery.invoke(wg);
            Class<?> queryClass = query.getClass();

            // 1. WorldGuard 7.x 常用簽章：testBuild(Location, Player)
            Method testBuildPlayer = findMethod(queryClass, "testBuild", Location.class, Player.class);
            if (testBuildPlayer != null) {
                this.wgTestBuild = testBuildPlayer;
                this.wgMode = WgMode.TEST_BUILD_PLAYER;
                this.worldGuardAvailable = true;
                if (logger != null) {
                    logger.info("已成功掛鉤 WorldGuard 區域權限檢查（testBuild/Player）。");
                }
                return;
            }

            // 2. WorldGuard 7.x 核心簽章：testBuild(Location, LocalPlayer)
            Method wrapPlayer = findMethod(wg.getClass(), "wrapPlayer", Player.class);
            if (wrapPlayer != null) {
                for (Method m : queryClass.getMethods()) {
                    if (m.getName().equals("testBuild") && m.getParameterCount() == 2
                            && m.getParameterTypes()[0] == Location.class) {
                        this.wgWrapPlayer = wrapPlayer;
                        this.wgTestBuild = m;
                        this.wgMode = WgMode.TEST_BUILD_LOCAL_PLAYER;
                        this.worldGuardAvailable = true;
                        if (logger != null) {
                            logger.info("已成功掛鉤 WorldGuard 區域權限檢查（testBuild/LocalPlayer）。");
                        }
                        return;
                    }
                }
            }

            // 3. WorldGuard 舊版簽章：testBlockPlace(Player, Location, Material) / testBlockBreak(Player, Location)
            Method placeLocMat = findMethod(queryClass, "testBlockPlace", Player.class, Location.class, Material.class);
            Method breakLoc = findMethod(queryClass, "testBlockBreak", Player.class, Location.class);
            if (placeLocMat != null && breakLoc != null) {
                this.wgTestPlace = placeLocMat;
                this.wgTestBreak = breakLoc;
                this.wgMode = WgMode.PLAYER_LOC_MAT;
                this.worldGuardAvailable = true;
                if (logger != null) {
                    logger.info("已成功掛鉤 WorldGuard 區域權限檢查（testBlockPlace/Location）。");
                }
                return;
            }

            // 4. WorldGuard 更早期簽章：testBlockPlace(Player, Block) / testBlockBreak(Player, Block)
            Method placeBlock = findMethod(queryClass, "testBlockPlace", Player.class, Block.class);
            Method breakBlock = findMethod(queryClass, "testBlockBreak", Player.class, Block.class);
            if (placeBlock != null && breakBlock != null) {
                this.wgTestPlace = placeBlock;
                this.wgTestBreak = breakBlock;
                this.wgMode = WgMode.PLAYER_BLOCK;
                this.worldGuardAvailable = true;
                if (logger != null) {
                    logger.info("已成功掛鉤 WorldGuard 區域權限檢查（testBlockPlace/Block）。");
                }
                return;
            }

            this.worldGuardAvailable = false;
            this.wgMode = WgMode.NONE;
            if (logger != null) {
                logger.warning("WorldGuard 掛鉤失敗：找不到相容的 ProtectionQuery 方法，將改用 Bukkit 事件檢查。");
            }
        } catch (ReflectiveOperationException ex) {
            this.worldGuardAvailable = false;
            this.wgMode = WgMode.NONE;
            if (logger != null) {
                logger.warning("WorldGuard 掛鉤失敗：" + ex.getMessage());
            }
        }
    }

    private void hookResidence() {
        Plugin res = Bukkit.getPluginManager().getPlugin("Residence");
        if (res == null || !res.isEnabled()) {
            return;
        }
        try {
            Method getManager = res.getClass().getMethod("getResidenceManager");
            Object manager = getManager.invoke(res);
            if (manager == null) {
                return;
            }
            this.residenceManager = manager;
            this.resGetByLoc = manager.getClass().getMethod("getByLoc", Location.class);
            this.residenceAvailable = true;
            if (logger != null) {
                logger.info("已成功掛鉤 Residence 領地權限檢查。");
            }
        } catch (ReflectiveOperationException ex) {
            this.residenceAvailable = false;
            if (logger != null) {
                logger.warning("Residence 掛鉤失敗：" + ex.getMessage());
            }
        }
    }

    /**
     * 檢查擁有者是否允許在目標方塊執行「破壞」。
     */
    public boolean canBreak(Player owner, Block block) {
        if (owner == null || block == null) {
            return false;
        }
        if (owner.isOp() || owner.hasPermission("avillager.admin")) {
            return true;
        }
        if (!checkWorldGuard(owner, block, false)) {
            return false;
        }
        if (!checkResidence(owner, block.getLocation(), "destroy", "build")) {
            return false;
        }
        if (checkBukkitEvents) {
            BlockBreakEvent event = new BlockBreakEvent(block, owner);
            event.setDropItems(false);
            event.setExpToDrop(0);
            Bukkit.getPluginManager().callEvent(event);
            if (event.isCancelled()) {
                return false;
            }
        }
        return true;
    }

    /**
     * 檢查擁有者是否允許在目標方塊執行「放置」。
     */
    public boolean canPlace(Player owner, Block block, Material material) {
        if (owner == null || block == null) {
            return false;
        }
        if (owner.isOp() || owner.hasPermission("avillager.admin")) {
            return true;
        }
        if (!checkWorldGuard(owner, block, true)) {
            return false;
        }
        if (!checkResidence(owner, block.getLocation(), "place", "build")) {
            return false;
        }
        if (checkBukkitEvents) {
            BlockState replacedState = block.getState();
            Material handMaterial = (material == null || material.isAir() || !material.isItem()) ? Material.STONE : material;
            ItemStack itemInHand = new ItemStack(handMaterial);
            BlockPlaceEvent event = new BlockPlaceEvent(
                    block,
                    replacedState,
                    block.getRelative(0, -1, 0),
                    itemInHand,
                    owner,
                    true,
                    EquipmentSlot.HAND
            );
            Bukkit.getPluginManager().callEvent(event);
            if (event.isCancelled()) {
                return false;
            }
        }
        return true;
    }

    private boolean checkWorldGuard(Player owner, Block block, boolean place) {
        if (!worldGuardAvailable || wgMode == WgMode.NONE) {
            return true;
        }
        try {
            Object query = wgCreateQuery.invoke(worldGuardPlugin);
            Object allowed = switch (wgMode) {
                case TEST_BUILD_PLAYER -> wgTestBuild.invoke(query, block.getLocation(), owner);
                case TEST_BUILD_LOCAL_PLAYER -> {
                    Object localPlayer = wgWrapPlayer.invoke(worldGuardPlugin, owner);
                    yield wgTestBuild.invoke(query, block.getLocation(), localPlayer);
                }
                case PLAYER_LOC_MAT -> place
                        ? wgTestPlace.invoke(query, owner, block.getLocation(), block.getType())
                        : wgTestBreak.invoke(query, owner, block.getLocation());
                case PLAYER_BLOCK -> place
                        ? wgTestPlace.invoke(query, owner, block)
                        : wgTestBreak.invoke(query, owner, block);
                case NONE -> Boolean.TRUE;
            };
            return Boolean.TRUE.equals(allowed);
        } catch (ReflectiveOperationException ex) {
            // 反射失敗採 Fail-Closed（拒絕操作），並節流輸出警告避免每 tick 洗版
            warnReflectionFailure("WorldGuard", true, ex);
            return false;
        }
    }

    private Method findMethod(Class<?> target, String name, Class<?>... parameterTypes) {
        try {
            return target.getMethod(name, parameterTypes);
        } catch (NoSuchMethodException ignored) {
            return null;
        }
    }

    private boolean checkResidence(Player owner, Location location, String primaryFlag, String fallbackFlag) {
        if (!residenceAvailable) {
            return true;
        }
        try {
            Object claimedResidence = resGetByLoc.invoke(residenceManager, location);
            if (claimedResidence == null) {
                return true;
            }
            if (resGetPermissions == null) {
                resGetPermissions = claimedResidence.getClass().getMethod("getPermissions");
            }
            Object perms = resGetPermissions.invoke(claimedResidence);
            if (perms == null) {
                return true;
            }
            Method playerHasStr = findPlayerHasStringMethod(perms.getClass());
            if (playerHasStr != null) {
                Boolean primary = (Boolean) playerHasStr.invoke(perms, owner, primaryFlag, true);
                if (Boolean.FALSE.equals(primary)) {
                    return false;
                }
                Boolean fallback = (Boolean) playerHasStr.invoke(perms, owner, fallbackFlag, true);
                if (Boolean.FALSE.equals(fallback)) {
                    return false;
                }
            }
            return true;
        } catch (ReflectiveOperationException ex) {
            // 反射失敗採 Fail-Closed（拒絕操作），並節流輸出警告避免每 tick 洗版
            warnReflectionFailure("Residence", false, ex);
            return false;
        }
    }

    private void warnReflectionFailure(String pluginName, boolean isWorldGuard, ReflectiveOperationException ex) {
        if (logger == null) {
            return;
        }
        long now = System.currentTimeMillis();
        long last = isWorldGuard ? lastWgWarnTimeMs : lastResWarnTimeMs;
        if (now - last < REFLECTION_WARN_INTERVAL_MS) {
            return;
        }
        if (isWorldGuard) {
            lastWgWarnTimeMs = now;
        } else {
            lastResWarnTimeMs = now;
        }
        logger.warning(pluginName + " 權限檢查反射呼叫失敗，已基於安全原則拒絕操作（Fail-Closed）：" + ex.getMessage());
    }

    private Method findPlayerHasStringMethod(Class<?> permsClass) {
        try {
            return permsClass.getMethod("playerHas", Player.class, String.class, boolean.class);
        } catch (NoSuchMethodException ignored) {
            return null;
        }
    }
}
