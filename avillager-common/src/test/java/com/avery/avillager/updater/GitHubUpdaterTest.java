package com.avery.avillager.updater;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class GitHubUpdaterTest {

    private static final String SAMPLE_RELEASES_JSON = """
            [
              {
                "tag_name": "20261226-160000-abc1234",
                "name": "20261226-160000-abc1234 (MC 26.3 / 26.4 / 26.4.1)",
                "draft": false,
                "prerelease": true,
                "published_at": "2026-12-26T08:00:00Z",
                "html_url": "https://github.com/Avery11111101/avillager/releases/tag/20261226-160000-abc1234",
                "assets": [
                  {
                    "name": "avillager-0.1.0-SNAPSHOT-mc26.3.jar",
                    "browser_download_url": "https://example.com/pre-26.3.jar",
                    "size": 1000
                  },
                  {
                    "name": "avillager-0.1.0-SNAPSHOT-mc26.4.1.jar",
                    "browser_download_url": "https://example.com/pre-26.4.1.jar",
                    "size": 1001
                  }
                ]
              },
              {
                "tag_name": "v0.2.0-draft",
                "name": "Draft",
                "draft": true,
                "prerelease": false,
                "published_at": "2026-12-26T07:00:00Z",
                "html_url": "https://example.com/draft",
                "assets": [
                  {
                    "name": "avillager-0.2.0-mc26.3.jar",
                    "browser_download_url": "https://example.com/draft-26.3.jar",
                    "size": 1500
                  }
                ]
              },
              {
                "tag_name": "v0.1.0",
                "name": "v0.1.0 (MC 26.3 / 26.4 / 26.4.1)",
                "draft": false,
                "prerelease": false,
                "published_at": "2026-12-25T10:00:00Z",
                "html_url": "https://github.com/Avery11111101/avillager/releases/tag/v0.1.0",
                "assets": [
                  {
                    "name": "original-avillager-0.1.0-mc26.3.jar",
                    "browser_download_url": "https://example.com/orig-26.3.jar",
                    "size": 500
                  },
                  {
                    "name": "avillager-0.1.0-mc26.3.jar",
                    "browser_download_url": "https://example.com/rel-26.3.jar",
                    "size": 1200
                  },
                  {
                    "name": "avillager-0.1.0-mc26.4.jar",
                    "browser_download_url": "https://example.com/rel-26.4.jar",
                    "size": 1201
                  }
                ]
              }
            ]
            """;

    @Test
    void selectsLatestReleaseMatchingMcVersion() {
        UpdateInfo info = GitHubReleaseParser.findLatestMatching(SAMPLE_RELEASES_JSON, "26.3", UpdateChannel.RELEASE);
        assertNotNull(info);
        assertEquals("v0.1.0", info.tagName());
        assertFalse(info.prerelease());
        assertEquals("avillager-0.1.0-mc26.3.jar", info.assetName());
        assertEquals("https://example.com/rel-26.3.jar", info.downloadUrl());
    }

    @Test
    void selectsLatestPrereleaseMatchingMcVersion() {
        UpdateInfo info = GitHubReleaseParser.findLatestMatching(SAMPLE_RELEASES_JSON, "26.4.1", UpdateChannel.PRERELEASE);
        assertNotNull(info);
        assertEquals("20261226-160000-abc1234", info.tagName());
        assertTrue(info.prerelease());
        assertEquals("avillager-0.1.0-SNAPSHOT-mc26.4.1.jar", info.assetName());
    }

    @Test
    void selectsAllChannelNewestNonDraft() {
        UpdateInfo info = GitHubReleaseParser.findLatestMatching(SAMPLE_RELEASES_JSON, "26.3", UpdateChannel.ALL);
        assertNotNull(info);
        assertEquals("20261226-160000-abc1234", info.tagName());
    }

    @Test
    void rejectsNonMatchingAndExcludedAssets() {
        assertFalse(GitHubReleaseParser.isMatchingAssetName("original-avillager-0.1.0-mc26.3.jar", "26.3"));
        assertFalse(GitHubReleaseParser.isMatchingAssetName("avillager-0.1.0-mc26.3-sources.jar", "26.3"));
        assertFalse(GitHubReleaseParser.isMatchingAssetName("avillager-0.1.0-mc26.4.jar", "26.3"));
        assertTrue(GitHubReleaseParser.isMatchingAssetName("avillager-0.1.0-mc26.3.jar", "26.3"));
    }

    @Test
    void detectsUpdateAvailability() {
        UpdateInfo rel = GitHubReleaseParser.findLatestMatching(SAMPLE_RELEASES_JSON, "26.3", UpdateChannel.RELEASE);
        assertNotNull(rel);
        assertFalse(GitHubReleaseParser.isUpdateAvailable(rel, "0.1.0-SNAPSHOT", ""));
        assertTrue(GitHubReleaseParser.isUpdateAvailable(rel, "0.0.9", ""));
        assertFalse(GitHubReleaseParser.isUpdateAvailable(rel, "0.0.9", "v0.1.0"));

        UpdateInfo pre = GitHubReleaseParser.findLatestMatching(SAMPLE_RELEASES_JSON, "26.3", UpdateChannel.PRERELEASE);
        assertNotNull(pre);
        assertTrue(GitHubReleaseParser.isUpdateAvailable(pre, "0.1.0-SNAPSHOT", ""));
        assertFalse(GitHubReleaseParser.isUpdateAvailable(pre, "0.1.0-SNAPSHOT", "20261226-160000-abc1234"));
    }

    @Test
    void cleansUpPendingOldJarOnlyWhenDifferentFromCurrent(@TempDir Path tempDir) throws Exception {
        Path oldJar = tempDir.resolve("avillager-old.jar");
        Path newJar = tempDir.resolve("avillager-new.jar");
        Files.writeString(oldJar, "old");
        Files.writeString(newJar, "new");

        UpdateStateStore store = new UpdateStateStore(tempDir.resolve("data"));
        store.recordInstalled("v0.2.0", UpdateChannel.RELEASE, oldJar);

        assertFalse(store.cleanupPendingOldJar(oldJar));
        assertTrue(Files.exists(oldJar));

        assertTrue(store.cleanupPendingOldJar(newJar));
        assertFalse(Files.exists(oldJar));
        assertTrue(store.getPendingDeleteJar().isBlank());
    }
}
