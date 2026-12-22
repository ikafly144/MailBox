package net.sabafly.mailbox.common;

import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.MailBoxProvider;
import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailDraft;
import net.sabafly.mailbox.api.model.MailTemplate;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import net.sabafly.mailbox.api.module.ModulePhase;
import net.sabafly.mailbox.api.query.MailQuery;
import net.sabafly.mailbox.api.query.Page;
import net.sabafly.mailbox.common.configuration.ConfigLoader;
import net.sabafly.mailbox.common.module.ModuleManagerImpl;
import net.sabafly.mailbox.common.notification.ChatNotificationChannel;
import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.common.module.builtin.attachments.CommonBuiltinAttachmentsModule;
import net.sabafly.mailbox.common.platform.PlatformEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies that a headless concrete subclass of {@link MailBox} boots,
 * runs Stage 0 platform initialization with built-in ID reservations,
 * initializes the built-in H2 storage module, wires real core services
 * ({@code UserServiceImpl}, {@code MailServiceImpl}, {@code TemplateServiceImpl},
 * {@code NotificationService}, {@code ScheduleManager}), exposes {@link MailBoxAPI}
 * with {@code ui().isEmpty()}, sends mail &amp; templates end-to-end, reloads,
 * and shuts down cleanly without any Bukkit/Paper runtime or service mocks.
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
    }

    @Test
    void headlessCoreSubclassBootsWithH2AndRunsEndToEndMailAndTemplates() {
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
            assertNotNull(headless.notificationService());
            assertNotNull(headless.mailService());
            assertNotNull(headless.userService());
            assertNotNull(headless.templateService());
            assertNotNull(headless.scheduleManager());
            assertNotNull(headless.sessionCoordinator());
            assertTrue(headless.getExtensions().notificationChannels().stream()
                    .anyMatch(ch -> ChatNotificationChannel.ID.equals(ch.id())),
                    "ChatNotificationChannel should be registered by default in common MailBox");

            // 1. Register player
            UUID playerId = UUID.randomUUID();
            PlayerUser registered = api.users().registerPlayer(playerId, "VelocityPlayer").join();
            assertEquals(playerId, registered.id());
            assertTrue(api.users().isPlayerRegistered(playerId).join());

            assertTrue(api.modules().isEnabled(CommonBuiltinAttachmentsModule.ID));

            // 2. Send a mail with common attachments via real MailServiceImpl + CommonAttachmentCodec
            Mail sent = api.mails().send(MailDraft.builder()
                    .sender(headless.getSystemUser())
                    .receiver(registered)
                    .subject("Welcome")
                    .content("Hello from headless common core!")
                    .attachments(List.of(
                            api.attachments().message(Component.text("Notice body")).name("Welcome Note").build(),
                            api.attachments().command("say hi %player%").name("Greeting Cmd").build()))
                    .build()).join();
            assertEquals(2, sent.attachments().size());
            assertNotNull(sent.id());
            assertEquals("Welcome", sent.subject());

            Page<Mail> inbox = api.mails().queryInbox(registered, MailQuery.builder().build()).join();
            assertEquals(1, inbox.items().size());
            assertEquals(sent.id(), inbox.items().getFirst().id());

            // 3. Create and send a template via real TemplateServiceImpl
            MailTemplate template = api.templates().create(builder -> builder
                    .subject("Headless Announcement")
                    .content("Sent from common template service")).join();
            assertNotNull(template.id());

            Mail fromTemplate = api.templates().sendTemplate(template.id(), registered).join();
            assertEquals("Headless Announcement", fromTemplate.subject());

            Page<Mail> afterTemplate = api.mails().queryInbox(registered, MailQuery.builder().build()).join();
            assertEquals(2, afterTemplate.items().size());

            // 3b. PlatformEvent join/quit works end-to-end through PlayerSessionCoordinator
            UUID autoJoinId = UUID.randomUUID();
            headless.postPlatformEvent(new PlatformEvent.PlayerJoin(autoJoinId, "AutoJoinPlayer"));
            assertTrue(api.users().isPlayerRegistered(autoJoinId).join());
            headless.postPlatformEvent(new PlatformEvent.PlayerQuit(autoJoinId));

            // 4. Reload cleanly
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
