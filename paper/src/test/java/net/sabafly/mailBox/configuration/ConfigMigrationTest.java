package net.sabafly.mailBox.configuration;

import net.sabafly.mailBox.module.builtin.packetevents.ToastChannelConfig;
import net.sabafly.mailBox.module.builtin.packetevents.ToastFrame;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ConfigMigrationTest {

    @Test
    void migratesLegacyNotificationModeAndToastSettingsWithoutOverwritingExistingNewConfig(@TempDir Path tempDir)
            throws Exception {
        String legacyYaml = """
                locale: en
                notification:
                  mode: CHAT
                  toast:
                    enabled: false
                    login-delay-ticks: 100
                    new-mail:
                      enabled: false
                      icon: diamond
                      frame: CHALLENGE
                    unread-mail:
                      enabled: true
                      icon: emerald
                      frame: GOAL
                """;
        Path coreConfig = tempDir.resolve("config.yml");
        Files.writeString(coreConfig, legacyYaml);

        ConfigLoader loader = new ConfigLoader(tempDir);
        loader.reload();

        Config cfg = loader.config();
        assertTrue(cfg.notification.channel("chat").enabled);
        assertFalse(cfg.notification.channel("toast").enabled);
        assertFalse(cfg.notification.channel("toast").newMail);
        assertTrue(cfg.notification.channel("toast").unreadMail);

        // Legacy mode is removed, while notification.toast remains for PacketEventsModule to claim
        String afterCoreMigration = Files.readString(coreConfig);
        assertFalse(afterCoreMigration.contains("mode:"));
        assertTrue(afterCoreMigration.contains("login-delay-ticks: 100"));

        // PacketEventsModule claims legacy notification.toast into its own config.yml
        Path moduleCfgPath = tempDir.resolve("modules/packetevents/config.yml");
        ToastChannelConfig migrated = ToastChannelConfig.loadOrMigrate(moduleCfgPath, loader);
        assertEquals(100, migrated.loginDelayTicks);
        assertEquals("diamond", migrated.newMail.icon);
        assertEquals(ToastFrame.CHALLENGE, migrated.newMail.frame);
        assertEquals("emerald", migrated.unreadMail.icon);
        assertEquals(ToastFrame.GOAL, migrated.unreadMail.frame);
        assertTrue(Files.exists(moduleCfgPath));

        // Core config.yml no longer contains the claimed legacy toast section
        String afterModuleMigration = Files.readString(coreConfig);
        assertFalse(afterModuleMigration.contains("login-delay-ticks"));

        // Existing module config is preserved on subsequent loads
        ToastChannelConfig reloaded = ToastChannelConfig.loadOrMigrate(moduleCfgPath, loader);
        assertEquals(100, reloaded.loginDelayTicks);
        assertEquals("diamond", reloaded.newMail.icon);
    }

    @Test
    void doesNotOverwriteExplicitNewNotificationChannels(@TempDir Path tempDir) throws Exception {
        String mixedYaml = """
                locale: en
                notification:
                  mode: CHAT
                  channels:
                    chat:
                      enabled: false
                    toast:
                      enabled: true
                """;
        Files.writeString(tempDir.resolve("config.yml"), mixedYaml);

        ConfigLoader loader = new ConfigLoader(tempDir);
        loader.reload();

        assertFalse(loader.config().notification.channel("chat").enabled);
        assertTrue(loader.config().notification.channel("toast").enabled);
    }
}
