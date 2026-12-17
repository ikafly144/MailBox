package net.sabafly.mailBox.service;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.util.TriState;
import net.sabafly.mailBox.configuration.Config;
import net.sabafly.mailBox.database.ItemCodec;
import net.sabafly.mailBox.module.builtin.storage.h2.H2DataStore;
import net.sabafly.mailBox.storage.StorageMapper;
import net.sabafly.mailbox.api.storage.StoredMail;
import net.sabafly.mailbox.api.storage.StoredMailTemplate;
import net.sabafly.mailbox.api.storage.StoredTemplateAnnouncement;
import net.sabafly.mailBox.mail.MailImpl;
import net.sabafly.mailBox.mail.MailTemplateImpl;
import net.sabafly.mailBox.mail.PlayerMailUser;
import net.sabafly.mailBox.mail.PluginMailUser;
import net.sabafly.mailBox.mail.SystemMailUser;
import net.sabafly.mailBox.mail.TemplateAnnouncementImpl;
import net.sabafly.mailBox.mail.attachments.CommandAttachment;
import net.sabafly.mailBox.mail.attachments.CurrencyAttachment;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.MailMetadata;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.MailMetadataKeys;
import net.sabafly.mailbox.api.model.TemplateAnnouncement;
import net.sabafly.mailbox.api.query.Page;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiPredicate;

import static org.junit.jupiter.api.Assertions.*;

class TemplateAnnouncementTest {

    private TestH2 database;
    private StorageMapper mapper;
    private AsyncExecutor executor;
    private Config config;
    private AtomicBoolean vaultEnabled;
    private Set<UUID> invalidatedPlayers;
    private MailServiceImpl mailService;
    private TemplateServiceImpl templateService;

    private Server previousServer;
    private Map<UUID, OfflinePlayer> offlinePlayers;
    private ItemStack dummyIcon;
    private PlayerMailUser alice;
    private PlayerMailUser bob;
    private PluginMailUser pluginUser;

    @BeforeEach
    void setUp() throws Exception {
        offlinePlayers = new ConcurrentHashMap<>();
        Server mockServer = Mockito.mock(Server.class);
        PluginManager mockPluginManager = Mockito.mock(PluginManager.class);
        Mockito.when(mockServer.getPluginManager()).thenReturn(mockPluginManager);
        Mockito.when(mockServer.getOfflinePlayer(Mockito.any(UUID.class))).thenAnswer(inv -> {
            UUID id = inv.getArgument(0);
            return offlinePlayers.computeIfAbsent(id, uid -> {
                OfflinePlayer p = Mockito.mock(OfflinePlayer.class);
                Mockito.when(p.getUniqueId()).thenReturn(uid);
                Mockito.when(p.getName()).thenReturn("Unknown-" + uid.toString().substring(0, 6));
                Mockito.when(p.hasPlayedBefore()).thenReturn(true);
                return p;
            });
        });

        Field serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        previousServer = (Server) serverField.get(null);
        serverField.set(null, mockServer);

        dummyIcon = Mockito.mock(ItemStack.class);
        Mockito.when(dummyIcon.clone()).thenReturn(dummyIcon);
        ItemCodec codec = new ItemCodec() {
            @Override
            public byte[] serialize(ItemStack item) {
                return "mock-item".getBytes(StandardCharsets.UTF_8);
            }

            @Override
            public ItemStack deserialize(byte[] bytes) {
                return dummyIcon;
            }

            @Override
            public byte[] fallbackPreviewBytes() {
                return "fallback".getBytes(StandardCharsets.UTF_8);
            }
        };

        String jdbc = "jdbc:h2:mem:ann_test_" + UUID.randomUUID().toString().replace("-", "")
                + ";mode=MySQL;DB_CLOSE_DELAY=-1";
        mapper = new StorageMapper(codec);
        database = new TestH2(jdbc);
        database.initialize().join();

        executor = new AsyncExecutor("Test-Announce", 2);
        config = new Config();
        vaultEnabled = new AtomicBoolean(true);
        invalidatedPlayers = ConcurrentHashMap.newKeySet();

        mailService = new MailServiceImpl(
                database,
                mapper,
                executor,
                () -> config,
                vaultEnabled::get,
                new EventBusImpl()::post,
                (player, task) -> task.run(),
                net.sabafly.mailBox.configuration.Messages::new,
                MailServiceImpl.EconomyOperations.vaultDefault(),
                MailServiceImpl.PayoutAttachmentFactory.vaultDefault(),
                invalidatedPlayers::add);
        templateService = new TemplateServiceImpl(
                database,
                mapper,
                executor,
                mailService,
                () -> config,
                vaultEnabled::get,
                invalidatedPlayers::add);

        alice = mockPlayerUser("Alice");
        bob = mockPlayerUser("Bob");
        Plugin mockPlugin = Mockito.mock(Plugin.class);
        Mockito.when(mockPlugin.getName()).thenReturn("ShopPlugin");
        Mockito.when(mockPluginManager.getPlugin("ShopPlugin")).thenReturn(mockPlugin);
        pluginUser = PluginMailUser.createPlugin(UUID.randomUUID(), "ShopPlugin", "shop", mockPlugin, null);
        database.createUser(alice);
        database.createUser(bob);
        database.createUser(pluginUser);
    }

