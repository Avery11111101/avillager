package com.avery.avillager.updater;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * 持久化更新狀態（已安裝 Tag、通道與 Windows 鎖檔後待刪除的舊 JAR 路徑）。
 */
public class UpdateStateStore {

    private static final String KEY_TAG = "last-installed-tag";
    private static final String KEY_CHANNEL = "last-installed-channel";
    private static final String KEY_PENDING_DELETE = "pending-delete-jar";

    private final Path stateFile;
    private final Properties props = new Properties();

    public UpdateStateStore(Path dataFolder) {
        this.stateFile = dataFolder.resolve("update-state.properties");
        load();
    }

    public synchronized void load() {
        props.clear();
        if (!Files.exists(stateFile)) {
            return;
        }
        try (InputStream in = Files.newInputStream(stateFile)) {
            props.load(in);
        } catch (IOException ignored) {
            // 讀取失敗時維持空白狀態，不影響插件啟動
        }
    }

    public synchronized void save() {
        try {
            Path parent = stateFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            try (OutputStream out = Files.newOutputStream(stateFile)) {
                props.store(out, "avillager update state");
            }
        } catch (IOException ignored) {
            // 儲存失敗僅略過
        }
    }

    public synchronized String getLastInstalledTag() {
        return props.getProperty(KEY_TAG, "");
    }

    public synchronized String getLastInstalledChannel() {
        return props.getProperty(KEY_CHANNEL, "");
    }

    public synchronized String getPendingDeleteJar() {
        return props.getProperty(KEY_PENDING_DELETE, "");
    }

    public synchronized void recordInstalled(String tagName, UpdateChannel channel, Path pendingDeleteJar) {
        props.setProperty(KEY_TAG, tagName == null ? "" : tagName);
        props.setProperty(KEY_CHANNEL, channel == null ? UpdateChannel.RELEASE.getKey() : channel.getKey());
        if (pendingDeleteJar != null) {
            props.setProperty(KEY_PENDING_DELETE, pendingDeleteJar.toAbsolutePath().normalize().toString());
        } else {
            props.remove(KEY_PENDING_DELETE);
        }
        save();
    }

    /**
     * 在插件啟動時嘗試清除前次更新因作業系統鎖檔而未能即時刪除的舊 JAR。
     */
    public synchronized boolean cleanupPendingOldJar(Path currentRunningJar) {
        String pending = getPendingDeleteJar();
        if (pending.isBlank()) {
            return false;
        }
        Path oldPath = Path.of(pending).toAbsolutePath().normalize();
        Path currentNormalized = (currentRunningJar == null) ? null : currentRunningJar.toAbsolutePath().normalize();
        if (currentNormalized != null && oldPath.equals(currentNormalized)) {
            // 伺服器尚未重啟或仍是同一顆 JAR，不誤刪自己
            return false;
        }
        try {
            boolean deleted = Files.deleteIfExists(oldPath);
            if (deleted || !Files.exists(oldPath)) {
                props.remove(KEY_PENDING_DELETE);
                save();
                return deleted;
            }
        } catch (IOException ignored) {
            // 下次啟動再重試
        }
        return false;
    }
}
