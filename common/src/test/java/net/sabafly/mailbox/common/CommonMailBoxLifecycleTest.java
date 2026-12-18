package net.sabafly.mailbox.common;

import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.MailBoxProvider;
import net.sabafly.mailbox.api.attachment.AttachmentFactory;
import net.sabafly.mailbox.api.model.PlayerUser;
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
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies that a headless concrete subclass of {@link MailBox} boots,
 * initializes the built-in H2 storage module, exposes {@link MailBoxAPI}
 * with {@code ui().isEmpty()}, registers users, reloads, and shuts down
 * cleanly without any Bukkit/Paper runtime.
 */
class CommonMailBoxLifecycleTest {

    @TempDir
    Path tempDir;

    @Test
    void headlessCoreSubclassBootsWithH2AndShutsDownCleanly() {
        ConfigLoader configLoader = new ConfigLoader(tempDir);
        configLoader.reload();

        MailBox headless = new MailBox(configLoader, null, null) {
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
                return tempDir;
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
        };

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
}