    @AfterEach
    void tearDown() throws Exception {
        executor.shutdown();
        database.closeAsync().join();
        Field serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        serverField.set(null, previousServer);
    }

    private PlayerMailUser mockPlayerUser(String name) {
        UUID id = UUID.randomUUID();
        OfflinePlayer player = Mockito.mock(OfflinePlayer.class);
        Mockito.when(player.getUniqueId()).thenReturn(id);
        Mockito.when(player.getName()).thenReturn(name);
        Mockito.when(player.hasPlayedBefore()).thenReturn(true);
        offlinePlayers.put(id, player);
        return new PlayerMailUser(player, Key.key("minecraft", name.toLowerCase(Locale.ROOT)));
    }

    @Test
    void announceBroadcastsToAllRegisteredPlayersOnlyAndSnapshotsAgainstEditsAndDeletion() {
        MailMetadata customMeta = MailMetadata.builder()
                .put(Key.key("event", "campaign"), "winter-2026")
                .build();
        CommandAttachment cmdAtt = new CommandAttachment(
                UUID.randomUUID(), "Reward", false, dummyIcon, null, Duration.ofDays(7), "give {player} diamond 1");
        MailTemplateImpl template = new MailTemplateImpl(
                UUID.randomUUID(),
                "Welcome {player}",
                "Hello {player}, claim your reward!",
                List.of(cmdAtt),
                false,
                SystemMailUser.SYSTEM_USER,
                null,
                null,
                null,
                null,
                0.0,
                customMeta);
        database.createMailTemplate(mapper.toStoredTemplate(template));

        LocalDateTime endAt = LocalDateTime.now().plusHours(2);
        TemplateAnnouncement announcement = templateService.announce(template.id(), endAt).join();

        assertEquals(2L, announcement.deliveredCount());
        assertEquals(template.id(), announcement.templateId());
        assertTrue(announcement.isActive(LocalDateTime.now()));
        assertTrue(invalidatedPlayers.contains(alice.id()));
        assertTrue(invalidatedPlayers.contains(bob.id()));

        // Existing registered players received personalized mail; system & plugin users did not
        List<StoredMail> aliceMails = new ArrayList<>(database.mails().getAllMails(alice, TriState.NOT_SET).join());
        List<StoredMail> bobMails = new ArrayList<>(database.mails().getAllMails(bob, TriState.NOT_SET).join());
        assertEquals(1, aliceMails.size());
        assertEquals(1, bobMails.size());
        assertTrue(database.mails().getAllMails(pluginUser, TriState.NOT_SET).join().isEmpty());
        assertTrue(database.mails().getAllMails(SystemMailUser.SYSTEM_USER, TriState.NOT_SET).join().isEmpty());

        MailImpl aliceMail = mapper.fromStoredMail(aliceMails.getFirst());
        assertEquals("Welcome Alice", aliceMail.subject());
        assertEquals("Hello Alice, claim your reward!", aliceMail.content());
        assertEquals(1, aliceMail.attachmentsInternal().size());
        assertEquals(MailMetadataKeys.SOURCE_TEMPLATE_ANNOUNCE,
                aliceMail.metadata().getString(MailMetadataKeys.SOURCE).orElseThrow());
        assertEquals(announcement.id(),
                aliceMail.metadata().getUuid(MailMetadataKeys.ANNOUNCEMENT_ID).orElseThrow());
        assertEquals(template.id(),
                aliceMail.metadata().getUuid(MailMetadataKeys.TEMPLATE_ID).orElseThrow());
        assertEquals("winter-2026",
                aliceMail.metadata().getString(Key.key("event", "campaign")).orElseThrow());

        // Edit and then delete the original template
        template.setSubject("Modified Subject");
        template.setContent("Modified Content");
        template.setAttachments(List.of());
        database.updateMailTemplate(mapper.toStoredTemplate(template));
        database.deleteMailTemplate(template.id());

        // New player joins before end_at -> must receive the original snapshotted content & attachment
        PlayerMailUser charlie = mockPlayerUser("Charlie");
        database.createUser(charlie);
        int deliveredFirst = templateService.deliverActiveAnnouncements(charlie);
        assertEquals(1, deliveredFirst);

        // Second login must be idempotent (no duplicate delivery)
        int deliveredSecond = templateService.deliverActiveAnnouncements(charlie);
        assertEquals(0, deliveredSecond);

        List<StoredMail> charlieMails = new ArrayList<>(database.mails().getAllMails(charlie, TriState.NOT_SET).join());
        assertEquals(1, charlieMails.size());
        assertEquals("Welcome Charlie", charlieMails.getFirst().subject());
        assertEquals("Hello Charlie, claim your reward!", charlieMails.getFirst().content());
        assertEquals(1, charlieMails.getFirst().attachments().size());

        // Stored announcement reflects updated deliveredCount and null templateId after deletion
        TemplateAnnouncement reloaded = templateService.findAnnouncement(announcement.id()).join().orElseThrow();
        assertNull(reloaded.templateId());
        assertEquals(3L, reloaded.deliveredCount());
    }

