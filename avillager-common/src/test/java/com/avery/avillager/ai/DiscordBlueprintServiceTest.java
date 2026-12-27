package com.avery.avillager.ai;

import com.avery.avillager.core.PluginConfig;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class DiscordBlueprintServiceTest {

    @Test
    void acceptsAllowedDiscordHttpsUrlsAndRejectsUntrustedUrls() {
        assertDoesNotThrow(() -> DiscordBlueprintService.validateBlueprintUriSyntax(
                "https://cdn.discordapp.com/attachments/1/2/house.litematic"));
        assertDoesNotThrow(() -> DiscordBlueprintService.validateBlueprintUriSyntax(
                "https://media.discordapp.net/attachments/1/2/house.txt"));
        assertDoesNotThrow(() -> DiscordBlueprintService.validateBlueprintUriSyntax(
                "https://images-ext-1.discordapp.net/external/abc/house.txt"));

        assertThrows(IllegalArgumentException.class, () ->
                DiscordBlueprintService.validateBlueprintUriSyntax("http://cdn.discordapp.com/attachments/1/2/a.txt"));
        assertThrows(IllegalArgumentException.class, () ->
                DiscordBlueprintService.validateBlueprintUriSyntax("https://127.0.0.1/a.txt"));
        assertThrows(IllegalArgumentException.class, () ->
                DiscordBlueprintService.validateBlueprintUriSyntax("https://169.254.169.254/latest/meta-data/"));
        assertThrows(IllegalArgumentException.class, () ->
                DiscordBlueprintService.validateBlueprintUriSyntax("https://evil-discordapp.com/a.txt"));
        assertThrows(IllegalArgumentException.class, () ->
                DiscordBlueprintService.validateBlueprintUriSyntax("https://cdn.discordapp.com@evil.com/a.txt"));
        assertThrows(IllegalArgumentException.class, () ->
                DiscordBlueprintService.validateBlueprintUriSyntax("https://cdn.discordapp.com:8443/a.txt"));
    }

    @Test
    void rejectsPrivateLoopbackLinkLocalAndMulticastAddresses() throws Exception {
        byte[][] blocked = new byte[][]{
                {127, 0, 0, 1},
                {10, 0, 0, 1},
                {(byte) 172, 16, 0, 1},
                {(byte) 192, (byte) 168, 1, 1},
                {(byte) 169, (byte) 254, (byte) 169, (byte) 254},
                {0, 0, 0, 0},
                {100, 64, 0, 1},
                {(byte) 224, 0, 0, 1}
        };
        for (byte[] ip : blocked) {
            InetAddress addr = InetAddress.getByAddress(ip);
            assertThrows(IOException.class, () ->
                    DiscordBlueprintService.validatePublicAddresses(new InetAddress[]{addr}));
        }

        InetAddress ipv6Loopback = InetAddress.getByName("::1");
        InetAddress ipv6LinkLocal = InetAddress.getByName("fe80::1");
        InetAddress ipv6UniqueLocal = InetAddress.getByName("fc00::1");
        assertThrows(IOException.class, () ->
                DiscordBlueprintService.validatePublicAddresses(new InetAddress[]{ipv6Loopback}));
        assertThrows(IOException.class, () ->
                DiscordBlueprintService.validatePublicAddresses(new InetAddress[]{ipv6LinkLocal}));
        assertThrows(IOException.class, () ->
                DiscordBlueprintService.validatePublicAddresses(new InetAddress[]{ipv6UniqueLocal}));

        InetAddress publicIp = InetAddress.getByAddress(new byte[]{(byte) 162, (byte) 159, (byte) 135, (byte) 232});
        assertDoesNotThrow(() -> DiscordBlueprintService.validatePublicAddresses(new InetAddress[]{publicIp}));
    }

    @Test
    void readBoundedBytesStopsWhenExceedingLimit() throws IOException {
        byte[] payload = "0123456789ABCDEF".getBytes(StandardCharsets.UTF_8);
        assertArrayEquals(payload, DiscordBlueprintService.readBoundedBytes(new ByteArrayInputStream(payload), 16));
        assertThrows(IOException.class, () ->
                DiscordBlueprintService.readBoundedBytes(new ByteArrayInputStream(payload), 15));
    }

    @Test
    void rejectsInvalidChannelIdBeforeCallingApi() {
        PluginConfig config = new PluginConfig() {
            @Override public boolean isDiscordEnabled() { return true; }
            @Override public String getDiscordBotToken() { return "fake-token"; }
            @Override public String getDiscordChannelId() { return "12345/../../evil"; }
            @Override public int getDiscordMaxFileBytes() { return 1024 * 1024; }
        };
        DiscordBlueprintService service = new DiscordBlueprintService();
        DiscordBlueprintService.FetchResult result = service.fetchBlueprintAsync(config, null).join();
        assertFalse(result.success());
        assertTrue(result.errorMessage().contains("頻道 ID"));
    }
}
