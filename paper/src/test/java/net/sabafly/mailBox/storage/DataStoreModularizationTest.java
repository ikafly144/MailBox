package net.sabafly.mailBox.storage;

import net.sabafly.mailBox.MailBox;
import net.sabafly.mailBox.configuration.Config;
import net.sabafly.mailBox.configuration.ConfigLoader;
import net.sabafly.mailBox.mail.PlayerMailUser;
import org.bukkit.OfflinePlayer;
import net.sabafly.mailBox.module.ModuleManagerImpl;
import net.sabafly.mailBox.module.builtin.storage.h2.H2DataStoreConfig;
import net.sabafly.mailBox.module.builtin.storage.mysql.MySqlDataStoreConfig;
import net.sabafly.mailBox.notification.NotificationService;
import net.sabafly.mailBox.schedule.ScheduleManager;
import net.sabafly.mailBox.service.AsyncExecutor;
import net.sabafly.mailBox.service.EventBusImpl;
import net.sabafly.mailBox.service.MailServiceImpl;
import net.sabafly.mailBox.service.TemplateServiceImpl;
import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import net.sabafly.mailbox.api.module.ModuleState;
import net.sabafly.mailbox.api.storage.AnnouncementStore;
import net.sabafly.mailbox.api.storage.AttachmentStore;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.api.storage.DataStoreCapabilities;
import net.sabafly.mailbox.api.storage.DataStoreProvider;
import net.sabafly.mailbox.api.storage.MailStore;
import net.sabafly.mailbox.api.storage.NotificationStore;
import net.sabafly.mailbox.api.storage.TemplateStore;
import net.sabafly.mailbox.api.storage.UserStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DataStoreModularizationTest {

    @Test
    void twoStageBootEnablesStorageProvidersFirstAndShutsDownNonStorageBeforeStorage(@TempDir Path tempDir) {
        List<String> events = new ArrayList<>();
        MailBoxAPI api = mock(MailBoxAPI.class);
        EventBusImpl eventBus = new EventBusImpl();
        ModuleManagerImpl manager = new ModuleManagerImpl(
                tempDir.resolve("modules"),
                tempDir.resolve("modules.yml"),
                "paper",
                () -> api,
                eventBus,
                getClass().getClassLoader());

        DataStore dummyStore = mock(DataStore.class);
        DataStoreProvider customProvider = new DataStoreProvider() {
            @Override
            public String id() {
                return "custom-redis";
            }

            @Override
            public DataStore create() {
                return dummyStore;
            }
        };

        ModuleDescriptor storageDesc = ModuleDescriptor.builder("custom-storage", "Custom Storage", "1.0.0")
                .storageProvider(true)
                .build();
        ModuleDescriptor regularDesc = ModuleDescriptor.builder("feature-mod", "Feature Mod", "1.0.0")
                .build();

        manager.registerBuiltin(storageDesc, new MailBoxModule() {
            @Override
            public void onEnable(ModuleContext context) {
                events.add("enable:storage");
                context.registerDataStoreProvider(customProvider);
            }

            @Override
            public void onDisable() {
                events.add("disable:storage");
            }
        });
        manager.registerBuiltin(regularDesc, new MailBoxModule() {
            @Override
            public void onEnable(ModuleContext context) {
                events.add("enable:regular");
            }

            @Override
            public void onDisable() {
                events.add("disable:regular");
            }
        });

        // Stage 1: only storage modules are enabled
        manager.loadAndEnableStorageModules();
        assertEquals(List.of("enable:storage"), events);
        assertEquals(ModuleState.ENABLED, manager.find("custom-storage").orElseThrow().state());
        assertEquals(ModuleState.DISCOVERED, manager.find("feature-mod").orElseThrow().state());
        assertTrue(manager.findDataStoreProvider("custom-redis").isPresent());
        assertTrue(manager.findDataStoreProvider("CUSTOM-REDIS").isPresent());

        // Stage 2: remaining modules are enabled
        manager.loadAndEnableRemainingModules();
        assertEquals(List.of("enable:storage", "enable:regular"), events);
        assertEquals(ModuleState.ENABLED, manager.find("feature-mod").orElseThrow().state());

        // Shutdown phase 1: non-storage modules disabled while storage provider stays available
        manager.shutdownNonStorageModules();
        assertEquals(List.of("enable:storage", "enable:regular", "disable:regular"), events);
        assertTrue(manager.findDataStoreProvider("custom-redis").isPresent());
        assertEquals(ModuleState.ENABLED, manager.find("custom-storage").orElseThrow().state());

        // Shutdown phase 2: storage modules disabled and provider unregistered
        manager.shutdown();
        assertEquals(List.of("enable:storage", "enable:regular", "disable:regular", "disable:storage"), events);
        assertTrue(manager.findDataStoreProvider("custom-redis").isEmpty());
    }

    @Test
    void freshV2H2ConfigDefaultsToModuleDirectoryWhileV1MigrationPointsToLegacyPath(@TempDir Path tempDir)
            throws Exception {
        // 1. Fresh v2+ default: file = "data" resolved inside modules/h2-datastore/
        Path freshDir = tempDir.resolve("fresh");
        Path freshModuleDir = freshDir.resolve("modules/h2-datastore");
        ConfigLoader freshLoader = new ConfigLoader(freshDir);
        freshLoader.reload();
        assertEquals("h2", freshLoader.config().storage.provider);

        H2DataStoreConfig freshH2 = H2DataStoreConfig.loadOrMigrate(
                freshModuleDir.resolve("config.yml"), freshLoader);
        assertEquals("data", freshH2.file);
        assertEquals(
                freshModuleDir.resolve("data").toAbsolutePath().normalize(),
                freshH2.resolveDatabasePath(freshModuleDir));

        // 2. v1 migration: legacy database: section -> file = "../../data" pointing to plugins/MailBox/data
        Path v1Dir = tempDir.resolve("v1");
        Files.createDirectories(v1Dir);
        String legacyYaml = """
                locale: en
                database:
                  type: H2
                  pool:
                    maximum-pool-size: 6
                    minimum-idle: 2
                """;
        Files.writeString(v1Dir.resolve("config.yml"), legacyYaml, StandardCharsets.UTF_8);

        ConfigLoader v1Loader = new ConfigLoader(v1Dir);
        v1Loader.reload();
        assertEquals("h2", v1Loader.config().storage.provider);

        Path v1ModuleDir = v1Dir.resolve("modules/h2-datastore");
        H2DataStoreConfig migratedH2 = H2DataStoreConfig.loadOrMigrate(
                v1ModuleDir.resolve("config.yml"), v1Loader);
        assertEquals("../../data", migratedH2.file);
        assertEquals(6, migratedH2.pool.maximumPoolSize);
        assertEquals(2, migratedH2.pool.minimumIdle);
        assertEquals(
                v1Dir.resolve("data").toAbsolutePath().normalize(),
                migratedH2.resolveDatabasePath(v1ModuleDir));

        // Legacy database section must be removed from core config.yml after migration
        CommentedConfigurationNode coreNode = YamlConfigurationLoader.builder()
                .path(v1Dir.resolve("config.yml"))
                .build()
                .load();
        assertTrue(coreNode.node("database").virtual());
        assertEquals("h2", coreNode.node("storage", "provider").getString());
    }

    @Test
    void v1MysqlConfigMigratesProviderAndConnectionDetails(@TempDir Path tempDir) throws Exception {
        String legacyYaml = """
                locale: en
                database:
                  type: MYSQL
                  host: db.internal
                  port: 3307
                  database: mailbox_prod
                  username: mb_user
                  password: secret
                  use-ssl: true
                  pool:
                    maximum-pool-size: 16
                """;
        Files.writeString(tempDir.resolve("config.yml"), legacyYaml, StandardCharsets.UTF_8);

        ConfigLoader loader = new ConfigLoader(tempDir);
        loader.reload();
        assertEquals("mysql", loader.config().storage.provider);

        Path mysqlCfgPath = tempDir.resolve("modules/mysql-datastore/config.yml");
        MySqlDataStoreConfig migrated = MySqlDataStoreConfig.loadOrMigrate(mysqlCfgPath, loader);
        assertEquals("db.internal", migrated.host);
        assertEquals(3307, migrated.port);
        assertEquals("mailbox_prod", migrated.database);
        assertEquals("mb_user", migrated.username);
        assertEquals("secret", migrated.password);
        assertTrue(migrated.useSsl);
        assertEquals(16, migrated.pool.maximumPoolSize);

        CommentedConfigurationNode coreNode = YamlConfigurationLoader.builder()
                .path(tempDir.resolve("config.yml"))
                .build()
                .load();
        assertTrue(coreNode.node("database").virtual());
        assertEquals("mysql", coreNode.node("storage", "provider").getString());
    }

    @Test
    void proxyDataStoreSuppressesPeriodicTasksInScheduleManager() {
        MailBox plugin = mock(MailBox.class);
        DataStore proxyStore = mock(DataStore.class);
        when(proxyStore.id()).thenReturn("proxy-store");
        when(proxyStore.capabilities()).thenReturn(DataStoreCapabilities.fullProxy());
        MailServiceImpl mailService = mock(MailServiceImpl.class);
        NotificationService notificationService = mock(NotificationService.class);

        ScheduleManager scheduleManager = new ScheduleManager(
                plugin, proxyStore, mailService, notificationService, _ -> {});
        scheduleManager.start();

        assertFalse(scheduleManager.isPeriodicSchedulingActive());
        scheduleManager.stop();
    }

    @Test
    void templateServiceReportsUnsupportedOperationWhenOptionalStoresAreAbsent() {
        DataStore minimalStore = new DataStore() {
            private final UserStore users = mock(UserStore.class);
            private final MailStore mails = mock(MailStore.class);
            private final AttachmentStore attachments = mock(AttachmentStore.class);
            private final NotificationStore notifications = mock(NotificationStore.class);

            @Override
            public String id() {
                return "minimal";
            }

            @Override
            public DataStoreCapabilities capabilities() {
                return new DataStoreCapabilities(false, false, false, true);
            }

            @Override
            public CompletableFuture<Void> initialize() {
                return CompletableFuture.completedFuture(null);
            }

            @Override
            public CompletableFuture<Void> reload() {
                return CompletableFuture.completedFuture(null);
            }

            @Override
            public CompletableFuture<Void> closeAsync() {
                return CompletableFuture.completedFuture(null);
            }

            @Override
            public UserStore users() {
                return users;
            }

            @Override
            public MailStore mails() {
                return mails;
            }

            @Override
            public AttachmentStore attachments() {
                return attachments;
            }

            @Override
            public NotificationStore notifications() {
                return notifications;
            }

            @Override
            public Optional<TemplateStore> templates() {
                return Optional.empty();
            }

            @Override
            public Optional<AnnouncementStore> announcements() {
                return Optional.empty();
            }
        };

        AsyncExecutor executor = new AsyncExecutor("MinimalStoreTest", 2);
        try {
            MailServiceImpl mailService = mock(MailServiceImpl.class);
            TemplateServiceImpl templateService = new TemplateServiceImpl(
                    minimalStore, executor, mailService, Config::new, () -> false, _ -> {});

            CompletionException ex = assertThrows(
                    CompletionException.class,
                    () -> templateService.listAll().join());
            MailException mailEx = assertInstanceOf(MailException.class, ex.getCause());
            assertEquals(MailException.ErrorCode.UNSUPPORTED_OPERATION, mailEx.errorCode());

            // Player login announcement delivery degrades gracefully when announcements() is absent
            OfflinePlayer offlinePlayer = mock(OfflinePlayer.class);
            when(offlinePlayer.getUniqueId()).thenReturn(UUID.randomUUID());
            when(offlinePlayer.getName()).thenReturn("Alice");
            PlayerMailUser alice = new PlayerMailUser(offlinePlayer, net.kyori.adventure.key.Key.key("minecraft", "alice"));
            int delivered = templateService.deliverActiveAnnouncements(alice);
            assertEquals(0, delivered);
        } finally {
            executor.shutdown();
        }
    }
}