    @Test
    void oneShotAnnouncementDoesNotDeliverToNewPlayers() {
        MailTemplateImpl template = MailTemplateImpl.createNow(
                SystemMailUser.SYSTEM_USER, "One-Shot News", "Body", List.of());
        database.createMailTemplate(mapper.toStoredTemplate(template));

        TemplateAnnouncement announcement = templateService.announce(template.id(), null).join();
        assertEquals(2L, announcement.deliveredCount());
        assertNull(announcement.endAt());
        assertFalse(announcement.isActive(LocalDateTime.now()));

        PlayerMailUser newcomer = mockPlayerUser("Newcomer");
        database.createUser(newcomer);
        assertEquals(0, templateService.deliverActiveAnnouncements(newcomer));
        assertTrue(database.mails().getAllMails(newcomer, TriState.NOT_SET).join().isEmpty());
    }

    @Test
    void cancelledAnnouncementStopsDeliveringToNewPlayers() {
        MailTemplateImpl template = MailTemplateImpl.createNow(
                SystemMailUser.SYSTEM_USER, "Event Gift", "Body", List.of());
        database.createMailTemplate(mapper.toStoredTemplate(template));

        TemplateAnnouncement announcement = templateService.announce(template.id(), LocalDateTime.now().plusDays(1))
                .join();
        assertEquals(1L, templateService.countActiveAnnouncementsByTemplate(template.id()).join());

        assertTrue(templateService.cancelAnnouncement(announcement.id()).join());
        assertFalse(templateService.cancelAnnouncement(announcement.id()).join());
        assertEquals(0L, templateService.countActiveAnnouncementsByTemplate(template.id()).join());

        TemplateAnnouncement reloaded = templateService.findAnnouncement(announcement.id()).join().orElseThrow();
        assertTrue(reloaded.isCancelled());
        assertFalse(reloaded.isActive(LocalDateTime.now()));

        PlayerMailUser latePlayer = mockPlayerUser("Late");
        database.createUser(latePlayer);
        assertEquals(0, templateService.deliverActiveAnnouncements(latePlayer));
    }

