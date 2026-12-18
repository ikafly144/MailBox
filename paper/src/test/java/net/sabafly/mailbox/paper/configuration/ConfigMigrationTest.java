package net.sabafly.mailbox.paper.configuration;

import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.common.configuration.ConfigLoader;
import net.sabafly.mailbox.common.configuration.Locale;

import net.sabafly.mailbox.paper.module.builtin.packetevents.ToastChannelConfig;
import net.sabafly.mailbox.paper.module.builtin.packetevents.ToastFrame;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ConfigMigrationTest {

    private static CommentedConfigurationNode loadYaml(Path file) throws Exception {
        return YamlConfigurationLoader.builder().path(file).build().load();
    }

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
        CommentedConfigurationNode afterCoreRoot = loadYaml(coreConfig);
        assertTrue(afterCoreRoot.node("notification", "mode").virtual());
        assertEquals(100, afterCoreRoot.node("notification", "toast", "login-delay-ticks").getInt());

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
        CommentedConfigurationNode afterModuleRoot = loadYaml(coreConfig);
        assertTrue(afterModuleRoot.node("notification", "toast").virtual());

        // Existing module config is preserved on subsequent loads
        ToastChannelConfig reloaded = ToastChannelConfig.loadOrMigrate(moduleCfgPath, loader);
        assertEquals(100, reloaded.loginDelayTicks);
        assertEquals("diamond", reloaded.newMail.icon);
    }

    @Test
    void commitsCoreNotificationChannelMigrationBeforeRemovingLegacyToastSection(@TempDir Path tempDir)
            throws Exception {
        String legacyYaml = """
                locale: en
                notification:
                  mode: BOTH
                  toast:
                    enabled: false
                    login-delay-ticks: 75
                    new-mail:
                      enabled: false
                      icon: diamond
                      frame: GOAL
                """;
        Path coreConfig = tempDir.resolve("config.yml");
        Files.writeString(coreConfig, legacyYaml);

        // Simulate module migration running before core reload() persisted notification.channels
        ConfigLoader loader = new ConfigLoader(tempDir);
        Path moduleCfgPath = tempDir.resolve("modules/packetevents/config.yml");
        ToastChannelConfig migrated = ToastChannelConfig.loadOrMigrate(moduleCfgPath, loader);
        assertEquals(75, migrated.loginDelayTicks);
        assertEquals("diamond", migrated.newMail.icon);

        // Both core channels migration and legacy toast removal must be committed together
        CommentedConfigurationNode root = loadYaml(coreConfig);
        assertTrue(root.node("notification", "toast").virtual());
        assertTrue(root.node("notification", "mode").virtual());
        assertFalse(root.node("notification", "channels", "toast", "enabled").getBoolean(true));
        assertFalse(root.node("notification", "channels", "toast", "new-mail").getBoolean(true));

        // In-memory config is updated immediately before reload()
        assertFalse(loader.config().notification.channel("toast").enabled);
        assertFalse(loader.config().notification.channel("toast").newMail);
        assertTrue(loader.config().notification.channel("chat").enabled);

        // Subsequent reload preserves the disabled toast flag instead of reverting to default true
        loader.reload();
        assertFalse(loader.config().notification.channel("toast").enabled);
        assertFalse(loader.config().notification.channel("toast").newMail);
        assertTrue(loader.config().notification.channel("chat").enabled);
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

    @Test
    void reloadAppliesLoadedConfigAndLocaleEvenWhenWriteBackFails(@TempDir Path tempDir) throws Exception {
        Path coreConfig = tempDir.resolve("config.yml");
        String legacyYaml = """
                locale: ja_JP
                database:
                  type: MYSQL
                  database: custom_mailbox
                notification:
                  mode: CHAT
                """;
        Files.writeString(coreConfig, legacyYaml);

        ConfigLoader loader = new ConfigLoader(tempDir) {
            @Override
            protected void saveConfigNode(YamlConfigurationLoader yamlLoader, CommentedConfigurationNode node) throws Exception {
                throw new java.io.IOException("simulated save failure");
            }
        };
        loader.reload();

        assertEquals("mysql", loader.config().storage.provider);
        assertTrue(loader.config().notification.channel("chat").enabled);
        assertFalse(loader.config().notification.channel("toast").enabled);
        assertEquals(Locale.JA_JP, loader.localeManager().currentLocale());

        // Legacy YAML remains untouched on disk because write-back failed
        CommentedConfigurationNode onDisk = loadYaml(coreConfig);
        assertEquals("CHAT", onDisk.node("notification", "mode").getString());
    }

    @Test
    void retriesRemovingCoreLegacyToastSectionWhenModuleConfigWasAlreadySaved(@TempDir Path tempDir)
            throws Exception {
        String legacyYaml = """
                locale: en
                notification:
                  mode: BOTH
                  toast:
                    enabled: false
                    login-delay-ticks: 120
                    new-mail:
                      enabled: true
                      icon: diamond
                      frame: CHALLENGE
                """;
        Path coreConfig = tempDir.resolve("config.yml");
        Files.writeString(coreConfig, legacyYaml);

        Path moduleCfgPath = tempDir.resolve("modules/packetevents/config.yml");
        java.util.concurrent.atomic.AtomicBoolean failCoreSave = new java.util.concurrent.atomic.AtomicBoolean(true);
        ConfigLoader loader = new ConfigLoader(tempDir) {
            @Override
            protected void saveConfigNode(YamlConfigurationLoader yamlLoader, CommentedConfigurationNode node) throws Exception {
                if (failCoreSave.get()) {
                    throw new java.io.IOException("simulated core save failure");
                }
                super.saveConfigNode(yamlLoader, node);
            }
        };

        // First attempt: module config is written, but core config save fails so notification.toast remains
        ToastChannelConfig first = ToastChannelConfig.loadOrMigrate(moduleCfgPath, loader);
        assertEquals(120, first.loginDelayTicks);
        assertTrue(Files.exists(moduleCfgPath));
        assertTrue(Files.exists(moduleCfgPath.resolveSibling(".toast_migrated")));
        assertFalse(loadYaml(coreConfig).node("notification", "toast").virtual());

        // Customize module config to verify subsequent retry does NOT overwrite it
        String customModuleYaml = Files.readString(moduleCfgPath).replace("120", "240");
        Files.writeString(moduleCfgPath, customModuleYaml);

        // Second attempt with core save restored: module config preserved, core notification.toast removed
        failCoreSave.set(false);
        ToastChannelConfig second = ToastChannelConfig.loadOrMigrate(moduleCfgPath, loader);
        assertEquals(240, second.loginDelayTicks);
        assertTrue(loadYaml(coreConfig).node("notification", "toast").virtual());
        assertFalse(Files.exists(moduleCfgPath.resolveSibling(".toast_migrated")));
    }

    @Test
    void doesNotPersistStrippedLegacySectionWhenConfigConversionFails(@TempDir Path tempDir) throws Exception {
        String invalidCoreYaml = """
                locale: en
                placeholder:
                  cache-ttl-seconds: not-a-number
                notification:
                  toast:
                    login-delay-ticks: 90
                """;
        Path coreConfig = tempDir.resolve("config.yml");
        Files.writeString(coreConfig, invalidCoreYaml);

        ConfigLoader loader = new ConfigLoader(tempDir);
        Path moduleCfgPath = tempDir.resolve("modules/packetevents/config.yml");
        ToastChannelConfig.loadOrMigrate(moduleCfgPath, loader);

        // Core config conversion failed, so notification.toast must NOT be stripped from disk
        CommentedConfigurationNode onDisk = loadYaml(coreConfig);
        assertEquals(90, onDisk.node("notification", "toast", "login-delay-ticks").getInt());
    }

    @Test
    void doesNotRemoveCoreLegacyToastWhenModuleConfigHasNoMigrationMarker(@TempDir Path tempDir) throws Exception {
        String coreYaml = """
                locale: en
                notification:
                  toast:
                    login-delay-ticks: 90
                """;
        Path coreConfig = tempDir.resolve("config.yml");
        Files.writeString(coreConfig, coreYaml);

        // Simulate existing module config written with defaults (no .toast_migrated marker)
        Path moduleCfgPath = tempDir.resolve("modules/packetevents/config.yml");
        Files.createDirectories(moduleCfgPath.getParent());
        Files.writeString(moduleCfgPath, "login-delay-ticks: 40\n");

        ConfigLoader loader = new ConfigLoader(tempDir);
        ToastChannelConfig loaded = ToastChannelConfig.loadOrMigrate(moduleCfgPath, loader);
        assertEquals(40, loaded.loginDelayTicks);
        assertEquals(90, loadYaml(coreConfig).node("notification", "toast", "login-delay-ticks").getInt());
    }
}
