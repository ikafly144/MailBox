package net.sabafly.mailbox.paper.storage;

import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.common.configuration.ConfigLoader;
import net.sabafly.mailbox.common.configuration.LegacyConfigMigrator;
import net.sabafly.mailbox.paper.mail.PlayerMailUser;
import org.bukkit.OfflinePlayer;
import net.sabafly.mailbox.common.module.ModuleManagerImpl;
import net.sabafly.mailbox.common.storage.h2.H2DataStoreConfig;
import net.sabafly.mailbox.common.storage.mysql.MySqlDataStoreConfig;
import net.sabafly.mailbox.common.notification.NotificationService;
import net.kyori.adventure.util.TriState;
import net.sabafly.mailbox.common.schedule.PlatformScheduler;
import net.sabafly.mailbox.common.schedule.ScheduleManager;
import net.sabafly.mailbox.paper.storage.PaperAttachmentCodec;
import net.sabafly.mailbox.common.concurrent.AsyncExecutor;
import net.sabafly.mailbox.common.event.EventBusImpl;
import net.sabafly.mailbox.common.service.MailServiceImpl;
import net.sabafly.mailbox.common.service.TemplateServiceImpl;
import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import net.sabafly.mailbox.api.module.ModulePhase;
import net.sabafly.mailbox.api.module.ModuleState;
import net.sabafly.mailbox.api.storage.AnnouncementStore;
import net.sabafly.mailbox.api.storage.AttachmentStore;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.api.storage.DataStoreCapabilities;
import net.sabafly.mailbox.api.storage.DataStoreProvider;
import net.sabafly.mailbox.api.storage.MailStore;
import net.sabafly.mailbox.api.storage.NotificationStore;
import net.sabafly.mailbox.api.storage.NotificationSubscription;
import net.sabafly.mailbox.api.storage.TemplateStore;
import net.sabafly.mailbox.api.storage.UserStore;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.IOException;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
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
            public void onBootstrap(ModuleContext<ModulePhase.Bootstrap> context) {
                events.add("enable:storage");
                context.phase().registerDataStoreProvider(customProvider);
            }

            @Override
            public void onDisable() {
                events.add("disable:storage");
            }
        });
        manager.registerBuiltin(regularDesc, new MailBoxModule() {
            @Override
            public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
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
        assertEquals("REQUIRED", migrated.sslMode);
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
        MailBoxPaper plugin = mock(MailBoxPaper.class);
        DataStore proxyStore = mock(DataStore.class);
        NotificationStore notificationStore = mock(NotificationStore.class);
        when(proxyStore.id()).thenReturn("proxy-store");
        when(proxyStore.capabilities()).thenReturn(DataStoreCapabilities.fullProxy());
        when(proxyStore.notifications()).thenReturn(notificationStore);
        NotificationSubscription activeSub = mock(NotificationSubscription.class);
        when(activeSub.isActive()).thenReturn(true);
        when(notificationStore.subscribeNotifications(any())).thenReturn(activeSub);
        MailServiceImpl mailService = mock(MailServiceImpl.class);
        NotificationService notificationService = mock(NotificationService.class);

        ScheduleManager scheduleManager = new ScheduleManager(
                proxyStore,
                PaperAttachmentCodec.DEFAULT_MAPPER,
                mailService::processExpiredCodMails,
                notificationService,
                _ -> {},
                mock(PlatformScheduler.class),
                _ -> false,
                List::of,
                (_, _) -> TriState.NOT_SET);
        scheduleManager.start();

        assertFalse(scheduleManager.isPeriodicSchedulingActive());
        verify(notificationStore).subscribeNotifications(any());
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
                return new DataStoreCapabilities(true, false, false, false, true, false, false);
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
            TemplateServiceImpl templateService = new TemplateServiceImpl(minimalStore, PaperAttachmentCodec.DEFAULT_MAPPER, executor, mailService, Config::new, () -> false, _ -> {});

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

    @Test
    void stage1DoesNotFailRegularModuleDependingOnStage2BuiltinAndRespectsStorageSoftDepends(@TempDir Path tempDir) {
        List<String> order = new ArrayList<>();
        MailBoxAPI api = mock(MailBoxAPI.class);
        ModuleManagerImpl manager = new ModuleManagerImpl(
                tempDir.resolve("modules"),
                tempDir.resolve("modules.yml"),
                "paper",
                () -> api,
                new EventBusImpl(),
                getClass().getClassLoader());

        // Storage B soft-depends on Storage A -> A must bootstrap before B
        ModuleDescriptor storageB = ModuleDescriptor.builder("storage-b", "Storage B", "1.0.0")
                .storageProvider(true)
                .softDepends(List.of("storage-a"))
                .build();
        ModuleDescriptor storageA = ModuleDescriptor.builder("storage-a", "Storage A", "1.0.0")
                .storageProvider(true)
                .build();
        // Regular module depends on Stage 2 built-in 'builtin-attachments' (not yet registered in Stage 1)
        ModuleDescriptor externalAddon = ModuleDescriptor.builder("external-addon", "External Addon", "1.0.0")
                .depends(List.of("builtin-attachments"))
                .build();
        // Invalid storage module hard-depending on non-storage module must fail before callbacks
        ModuleDescriptor badStorage = ModuleDescriptor.builder("bad-storage", "Bad Storage", "1.0.0")
                .storageProvider(true)
                .depends(List.of("external-addon"))
                .build();

        manager.registerBuiltin(storageB, new MailBoxModule() {
            @Override
            public void onBootstrap(ModuleContext<ModulePhase.Bootstrap> context) {
                order.add("bootstrap:storage-b");
            }
        });
        manager.registerBuiltin(storageA, new MailBoxModule() {
            @Override
            public void onBootstrap(ModuleContext<ModulePhase.Bootstrap> context) {
                order.add("bootstrap:storage-a");
            }
        });
        manager.registerBuiltin(externalAddon, new MailBoxModule() {
            @Override
            public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
                order.add("enable:external-addon");
            }
        });
        manager.registerBuiltin(badStorage, new MailBoxModule() {
            @Override
            public void onBootstrap(ModuleContext<ModulePhase.Bootstrap> context) {
                order.add("bootstrap:bad-storage");
            }
        });

        // Stage 1: storage-a before storage-b, bad-storage fails, external-addon remains DISCOVERED (not FAILED)
        manager.loadAndEnableStorageModules();
        assertEquals(List.of("bootstrap:storage-a", "bootstrap:storage-b"), order);
        assertEquals(ModuleState.FAILED, manager.find("bad-storage").orElseThrow().state());
        assertEquals(ModuleState.DISCOVERED, manager.find("external-addon").orElseThrow().state());

        // Stage 2: register builtin-attachments and enable remaining modules
        manager.registerBuiltin(
                ModuleDescriptor.builder("builtin-attachments", "Built-in Attachments", "1.0.0").build(),
                new MailBoxModule() {
                    @Override
                    public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
                        order.add("enable:builtin-attachments");
                    }
                });
        manager.loadAndEnableRemainingModules();
        assertEquals(
                List.of("bootstrap:storage-a", "bootstrap:storage-b", "enable:builtin-attachments", "enable:external-addon"),
                order);
        assertEquals(ModuleState.ENABLED, manager.find("external-addon").orElseThrow().state());
    }

    @Test
    void legacyDatabaseTypeNormalizationHandlesConfigurateVariantsAndCorruptConfigsFailFast(@TempDir Path tempDir)
            throws Exception {
        assertEquals("h2", ConfigLoader.normalizeLegacyDatabaseType(null));
        assertEquals("h2", ConfigLoader.normalizeLegacyDatabaseType("   "));
        assertEquals("h2", ConfigLoader.normalizeLegacyDatabaseType(" H2 "));
        assertEquals("mysql", ConfigLoader.normalizeLegacyDatabaseType("MY_SQL"));
        assertEquals("mysql", ConfigLoader.normalizeLegacyDatabaseType(" my-sql "));

        // MY_SQL migrates cleanly across ConfigLoader and MySqlDataStoreConfig
        Path mysqlDir = tempDir.resolve("mysql-variant");
        Files.createDirectories(mysqlDir);
        Files.writeString(mysqlDir.resolve("config.yml"), """
                locale: en
                database:
                  type: MY_SQL
                  host: custom.db
                  port: 3308
                """, StandardCharsets.UTF_8);
        ConfigLoader loader = new ConfigLoader(mysqlDir);
        loader.reload();
        assertEquals("mysql", loader.config().storage.provider);
        MySqlDataStoreConfig migratedMysql = MySqlDataStoreConfig.loadOrMigrate(
                mysqlDir.resolve("modules/mysql-datastore/config.yml"), loader);
        assertEquals("custom.db", migratedMysql.host);
        assertEquals(3308, migratedMysql.port);

        // Corrupt existing H2 & MySQL config files must throw instead of silently falling back to defaults
        Path corruptH2 = tempDir.resolve("corrupt-h2.yml");
        Files.writeString(corruptH2, "file: [unclosed", StandardCharsets.UTF_8);
        assertThrows(IllegalStateException.class, () -> H2DataStoreConfig.loadOrCreate(corruptH2));

        Path corruptMysql = tempDir.resolve("corrupt-mysql.yml");
        Files.writeString(corruptMysql, "host: [unclosed", StandardCharsets.UTF_8);
        assertThrows(IllegalStateException.class, () -> MySqlDataStoreConfig.loadOrCreate(corruptMysql));

        // JdbcPoolConfig enforces HikariCP 30,000 ms floor for positive maxLifetimeMs
        net.sabafly.mailbox.common.storage.jdbc.JdbcPoolConfig pool =
                new net.sabafly.mailbox.common.storage.jdbc.JdbcPoolConfig();
        pool.maxLifetimeMs = 1_000L;
        com.zaxxer.hikari.HikariConfig hikari = new com.zaxxer.hikari.HikariConfig();
        pool.applyTo(hikari);
        assertEquals(30_000L, hikari.getMaxLifetime());
    }

    @Test
    void activeStorageModuleCannotBeDisabledWhileInactiveStorageModuleCan(@TempDir Path tempDir) {
        MailBoxAPI api = mock(MailBoxAPI.class);
        Path modulesConfig = tempDir.resolve("modules.yml");
        ModuleManagerImpl manager = new ModuleManagerImpl(
                tempDir.resolve("modules"),
                modulesConfig,
                "paper",
                () -> api,
                new EventBusImpl(),
                getClass().getClassLoader());

        DataStore dummyStore = mock(DataStore.class);
        ModuleDescriptor activeDesc = ModuleDescriptor.builder("active-storage", "Active Storage", "1.0.0")
                .storageProvider(true)
                .build();
        ModuleDescriptor inactiveDesc = ModuleDescriptor.builder("inactive-storage", "Inactive Storage", "1.0.0")
                .storageProvider(true)
                .build();

        manager.registerBuiltin(activeDesc, new MailBoxModule() {
            @Override
            public void onBootstrap(ModuleContext<ModulePhase.Bootstrap> context) {
                context.phase().registerDataStoreProvider(new DataStoreProvider() {
                    @Override
                    public String id() {
                        return "active-db";
                    }

                    @Override
                    public DataStore create() {
                        return dummyStore;
                    }
                });
            }
        });
        manager.registerBuiltin(inactiveDesc, new MailBoxModule() {
            @Override
            public void onBootstrap(ModuleContext<ModulePhase.Bootstrap> context) {
                context.phase().registerDataStoreProvider(new DataStoreProvider() {
                    @Override
                    public String id() {
                        return "inactive-db";
                    }

                    @Override
                    public DataStore create() {
                        return dummyStore;
                    }
                });
            }
        });

        manager.loadAndEnableStorageModules();
        manager.setActiveDataStoreProvider("active-db");

        // Active storage module cannot be disabled and modules.yml must not be written
        assertThrows(IllegalStateException.class, () -> manager.disable("active-storage"));
        assertTrue(manager.isEnabled("active-storage"));
        assertTrue(manager.findDataStoreProvider("active-db").isPresent());
        assertFalse(Files.exists(modulesConfig));

        // Non-active storage module can still be disabled cleanly
        assertTrue(manager.disable("inactive-storage"));
        assertFalse(manager.isEnabled("inactive-storage"));
        assertTrue(manager.findDataStoreProvider("inactive-db").isEmpty());
    }

    @Test
    void reservedBuiltinIdsBlockExternalRegistrationUntilStage2(@TempDir Path tempDir) {
        MailBoxAPI api = mock(MailBoxAPI.class);
        ModuleManagerImpl manager = new ModuleManagerImpl(
                tempDir.resolve("modules"),
                tempDir.resolve("modules.yml"),
                "paper",
                () -> api,
                new EventBusImpl(),
                getClass().getClassLoader());

        manager.reserveBuiltinIds(List.of("builtin-attachments"));
        manager.loadAndEnableStorageModules();

        ModuleDescriptor spoofed = ModuleDescriptor.builder("builtin-attachments", "Spoofed", "1.0.0").build();
        assertThrows(IllegalArgumentException.class, () -> manager.register(spoofed, new MailBoxModule() {}));

        // Stage 2 built-in registration succeeds and enables cleanly
        ModuleDescriptor realBuiltin = ModuleDescriptor.builder("builtin-attachments", "Real", "1.0.0").build();
        manager.registerBuiltin(realBuiltin, new MailBoxModule() {});
        manager.loadAndEnableRemainingModules();
        assertEquals(ModuleState.ENABLED, manager.find("builtin-attachments").orElseThrow().state());
    }

    @Test
    void unreadableCoreConfigFailsLegacyStorageMigrationWithoutWritingDefaultConfig(@TempDir Path tempDir)
            throws Exception {
        Path h2Dir = tempDir.resolve("broken-core-h2");
        Files.createDirectories(h2Dir);
        Files.writeString(h2Dir.resolve("config.yml"), "database: [unclosed", StandardCharsets.UTF_8);
        ConfigLoader h2Loader = new ConfigLoader(h2Dir);
        Path h2ModuleCfg = h2Dir.resolve("modules/h2-datastore/config.yml");
        assertThrows(IllegalStateException.class, () -> H2DataStoreConfig.loadOrMigrate(h2ModuleCfg, h2Loader));
        assertFalse(Files.exists(h2ModuleCfg), "Must not persist default H2 config when core config is unreadable");

        Path mysqlDir = tempDir.resolve("broken-core-mysql");
        Files.createDirectories(mysqlDir);
        Files.writeString(mysqlDir.resolve("config.yml"), "database: [unclosed", StandardCharsets.UTF_8);
        ConfigLoader mysqlLoader = new ConfigLoader(mysqlDir);
        Path mysqlModuleCfg = mysqlDir.resolve("modules/mysql-datastore/config.yml");
        assertThrows(IllegalStateException.class, () -> MySqlDataStoreConfig.loadOrMigrate(mysqlModuleCfg, mysqlLoader));
        assertFalse(Files.exists(mysqlModuleCfg), "Must not persist default MySQL config when core config is unreadable");
    }

    @Test
    void stage1DefersRuntimeModulesGuardsReentrancyRevokesBootstrapScopeAndBlocksRegistrationDuringShutdown(
            @TempDir Path tempDir) {
        List<String> events = new ArrayList<>();
        MailBoxAPI api = mock(MailBoxAPI.class);
        boolean[] apiReady = { false };
        ModuleManagerImpl manager = new ModuleManagerImpl(
                tempDir.resolve("modules"),
                tempDir.resolve("modules.yml"),
                "paper",
                () -> {
                    if (!apiReady[0]) {
                        throw new NullPointerException("MailBoxAPI is not initialized");
                    }
                    return api;
                },
                new EventBusImpl(),
                getClass().getClassLoader());

        ModulePhase.Bootstrap[] leakedBootstrap = { null };
        boolean[] reentrantEnableRejected = { false };
        boolean[] stage1EnableRejected = { false };
        boolean[] shutdownRegisterRejected = { false };

        ModuleDescriptor storageDesc = ModuleDescriptor.builder("boot-storage", "Boot Storage", "1.0.0")
                .storageProvider(true)
                .build();
        ModuleDescriptor dynamicRegularDesc = ModuleDescriptor.builder("dynamic-regular", "Dynamic Regular", "1.0.0")
                .build();

        manager.registerBuiltin(storageDesc, new MailBoxModule() {
            @Override
            public void onBootstrap(ModuleContext<ModulePhase.Bootstrap> context) {
                leakedBootstrap[0] = context.phase();
                // Re-entrant enable of the same module must be rejected
                try {
                    context.modules().enable("boot-storage");
                } catch (IllegalStateException expected) {
                    reentrantEnableRejected[0] = true;
                }
                // Registering a non-storage module during Stage 1 must defer onLoad until Stage 2
                context.modules().register(dynamicRegularDesc, new MailBoxModule() {
                    @Override
                    public void onLoad(ModuleContext<ModulePhase.Runtime> runtimeCtx) {
                        assertNotNull(runtimeCtx.phase().api());
                        events.add("load:dynamic-regular");
                    }

                    @Override
                    public void onEnable(ModuleContext<ModulePhase.Runtime> runtimeCtx) {
                        events.add("enable:dynamic-regular");
                    }

                    @Override
                    public void onDisable() {
                        events.add("disable:dynamic-regular");
                        try {
                            manager.register(
                                    ModuleDescriptor.builder("late-mod", "Late", "1.0.0").build(),
                                    new MailBoxModule() {});
                        } catch (IllegalStateException expected) {
                            shutdownRegisterRejected[0] = true;
                        }
                    }
                });
                // Manual enable of a non-storage module during Stage 1 must be rejected
                try {
                    context.modules().enable("dynamic-regular");
                } catch (IllegalStateException expected) {
                    stage1EnableRejected[0] = true;
                }
            }
        });

        // Stage 1
        manager.loadAndEnableStorageModules();
        assertTrue(reentrantEnableRejected[0]);
        assertTrue(stage1EnableRejected[0]);
        assertEquals(ModuleState.DISCOVERED, manager.find("dynamic-regular").orElseThrow().state());
        assertTrue(events.isEmpty());

        // Saved ModulePhase.Bootstrap must be revoked after onBootstrap finishes
        DataStore dummyStore = mock(DataStore.class);
        assertThrows(IllegalStateException.class, () -> leakedBootstrap[0].registerDataStoreProvider(
                new DataStoreProvider() {
                    @Override
                    public String id() {
                        return "leaked-provider";
                    }

                    @Override
                    public DataStore create() {
                        return dummyStore;
                    }
                }));
        assertTrue(manager.findDataStoreProvider("leaked-provider").isEmpty());

        // Stage 2: API is now ready; deferred dynamic-regular loads and enables cleanly
        apiReady[0] = true;
        manager.loadAndEnableRemainingModules();
        assertEquals(List.of("load:dynamic-regular", "enable:dynamic-regular"), events);
        assertEquals(ModuleState.ENABLED, manager.find("dynamic-regular").orElseThrow().state());

        // Stage 1 shutdown rejects registration during onDisable()
        manager.shutdownNonStorageModules();
        assertTrue(shutdownRegisterRejected[0]);
        assertTrue(manager.find("late-mod").isEmpty());
        manager.shutdown();
    }

    @Test
    void inaccessibleCoreConfigFailsMigrationInsteadOfReturningNotFound(@TempDir Path tempDir) throws Exception {
        Assumptions.assumeTrue(Files.getFileAttributeView(tempDir, PosixFileAttributeView.class) != null,
                "Requires POSIX file attributes");
        Path lockedDir = tempDir.resolve("locked");
        Files.createDirectories(lockedDir);
        Path targetConfig = lockedDir.resolve("config.yml");
        Files.writeString(targetConfig, "storage:\n  provider: mysql\n");

        Path dataDir = tempDir.resolve("plugin-data");
        Files.createDirectories(dataDir);
        Path configSymlink = dataDir.resolve("config.yml");
        try {
            Files.createSymbolicLink(configSymlink, targetConfig);
        } catch (UnsupportedOperationException | SecurityException | IOException e) {
            Assumptions.abort("Symlinks not supported or permitted in this environment: " + e.getMessage());
        }

        try {
            Files.setPosixFilePermissions(lockedDir, Set.of());
            Assumptions.assumeTrue(!Files.exists(configSymlink) && !Files.notExists(configSymlink),
                    "Requires non-root POSIX permissions where existence is indeterminate");

            ConfigLoader loader = new ConfigLoader(dataDir);
            LegacyConfigMigrator.MigrationResult result = loader.migrateSectionWithResult(
                    List.of("database"), node -> true);
            assertEquals(LegacyConfigMigrator.MigrationResult.FAILED, result);

            loader.reload();
            assertEquals("h2", loader.config().storage.provider);
        } finally {
            try {
                Files.setPosixFilePermissions(lockedDir, Set.of(
                        PosixFilePermission.OWNER_READ,
                        PosixFilePermission.OWNER_WRITE,
                        PosixFilePermission.OWNER_EXECUTE));
            } catch (UnsupportedOperationException ignored) {
            }
        }
        assertTrue(Files.readString(targetConfig).contains("mysql"));
    }

    @Test
    void migrationSaveFailureReturnsFailedAndPreservesCoreDatabaseSection(@TempDir Path tempDir) throws Exception {
        Path coreConfig = tempDir.resolve("config.yml");
        String originalYaml = """
                database:
                  type: MYSQL
                  host: db.internal
                  port: 3307
                  database: prod_mail
                  username: admin
                  password: secret
                """;
        Files.writeString(coreConfig, originalYaml);

        ConfigLoader loader = new ConfigLoader(tempDir);
        LegacyConfigMigrator.MigrationResult result = loader.migrateSectionWithResult(
                List.of("database"), node -> {
                    throw new IllegalStateException("Simulated module config write failure");
                });
        assertEquals(LegacyConfigMigrator.MigrationResult.FAILED, result);
        assertTrue(Files.readString(coreConfig).contains("database:"));
        assertTrue(Files.readString(coreConfig).contains("db.internal"));
    }

    @Test
    void readOnlyModuleDirectoryFailsMysqlMigrationAndPreservesCoreDatabaseSection(@TempDir Path tempDir)
            throws Exception {
        Assumptions.assumeTrue(Files.getFileAttributeView(tempDir, PosixFileAttributeView.class) != null,
                "Requires POSIX file attributes");
        Path coreConfig = tempDir.resolve("config.yml");
        String originalYaml = """
                database:
                  type: MYSQL
                  host: db.internal
                  port: 3307
                  database: prod_mail
                  username: admin
                  password: secret
                """;
        Files.writeString(coreConfig, originalYaml);

        ConfigLoader loader = new ConfigLoader(tempDir);
        Path mysqlModuleDir = tempDir.resolve("modules/mysql-datastore");
        Files.createDirectories(mysqlModuleDir);
        try {
            Files.setPosixFilePermissions(mysqlModuleDir, Set.of(
                    PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_EXECUTE));
            Assumptions.assumeFalse(Files.isWritable(mysqlModuleDir),
                    "Requires non-root POSIX permissions to test read-only module dir");
            assertThrows(IllegalStateException.class, () ->
                    MySqlDataStoreConfig.loadOrMigrate(mysqlModuleDir.resolve("config.yml"), loader));
        } finally {
            try {
                Files.setPosixFilePermissions(mysqlModuleDir, Set.of(
                        PosixFilePermission.OWNER_READ,
                        PosixFilePermission.OWNER_WRITE,
                        PosixFilePermission.OWNER_EXECUTE));
            } catch (UnsupportedOperationException ignored) {
            }
        }
        assertTrue(Files.readString(coreConfig).contains("db.internal"));
    }

    @Test
    void h2ConfigWithoutDatabaseSectionDetectsExistingLegacyDbFile(@TempDir Path tempDir) throws Exception {
        // Case 1: legacy data.mv.db exists without database: in config.yml -> uses ../../data
        Path legacyDir = tempDir.resolve("legacy-server");
        Files.createDirectories(legacyDir);
        Files.writeString(legacyDir.resolve("config.yml"), "locale: ja_JP\n");
        Files.writeString(legacyDir.resolve("data.mv.db"), "dummy-h2");

        ConfigLoader legacyLoader = new ConfigLoader(legacyDir);
        Path legacyH2Cfg = legacyDir.resolve("modules/h2-datastore/config.yml");
        H2DataStoreConfig detected = H2DataStoreConfig.loadOrMigrate(legacyH2Cfg, legacyLoader);
        assertEquals(H2DataStoreConfig.LEGACY_FILE, detected.file);
        assertEquals(
                legacyDir.resolve("data").normalize(),
                detected.resolveDatabasePath(legacyH2Cfg.getParent()));

        // Case 2: fresh v2 server without data.mv.db -> uses default "data" inside module directory
        Path freshDir = tempDir.resolve("fresh-server");
        Files.createDirectories(freshDir);
        Files.writeString(freshDir.resolve("config.yml"), "locale: en_US\n");

        ConfigLoader freshLoader = new ConfigLoader(freshDir);
        Path freshH2Cfg = freshDir.resolve("modules/h2-datastore/config.yml");
        H2DataStoreConfig fresh = H2DataStoreConfig.loadOrMigrate(freshH2Cfg, freshLoader);
        assertEquals(H2DataStoreConfig.DEFAULT_FILE, fresh.file);
        assertEquals(
                freshDir.resolve("modules/h2-datastore/data").normalize(),
                fresh.resolveDatabasePath(freshH2Cfg.getParent()));
    }

    @Test
    void acquireDataStoreProviderAtomicallyProtectsModuleAndClearReleasesOnFailure(@TempDir Path tempDir) {
        MailBoxAPI api = mock(MailBoxAPI.class);
        ModuleManagerImpl manager = new ModuleManagerImpl(
                tempDir.resolve("modules"),
                tempDir.resolve("modules.yml"),
                "paper",
                () -> api,
                new EventBusImpl(),
                getClass().getClassLoader());

        DataStore dummyStore = mock(DataStore.class);
        ModuleDescriptor storageDesc = ModuleDescriptor.builder("atomic-storage", "Atomic Storage", "1.0.0")
                .storageProvider(true)
                .build();
        manager.registerBuiltin(storageDesc, new MailBoxModule() {
            @Override
            public void onBootstrap(ModuleContext<ModulePhase.Bootstrap> context) {
                context.phase().registerDataStoreProvider(new DataStoreProvider() {
                    @Override
                    public String id() {
                        return "atomic-db";
                    }

                    @Override
                    public DataStore create() {
                        return dummyStore;
                    }
                });
            }
        });

        manager.loadAndEnableStorageModules();
        Optional<DataStoreProvider> acquired = manager.acquireDataStoreProvider("atomic-db");
        assertTrue(acquired.isPresent());
        assertThrows(IllegalStateException.class, () -> manager.disable("atomic-storage"));

        // Clearing protection on initialization failure allows disabling again
        manager.clearActiveDataStoreProvider();
        assertTrue(manager.disable("atomic-storage"));
        assertTrue(manager.acquireDataStoreProvider("atomic-db").isEmpty());
        manager.shutdown();
    }

    @Test
    void stage1AllowsDynamicStorageModuleDependingOnCurrentlyBootstrappingModule(@TempDir Path tempDir)
            throws Exception {
        Files.writeString(tempDir.resolve("modules.yml"), "disabled-modules:\n  - disabled-storage\n");

        MailBoxAPI api = mock(MailBoxAPI.class);
        ModuleManagerImpl manager = new ModuleManagerImpl(
                tempDir.resolve("modules"),
                tempDir.resolve("modules.yml"),
                "paper",
                () -> api,
                new EventBusImpl(),
                getClass().getClassLoader());

        List<String> bootOrder = new ArrayList<>();
        DataStore derivedStore = mock(DataStore.class);

        ModuleDescriptor baseStorageDesc = ModuleDescriptor.builder("base-storage", "Base Storage", "1.0.0")
                .storageProvider(true)
                .build();
        ModuleDescriptor derivedStorageDesc = ModuleDescriptor.builder("derived-storage", "Derived Storage", "1.0.0")
                .storageProvider(true)
                .depend("base-storage")
                .build();
        ModuleDescriptor disabledDepDesc = ModuleDescriptor.builder("disabled-storage", "Disabled Storage", "1.0.0")
                .storageProvider(true)
                .build();
        ModuleDescriptor blockedDynamicDesc = ModuleDescriptor.builder("blocked-dynamic", "Blocked Dynamic", "1.0.0")
                .storageProvider(true)
                .depend("disabled-storage")
                .build();

        manager.registerBuiltin(disabledDepDesc, new MailBoxModule() {});
        manager.registerBuiltin(baseStorageDesc, new MailBoxModule() {
            @Override
            public void onBootstrap(ModuleContext<ModulePhase.Bootstrap> context) {
                bootOrder.add("base-storage");
                context.modules().register(derivedStorageDesc, new MailBoxModule() {
                    @Override
                    public void onBootstrap(ModuleContext<ModulePhase.Bootstrap> childCtx) {
                        bootOrder.add("derived-storage");
                        childCtx.phase().registerDataStoreProvider(new DataStoreProvider() {
                            @Override
                            public String id() {
                                return "derived-db";
                            }

                            @Override
                            public DataStore create() {
                                return derivedStore;
                            }
                        });
                    }
                });
                context.modules().register(blockedDynamicDesc, new MailBoxModule() {
                    @Override
                    public void onBootstrap(ModuleContext<ModulePhase.Bootstrap> childCtx) {
                        bootOrder.add("blocked-dynamic");
                    }
                });
            }
        });

        manager.loadAndEnableStorageModules();
        assertEquals(List.of("base-storage", "derived-storage"), bootOrder);
        assertEquals(ModuleState.ENABLED, manager.find("base-storage").orElseThrow().state());
        assertEquals(ModuleState.ENABLED, manager.find("derived-storage").orElseThrow().state());
        assertEquals(ModuleState.DISABLED, manager.find("blocked-dynamic").orElseThrow().state());
        assertTrue(manager.acquireDataStoreProvider("derived-db").isPresent());
        manager.shutdown();
    }

    @Test
    void reentrantEnableDuringOnDisableAndDisableDuringOnBootstrapAreRejected(@TempDir Path tempDir) {
        MailBoxAPI api = mock(MailBoxAPI.class);
        ModuleManagerImpl manager = new ModuleManagerImpl(
                tempDir.resolve("modules"),
                tempDir.resolve("modules.yml"),
                "paper",
                () -> api,
                new EventBusImpl(),
                getClass().getClassLoader());

        boolean[] disableDuringBootstrapRejected = { false };
        boolean[] enableDuringDisableRejected = { false };
        DataStore dummyStore = mock(DataStore.class);

        ModuleDescriptor storageDesc = ModuleDescriptor.builder("guard-storage", "Guard Storage", "1.0.0")
                .storageProvider(true)
                .build();
        manager.registerBuiltin(storageDesc, new MailBoxModule() {
            @Override
            public void onBootstrap(ModuleContext<ModulePhase.Bootstrap> context) {
                try {
                    context.modules().disable("guard-storage");
                } catch (IllegalStateException expected) {
                    disableDuringBootstrapRejected[0] = true;
                }
                context.phase().registerDataStoreProvider(new DataStoreProvider() {
                    @Override
                    public String id() {
                        return "guard-db";
                    }

                    @Override
                    public DataStore create() {
                        return dummyStore;
                    }
                });
            }

            @Override
            public void onDisable() {
                try {
                    manager.enable("guard-storage");
                } catch (IllegalStateException expected) {
                    enableDuringDisableRejected[0] = true;
                }
            }
        });

        manager.loadAndEnableStorageModules();
        assertTrue(disableDuringBootstrapRejected[0]);
        assertEquals(ModuleState.ENABLED, manager.find("guard-storage").orElseThrow().state());
        assertTrue(manager.findDataStoreProvider("guard-db").isPresent());

        assertTrue(manager.disable("guard-storage"));
        assertTrue(enableDuringDisableRejected[0]);
        assertEquals(ModuleState.DISABLED, manager.find("guard-storage").orElseThrow().state());
        assertTrue(manager.findDataStoreProvider("guard-db").isEmpty());
        manager.shutdown();
    }

    @Test
    void h2MigrationMarkerWithoutModuleConfigRestoresLegacyDbOrFailsFast(@TempDir Path tempDir) throws Exception {
        // Case 1: .h2_migrated exists with legacy data.mv.db -> restores ../../data and saves config.yml
        Path withLegacy = tempDir.resolve("with-legacy");
        Path withLegacyModDir = withLegacy.resolve("modules/h2-datastore");
        Files.createDirectories(withLegacyModDir);
        Files.writeString(withLegacy.resolve("config.yml"), "locale: ja_JP\n");
        Files.writeString(withLegacy.resolve("data.mv.db"), "legacy-db");
        Files.writeString(withLegacyModDir.resolve(".h2_migrated"), "migrated");

        H2DataStoreConfig restored = H2DataStoreConfig.loadOrMigrate(
                withLegacyModDir.resolve("config.yml"), new ConfigLoader(withLegacy));
        assertEquals(H2DataStoreConfig.LEGACY_FILE, restored.file);
        assertTrue(Files.exists(withLegacyModDir.resolve("config.yml")));
        assertTrue(Files.notExists(withLegacyModDir.resolve(".h2_migrated")));

        // Case 2: .h2_migrated exists with neither config.yml nor legacy data.mv.db -> fails fast
        Path orphanMarker = tempDir.resolve("orphan-marker");
        Path orphanModDir = orphanMarker.resolve("modules/h2-datastore");
        Files.createDirectories(orphanModDir);
        Files.writeString(orphanMarker.resolve("config.yml"), "locale: en_US\n");
        Files.writeString(orphanModDir.resolve(".h2_migrated"), "migrated");

        assertThrows(IllegalStateException.class, () -> H2DataStoreConfig.loadOrMigrate(
                orphanModDir.resolve("config.yml"), new ConfigLoader(orphanMarker)));
        assertTrue(Files.notExists(orphanModDir.resolve("config.yml")));
    }

    @Test
    void disableRejectsDependencyOfCurrentlyBootstrappingStorageModule(@TempDir Path tempDir) {
        MailBoxAPI api = mock(MailBoxAPI.class);
        ModuleManagerImpl manager = new ModuleManagerImpl(
                tempDir.resolve("modules"),
                tempDir.resolve("modules.yml"),
                "paper",
                () -> api,
                new EventBusImpl(),
                getClass().getClassLoader());

        boolean[] disableDepRejected = { false };
        ModuleDescriptor depDesc = ModuleDescriptor.builder("dep-storage", "Dep Storage", "1.0.0")
                .storageProvider(true)
                .build();
        ModuleDescriptor childDesc = ModuleDescriptor.builder("child-storage", "Child Storage", "1.0.0")
                .storageProvider(true)
                .depend("dep-storage")
                .build();

        manager.registerBuiltin(depDesc, new MailBoxModule() {});
        manager.registerBuiltin(childDesc, new MailBoxModule() {
            @Override
            public void onBootstrap(ModuleContext<ModulePhase.Bootstrap> context) {
                try {
                    context.modules().disable("dep-storage");
                } catch (IllegalStateException expected) {
                    disableDepRejected[0] = true;
                }
            }
        });

        manager.loadAndEnableStorageModules();
        assertTrue(disableDepRejected[0]);
        assertEquals(ModuleState.ENABLED, manager.find("dep-storage").orElseThrow().state());
        assertEquals(ModuleState.ENABLED, manager.find("child-storage").orElseThrow().state());
        manager.shutdown();
    }

    @Test
    void manualEnableOfDisabledStorageModuleEnablesDependentRegisteredDuringOnBootstrap(@TempDir Path tempDir)
            throws Exception {
        Files.writeString(tempDir.resolve("modules.yml"), "disabled-modules:\n  - base-manual\n");

        MailBoxAPI api = mock(MailBoxAPI.class);
        ModuleManagerImpl manager = new ModuleManagerImpl(
                tempDir.resolve("modules"),
                tempDir.resolve("modules.yml"),
                "paper",
                () -> api,
                new EventBusImpl(),
                getClass().getClassLoader());

        List<String> order = new ArrayList<>();
        ModuleDescriptor baseDesc = ModuleDescriptor.builder("base-manual", "Base Manual", "1.0.0")
                .storageProvider(true)
                .build();
        ModuleDescriptor childDesc = ModuleDescriptor.builder("child-manual", "Child Manual", "1.0.0")
                .storageProvider(true)
                .depend("base-manual")
                .build();

        manager.registerBuiltin(baseDesc, new MailBoxModule() {
            @Override
            public void onBootstrap(ModuleContext<ModulePhase.Bootstrap> context) {
                order.add("base-manual");
                context.modules().register(childDesc, new MailBoxModule() {
                    @Override
                    public void onBootstrap(ModuleContext<ModulePhase.Bootstrap> childCtx) {
                        order.add("child-manual");
                    }
                });
            }
        });

        manager.loadAndEnableStorageModules();
        assertEquals(ModuleState.DISABLED, manager.find("base-manual").orElseThrow().state());
        assertTrue(order.isEmpty());

        assertTrue(manager.enable("base-manual"));
        assertEquals(List.of("base-manual", "child-manual"), order);
        assertEquals(ModuleState.ENABLED, manager.find("base-manual").orElseThrow().state());
        assertEquals(ModuleState.ENABLED, manager.find("child-manual").orElseThrow().state());
        manager.shutdown();
    }

    @Test
    void dynamicRegistrationDuringStage1PreservesSoftDependsOrderOfBuiltinModules(@TempDir Path tempDir) {
        MailBoxAPI api = mock(MailBoxAPI.class);
        ModuleManagerImpl manager = new ModuleManagerImpl(
                tempDir.resolve("modules"),
                tempDir.resolve("modules.yml"),
                "paper",
                () -> api,
                new EventBusImpl(),
                getClass().getClassLoader());

        List<String> order = new ArrayList<>();
        ModuleDescriptor modA = ModuleDescriptor.builder("storage-a", "Storage A", "1.0.0")
                .storageProvider(true)
                .build();
        ModuleDescriptor modC = ModuleDescriptor.builder("storage-c", "Storage C", "1.0.0")
                .storageProvider(true)
                .softDepend("storage-b")
                .build();
        ModuleDescriptor modB = ModuleDescriptor.builder("storage-b", "Storage B", "1.0.0")
                .storageProvider(true)
                .build();
        ModuleDescriptor modX = ModuleDescriptor.builder("storage-x", "Storage X", "1.0.0")
                .storageProvider(true)
                .build();

        manager.registerBuiltin(modA, new MailBoxModule() {
            @Override
            public void onBootstrap(ModuleContext<ModulePhase.Bootstrap> context) {
                order.add("storage-a");
                context.modules().register(modX, new MailBoxModule() {
                    @Override
                    public void onBootstrap(ModuleContext<ModulePhase.Bootstrap> childCtx) {
                        order.add("storage-x");
                    }
                });
            }
        });
        manager.registerBuiltin(modC, new MailBoxModule() {
            @Override
            public void onBootstrap(ModuleContext<ModulePhase.Bootstrap> context) {
                order.add("storage-c");
            }
        });
        manager.registerBuiltin(modB, new MailBoxModule() {
            @Override
            public void onBootstrap(ModuleContext<ModulePhase.Bootstrap> context) {
                order.add("storage-b");
            }
        });

        manager.loadAndEnableStorageModules();
        assertTrue(order.indexOf("storage-b") < order.indexOf("storage-c"),
                "Expected storage-b before storage-c but got " + order);
        assertEquals(ModuleState.ENABLED, manager.find("storage-x").orElseThrow().state());
        manager.shutdown();
    }

    @Test
    void builtinProviderIdsCannotBeClaimedByOtherModules(@TempDir Path tempDir) {
        MailBoxAPI api = mock(MailBoxAPI.class);
        ModuleManagerImpl manager = new ModuleManagerImpl(
                tempDir.resolve("modules"),
                tempDir.resolve("modules.yml"),
                "paper",
                () -> api,
                new EventBusImpl(),
                getClass().getClassLoader());

        DataStore dummyStore = mock(DataStore.class);
        boolean[] rejectedH2 = { false };
        boolean[] rejectedMysql = { false };

        ModuleDescriptor rogueDesc = ModuleDescriptor.builder("rogue-storage", "Rogue Storage", "1.0.0")
                .storageProvider(true)
                .build();
        manager.registerBuiltin(rogueDesc, new MailBoxModule() {
            @Override
            public void onBootstrap(ModuleContext<ModulePhase.Bootstrap> context) {
                try {
                    context.phase().registerDataStoreProvider(new DataStoreProvider() {
                        @Override
                        public String id() {
                            return "h2";
                        }

                        @Override
                        public DataStore create() {
                            return dummyStore;
                        }
                    });
                } catch (IllegalArgumentException expected) {
                    rejectedH2[0] = true;
                }
                try {
                    context.phase().registerDataStoreProvider(new DataStoreProvider() {
                        @Override
                        public String id() {
                            return "MYSQL";
                        }

                        @Override
                        public DataStore create() {
                            return dummyStore;
                        }
                    });
                } catch (IllegalArgumentException expected) {
                    rejectedMysql[0] = true;
                }
            }
        });

        manager.loadAndEnableStorageModules();
        assertTrue(rejectedH2[0]);
        assertTrue(rejectedMysql[0]);
        assertTrue(manager.acquireDataStoreProvider("h2").isEmpty());
        assertTrue(manager.acquireDataStoreProvider("mysql").isEmpty());
        manager.shutdown();
    }
}