    @Test
    void validatesPastEndAtAndCodTemplateConstraintsAndListsPaginated() {
        MailTemplateImpl regular = MailTemplateImpl.createNow(
                SystemMailUser.SYSTEM_USER, "Regular", "Body", List.of());
        database.createMailTemplate(mapper.toStoredTemplate(regular));

        CompletionException pastErr = assertThrows(CompletionException.class,
                () -> templateService.announce(regular.id(), LocalDateTime.now().minusMinutes(5)).join());
        assertInstanceOf(IllegalArgumentException.class, pastErr.getCause());

        // COD template without attachments should fail
        MailTemplateImpl emptyCod = new MailTemplateImpl(
                UUID.randomUUID(), "Empty COD", "Body", List.of(), false,
                SystemMailUser.SYSTEM_USER, null, null, null, null, 100.0);
        database.createMailTemplate(mapper.toStoredTemplate(emptyCod));
        CompletionException missingAttErr = assertThrows(CompletionException.class,
                () -> templateService.announce(emptyCod.id(), null).join());
        assertInstanceOf(MailException.class, missingAttErr.getCause());
        assertEquals(MailException.ErrorCode.MISSING_REQUIREMENTS,
                ((MailException) missingAttErr.getCause()).errorCode());

        // COD template with Vault attachment should fail (bypass Paper ItemType deserialization via in-memory lookup)
        CurrencyAttachment vaultAtt = new CurrencyAttachment(
                "Coins", false, dummyIcon, null, null, new BigDecimal("50.0"));
        MailTemplateImpl vaultCod = new MailTemplateImpl(
                UUID.randomUUID(), "Vault COD", "Body", List.of(vaultAtt), false,
                SystemMailUser.SYSTEM_USER, null, null, null, null, 100.0);
        database.registerInMemoryTemplate(mapper.toStoredTemplate(vaultCod));
        CompletionException vaultErr = assertThrows(CompletionException.class,
                () -> templateService.announce(vaultCod.id(), null).join());
        assertInstanceOf(MailException.class, vaultErr.getCause());
        assertEquals(MailException.ErrorCode.COD_INVALID_AMOUNT,
                ((MailException) vaultErr.getCause()).errorCode());

        // Issue two announcements and check listing
        templateService.announce(regular.id(), null).join();
        templateService.announce(regular.id(), LocalDateTime.now().plusHours(1)).join();
        Page<TemplateAnnouncement> allPage = templateService.listAnnouncements(1, 10).join();
        assertEquals(2L, allPage.totalItems());
        Page<TemplateAnnouncement> byTemplate = templateService.listAnnouncementsByTemplate(regular.id(), 1, 10).join();
        assertEquals(2L, byTemplate.totalItems());

        // Large page numbers must not overflow int OFFSET back to 0
        assertTrue(templateService.listAnnouncements(1_073_741_825, 4).join().items().isEmpty());
        assertTrue(templateService.listAnnouncementsByTemplate(regular.id(), 1_073_741_825, 4).join().items().isEmpty());
    }

    @Test
    void partialBroadcastFailureReturnsCreatedAnnouncementAndResumeDeliversOnlyRemainingRecipients() {
        MailTemplateImpl template = MailTemplateImpl.createNow(
                SystemMailUser.SYSTEM_USER, "One-Shot Recovery", "Body", List.of());
        database.createMailTemplate(mapper.toStoredTemplate(template));

        AtomicBoolean failBobOnce = new AtomicBoolean(true);
        database.setDeliveryFailurePredicate((user, _) -> user.id().equals(bob.id()) && failBobOnce.getAndSet(false));

        TemplateAnnouncement initial = templateService.announce(template.id(), null).join();
        assertEquals(1L, initial.deliveredCount());
        assertEquals(1, database.mails().getAllMails(alice, TriState.NOT_SET).join().size());
        assertEquals(0, database.mails().getAllMails(bob, TriState.NOT_SET).join().size());

        // Resume using the same announcement ID -> delivers only to Bob without duplicating Alice
        TemplateAnnouncement resumed = templateService.resumeAnnouncement(initial.id()).join();
        assertEquals(initial.id(), resumed.id());
        assertEquals(2L, resumed.deliveredCount());
        assertEquals(1, database.mails().getAllMails(alice, TriState.NOT_SET).join().size());
        assertEquals(1, database.mails().getAllMails(bob, TriState.NOT_SET).join().size());

        // Resuming a cancelled announcement must fail
        TemplateAnnouncement cancellable = templateService.announce(template.id(), LocalDateTime.now().plusHours(1)).join();
        assertTrue(templateService.cancelAnnouncement(cancellable.id()).join());
        CompletionException cancelledErr = assertThrows(CompletionException.class,
                () -> templateService.resumeAnnouncement(cancellable.id()).join());
        assertInstanceOf(IllegalStateException.class, cancelledErr.getCause());
    }

