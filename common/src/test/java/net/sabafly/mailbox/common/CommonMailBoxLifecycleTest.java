package net.sabafly.mailbox.common;

import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.MailBoxProvider;
import net.sabafly.mailbox.api.attachment.AttachmentFactory;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import net.sabafly.mailbox.api.module.ModulePhase;
import net.sabafly.mailbox.api.service.MailService;
import net.sabafly.mailbox.api.service.TemplateService;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.common.concurrent.AsyncExecutor;
import net.sabafly.mailbox.common.configuration.ConfigLoader;
import net.sabafly.mailbox.common.event.EventBusImpl;
import net.sabafly.mailbox.common.module.ModuleManagerImpl;
import net.sabafly.mailbox.common.service.PlayerMailStatsCache;
import net.sabafly.mailbox.common.service.UserLifecycleGuard;
import net.sabafly.mailbox.common.service.UserServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies that a headless concrete subclass of {@link MailBox} boots,
 * runs Stage 0 platform initialization with built-in ID reservations,
 * initializes the built-in H2 storage module, exposes {@link MailBoxAPI}
 * with {@code ui().isEmpty()}, registers users, reloads, and shuts down
 * cleanly without any Bukkit/Paper runtime.
 */
class CommonMailBoxLifecycleTest {

    @TempDir
    Path tempDir;

    private static class HeadlessMailBox extends MailBox {
        private final Path dataDir;

        HeadlessMailBox(ConfigLoader configLoader, Path dataDir) {
            super(configLoader);
            this.dataDir = dataDir;
        }

        @Override
        protected String platformId() {
            return "velocity";
        }

        @Override
        protected String pluginVersion() {
            return "2.0.0-test";
        }

        @Override
        protected List<String> pluginAuthors() {
            return List.of("ikafly144");
        }

        @Override
        protected Path dataDirectory() {
            return dataDir;
        }

        @Override
        protected ClassLoader pluginClassLoader() {
            return CommonMailBoxLifecycleTest.class.getClassLoader();
        }

        @Override
        protected CoreServices createCoreServices(
                DataStore dataStore,
                AsyncExecutor asyncExecutor,
                EventBusImpl eventBus,
                PlayerMailStatsCache statsCache,
                UserLifecycleGuard lifecycleGuard,
                ModuleManagerImpl moduleManager) {
            UserServiceImpl users = new UserServiceImpl(
                    dataStore,
                    asyncExecutor,
                    eventBus,
                    statsCache::evict,
                    (_, _) -> CompletableFuture.completedFuture(null),
                    lifecycleGuard);
            return new CoreServices(
                    users,
                    Mockito.mock(MailService.class),
                    Mockito.mock(TemplateService.class),
                    Mockito.mock(AttachmentFactory.class),
                    null);
        }
    }

    @Test
    void headlessCoreSubclassBootsWithH2AndShutsDownCleanly() {
        ConfigLoader configLoader = new ConfigLoader(tempDir);
        configLoader.reload();

        MailBox headless = new HeadlessMailBox(configLoader, tempDir);

        headless.onLoad();
        headless.onEnable();
        try {
            assertTrue(MailBox.tryInstance().isPresent());
            assertTrue(MailBoxProvider.getOptional().isPresent());

            MailBoxAPI api = MailBox.api();
            assertTrue(api.ui().isEmpty(), "Headless platform should expose empty MailBoxUI");
            assertTrue(api.modules().isEnabled("h2-datastore"));
            assertNotNull(headless.getSystemUser());

            UUID playerId = UUID.randomUUID();
            PlayerUser registered = api.users().registerPlayer(playerId, "VelocityPlayer").join();
            assertEquals(playerId, registered.id());
            assertTrue(api.users().isPlayerRegistered(playerId).join());

            MailBox.reload();
        } finally {
            headless.onDisable();
        }

        assertTrue(MailBox.tryInstance().isEmpty());
        assertTrue(MailBoxProvider.getOptional().isEmpty());
    }

    @Test
    void fullThreeStageLifecycleReservesCommonAndPlatformBuiltins() {
        ConfigLoader configLoader = new ConfigLoader(tempDir);
        configLoader.reload();

        List<String> events = new ArrayList<>();
        AtomicBoolean sawPlatformExtension = new AtomicBoolean(false);
        String platformExtension = "headless-bootstrap-ext";

        MailBox headless = new HeadlessMailBox(configLoader, tempDir) {
            @Override
            protected Collection<String> reservedPlatformBuiltinIds() {
                return List.of("platform-runtime-mod");
            }

            @Override
            protected void registerPlatformBootstrapModules(ModuleManagerImpl manager) {
                manager.registerBuiltin(
                        ModuleDescriptor.builder("platform-bootstrap-mod", "Platform Bootstrap Module", "1.0.0")
                                .build(),
                        new MailBoxModule() {
                            @Override
                            public void onPlatformInit(ModuleContext<ModulePhase.Platform> context) {
                                sawPlatformExtension.set(
                                        context.phase().extension(String.class)
                                                .map(platformExtension::equals)
                                                .orElse(false));
                                events.add("stage0:bootstrap");
                            }

                            @Override
                            public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
                                events.add("stage2:bootstrap");
                            }
                        });
            }

            @Override
            protected void registerPlatformModules(ModuleManagerImpl manager) {
                manager.registerBuiltin(
                        ModuleDescriptor.builder("platform-runtime-mod", "Platform Runtime Module", "1.0.0")
                                .depends(List.of("h2-datastore"))
                                .build(),
                        new MailBoxModule() {
                            @Override
                            public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
                                events.add("stage2:runtime");
                            }
                        });
            }
        };

        headless.initPlatform(manager -> manager.registerPlatformExtension(String.class, platformExtension));
        assertTrue(sawPlatformExtension.get(), "Stage 0 bootstrap module should see platform extension");
        assertEquals(List.of("stage0:bootstrap"), events);

        headless.onLoad();
        headless.onEnable();
        try {
            MailBoxAPI api = MailBox.api();
            assertTrue(api.modules().isEnabled("h2-datastore"));
            assertTrue(api.modules().isEnabled("platform-bootstrap-mod"));
            assertTrue(api.modules().isEnabled("platform-runtime-mod"));
            assertEquals(List.of("stage0:bootstrap", "stage2:bootstrap", "stage2:runtime"), events);
        } finally {
            headless.onDisable();
        }
    }
}