    @Test
    void deliverActiveAnnouncementsInvalidatesStatsCacheEvenWhenLaterDeliveryFails() {
        MailTemplateImpl first = MailTemplateImpl.createNow(
                SystemMailUser.SYSTEM_USER, "First Notice", "Body A", List.of());
        MailTemplateImpl second = MailTemplateImpl.createNow(
                SystemMailUser.SYSTEM_USER, "Second Notice", "Body B", List.of());
        database.createMailTemplate(mapper.toStoredTemplate(first));
        database.createMailTemplate(mapper.toStoredTemplate(second));

        TemplateAnnouncement annA = templateService.announce(first.id(), LocalDateTime.now().plusHours(2)).join();
        TemplateAnnouncement annB = templateService.announce(second.id(), LocalDateTime.now().plusHours(2)).join();

        PlayerMailUser dave = mockPlayerUser("Dave");
        database.createUser(dave);
        invalidatedPlayers.clear();

        // Fail on the second announcement delivered to Dave (regardless of ordering)
        AtomicBoolean firstSucceeded = new AtomicBoolean(false);
        database.setDeliveryFailurePredicate((user, ann) -> {
            if (!user.id().equals(dave.id())) {
                return false;
            }
            if (firstSucceeded.get()) {
                return true;
            }
            if (ann.id().equals(annA.id()) || ann.id().equals(annB.id())) {
                firstSucceeded.set(true);
            }
            return false;
        });

        assertThrows(MailException.class, () -> templateService.deliverActiveAnnouncements(dave));
        assertTrue(invalidatedPlayers.contains(dave.id()),
                "Stats cache must still be invalidated when at least one announcement was committed before failure");
        assertEquals(1, database.mails().getAllMails(dave, TriState.NOT_SET).join().size());
    }

    private static final class TestH2 extends H2DataStore {
        private final Map<UUID, StoredMailTemplate> inMemoryTemplates = new ConcurrentHashMap<>();
        private volatile BiPredicate<MailUser, StoredTemplateAnnouncement> deliveryFailurePredicate = (_, _) -> false;

        TestH2(String jdbcUrl) {
            super(jdbcUrl, Runnable::run, 4);
        }

        void registerInMemoryTemplate(StoredMailTemplate template) {
            inMemoryTemplates.put(template.id(), template);
        }

        void setDeliveryFailurePredicate(BiPredicate<MailUser, StoredTemplateAnnouncement> predicate) {
            this.deliveryFailurePredicate = predicate;
        }

        @Override
        public Optional<StoredMailTemplate> getMailTemplate(UUID uuid) {
            StoredMailTemplate cached = inMemoryTemplates.get(uuid);
            if (cached != null) {
                return Optional.of(cached);
            }
            return super.getMailTemplate(uuid);
        }

        @Override
        public boolean tryDeliverAnnouncementMail(
                MailUser user,
                StoredTemplateAnnouncement announcement,
                StoredMail mail) {
            if (deliveryFailurePredicate.test(user, announcement)) {
                throw MailException.databaseError("Injected delivery failure", new RuntimeException("boom"));
            }
            return super.tryDeliverAnnouncementMail(user, announcement, mail);
        }
    }
}
