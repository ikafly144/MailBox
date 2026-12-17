package net.sabafly.mailBox.database;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.util.TriState;
import net.sabafly.mailBox.configuration.Config;
import net.sabafly.mailBox.configuration.ConfigLoader;
import net.sabafly.mailBox.module.builtin.storage.h2.H2DataStore;
import net.sabafly.mailBox.module.builtin.storage.h2.H2DataStoreConfig;
import net.sabafly.mailBox.storage.StorageMapper;
import net.sabafly.mailbox.api.storage.LoginNotificationSummary;
import net.sabafly.mailbox.api.storage.PlayerMailStats;
import net.sabafly.mailbox.api.storage.StoredMail;
import net.sabafly.mailbox.api.storage.StoredMailTemplate;
import net.sabafly.mailbox.api.storage.UserTemplateKey;
import net.sabafly.mailBox.mail.IAttachment;
import net.sabafly.mailBox.mail.MailImpl;
import net.sabafly.mailBox.mail.MailTemplateImpl;
import net.sabafly.mailBox.mail.PluginMailUser;
import net.sabafly.mailBox.mail.SystemMailUser;
import net.sabafly.mailBox.mail.attachments.CommandAttachment;
import net.sabafly.mailBox.mail.attachments.ItemAttachment;
import net.sabafly.mailbox.api.model.CodStatus;
import net.sabafly.mailbox.api.model.MailMetadata;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.query.MailQuery;
import net.sabafly.mailbox.api.query.MailSort;
import net.sabafly.mailbox.api.query.MetadataFilter;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

class DatabaseOptimizationTest {

    private H2DataStore database;
    private StorageMapper mapper;
    private ItemStack dummyIcon;
    private MailUser alice;
    private MailUser bob;

    @BeforeEach
    void setUp() {
        dummyIcon = Mockito.mock(ItemStack.class);
        when(dummyIcon.clone()).thenReturn(dummyIcon);

        ItemCodec stubCodec = new ItemCodec() {
            @Override
            public byte[] serialize(ItemStack item) {
                return "ITEM".getBytes(StandardCharsets.UTF_8);
            }

            @Override
            public ItemStack deserialize(byte[] bytes) {
                return dummyIcon;
            }

            @Override
            public byte[] fallbackPreviewBytes() {
                return "FALLBACK".getBytes(StandardCharsets.UTF_8);
            }
        };

        String jdbcUrl = "jdbc:h2:mem:db_opt_test_" + UUID.randomUUID() + ";mode=MySQL;DB_CLOSE_DELAY=-1";
        // Restrict pool size to 1 to prove zero nested getConnection() calls anywhere
        mapper = new StorageMapper(stubCodec);
        database = new H2DataStore(jdbcUrl, Runnable::run, 1);
        database.initialize().join();

        alice = SystemMailUser.createUser(UUID.randomUUID(), "Alice", "alice", null);
        bob = PluginMailUser.createPlugin(UUID.randomUUID(), "ShopBot", "shop", null, null);
        database.getOrCreateUser(alice);
        database.getOrCreateUser(bob);
    }

    @AfterEach
    void tearDown() {
        database.closeAsync().join();
    }

    @Test
    void singleConnectionPoolCompletesAllOperationsWithoutDeadlock() {
        database.reload().join();

        MailUser charlie = SystemMailUser.createUser(UUID.randomUUID(), "Charlie", "charlie", null);
        assertTrue(database.createUser(charlie));
        assertFalse(database.createUser(charlie));
        assertTrue(database.isUserExists(charlie.id()));

        Map<UUID, MailUser> batchUsers = database.getUsersByIds(List.of(alice.id(), bob.id(), charlie.id()));
        assertEquals(3, batchUsers.size());
        List<Key> addresses = database.getAllUserAddresses();
        assertTrue(addresses.contains(alice.key()));
        assertTrue(addresses.contains(bob.key()));

        LocalDateTime now = LocalDateTime.now();
        IAttachment<?, ?> att1 = new ItemAttachment(
                UUID.randomUUID(), "Sword", false, dummyIcon, now, Duration.ofDays(1), dummyIcon);
        IAttachment<?, ?> att2 = new CommandAttachment(
                UUID.randomUUID(), "Reward", false, dummyIcon, now, Duration.ofDays(1), "say hi");
        Key metaKey = Key.key("shop", "tx");

        MailImpl mail = new MailImpl(
                UUID.randomUUID(), bob, alice, "Bundle", "Body",
                List.of(att1, att2), false, now, 50.0, CodStatus.PENDING, now.minusMinutes(1), null,
                MailMetadata.of(metaKey, "TX-1"));
        database.createMail(mapper.toStoredMail(mail));

        att1.setOpened(true);
        database.updateMail(mapper.toStoredMail(mail));

        MailImpl loaded = mapper.fromStoredMail(database.getMail(mail.id()).orElseThrow());
        assertEquals(2, loaded.attachmentsInternal().size());
        assertEquals("TX-1", loaded.metadata().getString(metaKey).orElseThrow());
        assertEquals(1, database.mails().getMails(alice, TriState.FALSE, 10, 0).join().size());
        assertEquals(1, database.queryMails(alice, MailQuery.defaultQuery()).size());
        assertEquals(1, database.getMailsByIds(List.of(mail.id())).size());
        assertEquals(1, database.getAllUserNotification(alice).size());
        assertEquals(1, database.getExpiredPendingCodMails(now).size());
        assertEquals(1, database.queryMailsByMetadata(
                List.of(MetadataFilter.equalsValue(metaKey, "TX-1")), MailSort.NEWEST_FIRST, 1, 10).size());

        IAttachment<?, ?> tplAttKeep = new CommandAttachment(
                UUID.randomUUID(), "KeepCmd", false, dummyIcon, null, Duration.ofDays(1), "say keep");
        IAttachment<?, ?> tplAttRemove = new CommandAttachment(
                UUID.randomUUID(), "RemoveCmd", false, dummyIcon, null, Duration.ofDays(1), "say old");
        IAttachment<?, ?> tplAttAdd = new CommandAttachment(
                UUID.randomUUID(), "AddCmd", false, dummyIcon, null, Duration.ofDays(1), "say new");

        MailTemplateImpl template = new MailTemplateImpl(
                UUID.randomUUID(), "DailyGift", "Content",
                List.of(tplAttKeep, tplAttRemove), true, bob,
                now.minusHours(1), now.plusHours(1), Duration.ofHours(1), null, 0.0,
                MailMetadata.of(metaKey, "TPL-1"));
        database.createMailTemplate(mapper.toStoredTemplate(template));

        template.setAttachments(List.of(tplAttKeep, tplAttAdd));
        template.setMetadata(MailMetadata.of(metaKey, "TPL-2"));
        database.updateMailTemplate(mapper.toStoredTemplate(template));

        MailTemplateImpl reloadedTemplate = mapper.fromStoredTemplate(database.getMailTemplate(template.id()).orElseThrow());
        assertEquals(List.of(tplAttKeep.getId(), tplAttAdd.getId()),
                reloadedTemplate.attachmentsInternal().stream().map(IAttachment::getId).toList());
        assertEquals("TPL-2", reloadedTemplate.metadata().getString(metaKey).orElseThrow());
        assertEquals(1, database.getAllMailTemplates().size());
        assertEquals(List.of("DailyGift"), database.getAllTemplateSubjects());
        assertEquals(1, database.getActiveAutoSendTemplates(now).size());
        assertTrue(database.existsMailTemplateBySubject("DailyGift"));
        assertTrue(database.getMailTemplateBySubject("dailygift", true).isPresent());

        MailImpl delivered = template.createAutoSendMail(alice, 0);
        assertTrue(database.tryDeliverAutoSendMail(alice, template.id(), 0, template.interval(), mapper.toStoredMail(delivered)));
        assertFalse(database.tryDeliverAutoSendMail(alice, template.id(), 0, template.interval(), mapper.toStoredMail(template.createAutoSendMail(alice, 0))));
        assertEquals(1, database.getUserTemplates(alice, 1).size());
        assertEquals(1, database.getUserTemplatesByTemplate(template.id(), 0, 1).size());
        assertEquals(1, database.getUserTemplateTimesBatch(List.of(alice.id()), List.of(template.id())).size());

        assertEquals(2, database.consumeUnreadNotificationCounts(List.of(alice.id())).getOrDefault(alice.id(), 0));
        LoginNotificationSummary summary = database.getLoginNotificationSummary(alice);
        assertEquals(2, summary.unreadMails());
        assertEquals(1, summary.pendingCodMails());

        database.deleteMails(List.of(mail.id(), delivered.id()));
        database.deleteMailTemplate(reloadedTemplate.id());
        assertTrue(database.getMail(mail.id()).isEmpty());
        assertTrue(database.getMailTemplate(reloadedTemplate.id()).isEmpty());
    }

    @Test
    void consumeUnreadNotificationCountsTracksUnreadAndDeletesConsumed() {
        LocalDateTime now = LocalDateTime.now();
        MailImpl aliceUnread = new MailImpl(UUID.randomUUID(), bob, alice, "U1", "b", List.of(), false, now);
        MailImpl aliceRead = new MailImpl(UUID.randomUUID(), bob, alice, "R1", "b", List.of(), true, now);
        MailImpl bobUnread = new MailImpl(UUID.randomUUID(), alice, bob, "U2", "b", List.of(), false, now);

        database.createMail(mapper.toStoredMail(aliceUnread));
        database.createMail(mapper.toStoredMail(aliceRead));
        database.createMail(mapper.toStoredMail(bobUnread));

        Map<UUID, Integer> counts = database.consumeUnreadNotificationCounts(List.of(alice.id(), bob.id()));
        assertEquals(1, counts.get(alice.id()));
        assertEquals(1, counts.get(bob.id()));

        assertTrue(database.consumeUnreadNotificationCounts(List.of(alice.id(), bob.id())).isEmpty());
        assertTrue(database.getAllUserNotification(alice).isEmpty());

        MailImpl subsequent = new MailImpl(UUID.randomUUID(), bob, alice, "U3", "b", List.of(), false, now);
        database.createMail(mapper.toStoredMail(subsequent));
        assertEquals(1, database.getAllUserNotification(alice).size());
        assertEquals(1, database.consumeUnreadNotificationCounts(List.of(alice.id())).get(alice.id()));
    }

    @Test
    void loginNotificationSummaryCountsAccurately() {
        LocalDateTime now = LocalDateTime.now();

        IAttachment<?, ?> unclaimedActive = new ItemAttachment(
                UUID.randomUUID(), "Gem", false, dummyIcon, now, Duration.ofDays(1), dummyIcon);
        IAttachment<?, ?> claimed = new CommandAttachment(
                UUID.randomUUID(), "Claimed", true, dummyIcon, now, Duration.ofDays(1), "say 1");
        IAttachment<?, ?> expired = new CommandAttachment(
                UUID.randomUUID(), "Expired", false, dummyIcon, now.minusHours(2), Duration.ofHours(1), "say 2");
        IAttachment<?, ?> readMailUnclaimed = new ItemAttachment(
                UUID.randomUUID(), "Coin", false, dummyIcon, now, Duration.ofDays(1), dummyIcon);
        IAttachment<?, ?> pendingCodAtt = new ItemAttachment(
                UUID.randomUUID(), "Locked", false, dummyIcon, now, Duration.ofDays(1), dummyIcon);
        IAttachment<?, ?> paidCodAtt = new ItemAttachment(
                UUID.randomUUID(), "Unlocked", false, dummyIcon, now, Duration.ofDays(1), dummyIcon);

        database.createMail(mapper.toStoredMail(new MailImpl(UUID.randomUUID(), bob, alice, "M1", "c",
                List.of(unclaimedActive, claimed, expired), false, now)));
        database.createMail(mapper.toStoredMail(new MailImpl(UUID.randomUUID(), bob, alice, "M2", "c",
                List.of(readMailUnclaimed), true, now)));
        database.createMail(mapper.toStoredMail(new MailImpl(UUID.randomUUID(), bob, alice, "M3", "c",
                List.of(pendingCodAtt), false, now, 100.0, CodStatus.PENDING, now.plusDays(1), null)));
        database.createMail(mapper.toStoredMail(new MailImpl(UUID.randomUUID(), bob, alice, "M4", "c",
                List.of(paidCodAtt), true, now, 100.0, CodStatus.PAID, now.plusDays(1), now)));

        LoginNotificationSummary summary = database.getLoginNotificationSummary(alice);
        assertEquals(2, summary.unreadMails());
        assertEquals(3, summary.unclaimedAttachments());
        assertEquals(1, summary.pendingCodMails());
    }

    @Test
    void activeAutoSendTemplatesSubjectLookupAndBatchUserTemplatesWork() {
        LocalDateTime now = LocalDateTime.now();
        MailTemplateImpl active = new MailTemplateImpl(
                UUID.randomUUID(), "WeeklyBonus", "Body", List.of(), true,
                bob, now.minusHours(1), now.plusHours(1), Duration.ofHours(1), null);
        MailTemplateImpl future = new MailTemplateImpl(
                UUID.randomUUID(), "FutureBonus", "Body", List.of(), true,
                bob, now.plusHours(1), now.plusHours(2), Duration.ofHours(1), null);
        MailTemplateImpl expired = new MailTemplateImpl(
                UUID.randomUUID(), "ExpiredBonus", "Body", List.of(), true,
                bob, now.minusHours(2), now.minusHours(1), Duration.ofHours(1), null);
        MailTemplateImpl disabled = new MailTemplateImpl(
                UUID.randomUUID(), "ManualMail", "Body", List.of(), false,
                bob, now.minusHours(1), now.plusHours(1), Duration.ofHours(1), null);

        database.createMailTemplate(mapper.toStoredTemplate(active));
        database.createMailTemplate(mapper.toStoredTemplate(future));
        database.createMailTemplate(mapper.toStoredTemplate(expired));
        database.createMailTemplate(mapper.toStoredTemplate(disabled));

        List<StoredMailTemplate> activeList = database.getActiveAutoSendTemplates(now);
        assertEquals(List.of(active.id()), activeList.stream().map(StoredMailTemplate::id).toList());

        assertTrue(database.existsMailTemplateBySubject("WeeklyBonus"));
        assertFalse(database.existsMailTemplateBySubject("weeklybonus"));
        assertTrue(database.getMailTemplateBySubject("weeklybonus", false).isEmpty());
        assertEquals(active.id(), database.getMailTemplateBySubject("weeklybonus", true).orElseThrow().id());

        MailImpl mail = active.createAutoSendMail(alice, 1);
        assertTrue(database.tryDeliverAutoSendMail(alice, active.id(), 1, active.interval(), mapper.toStoredMail(mail)));
        assertFalse(database.tryDeliverAutoSendMail(alice, active.id(), 1, active.interval(), mapper.toStoredMail(active.createAutoSendMail(alice, 1))));

        Map<UserTemplateKey, LocalDateTime> times = database.getUserTemplateTimesBatch(
                List.of(alice.id(), bob.id()),
                List.of(active.id(), future.id()));
        assertEquals(1, times.size());
        assertTrue(times.containsKey(new UserTemplateKey(alice.id(), active.id(), 1)));
    }

    @Test
    void reloadCreatesAllSecondaryIndexesIdempotently() throws Exception {
        database.reload().join();

        Map<String, Set<String>> expected = Map.of(
                "mailbox_mail_metadata", Set.of("idx_mailbox_mail_metadata_key"),
                "mailbox_mails", Set.of(
                        "idx_mailbox_mails_receiver_sent",
                        "idx_mailbox_mails_receiver_read_sent",
                        "idx_mailbox_mails_cod_pending"),
                "mailbox_mail_attachments", Set.of("idx_mailbox_mail_attachments_mail_received"),
                "mailbox_template_attachments", Set.of("idx_mailbox_template_attachments_template"),
                "mailbox_templates", Set.of(
                        "idx_mailbox_templates_sender",
                        "idx_mailbox_templates_auto_send",
                        "idx_mailbox_templates_title"),
                "mailbox_user_notifications", Set.of(
                        "idx_mailbox_user_notifications_user_sent",
                        "idx_mailbox_user_notifications_mail"),
                "mailbox_user_templates", Set.of("idx_mailbox_user_templates_template"));

        try (Connection conn = database.getConnection()) {
            DatabaseMetaData meta = conn.getMetaData();
            String catalog = conn.getCatalog();
            String schema = conn.getSchema();
            Map<String, String> actualTables = new HashMap<>();
            try (ResultSet tables = meta.getTables(catalog, schema, "%", new String[] { "TABLE" })) {
                while (tables.next()) {
                    String tbl = tables.getString("TABLE_NAME");
                    if (tbl != null) {
                        actualTables.put(tbl.toLowerCase(Locale.ROOT), tbl);
                    }
                }
            }

            for (Map.Entry<String, Set<String>> entry : expected.entrySet()) {
                String actualTable = actualTables.getOrDefault(entry.getKey(), entry.getKey());
                Set<String> foundIndexes = new HashSet<>();
                try (ResultSet rs = meta.getIndexInfo(catalog, schema, actualTable, false, true)) {
                    while (rs.next()) {
                        String idx = rs.getString("INDEX_NAME");
                        if (idx != null) {
                            foundIndexes.add(idx.toLowerCase(Locale.ROOT));
                        }
                    }
                }
                for (String expectedIdx : entry.getValue()) {
                    assertTrue(foundIndexes.contains(expectedIdx),
                            "Missing index " + expectedIdx + " on table " + actualTable + " (found: " + foundIndexes
                                    + ")");
                }
            }
        }
    }

    @Test
    void configBackwardCompatibilityPopulatesPoolDefaults(@TempDir Path tempDir) throws Exception {
        String legacyYaml = """
                locale: en
                database:
                  type: H2
                  host: localhost
                  port: 3306
                  database: mailBox
                  username: root
                  password: password
                """;
        Files.writeString(tempDir.resolve("config.yml"), legacyYaml, StandardCharsets.UTF_8);

        ConfigLoader loader = new ConfigLoader(tempDir);
        loader.reload();
        Config config = loader.config();

        assertEquals("h2", config.storage.provider);
        H2DataStoreConfig h2Config = H2DataStoreConfig.loadOrMigrate(
                tempDir.resolve("modules/h2-datastore/config.yml"), loader);
        assertEquals("../../data", h2Config.file);
        assertNotNull(h2Config.pool);
        assertEquals(10, h2Config.pool.maximumPoolSize);
        assertEquals(10, h2Config.pool.minimumIdle);
        assertEquals(5000L, h2Config.pool.connectionTimeoutMs);
        assertEquals(1_800_000L, h2Config.pool.maxLifetimeMs);
        assertEquals(60_000L, h2Config.pool.keepaliveTimeMs);
        assertEquals(0L, h2Config.pool.leakDetectionThresholdMs);

        assertNotNull(config.notification);
        assertNotNull(config.notification.channels);
        assertTrue(config.notification.channel("chat").enabled);
        assertTrue(config.notification.channel("chat").newMail);
        assertTrue(config.notification.channel("toast").enabled);
        assertNotNull(config.placeholder);
        assertEquals(10, config.placeholder.cacheTtlSeconds);
        assertEquals("∞", config.placeholder.unlimitedSymbol);
    }

    @Test
    void playerMailStatsCountsAndLatestMailAccurately() throws Exception {
        assertEquals(PlayerMailStats.EMPTY, database.getPlayerMailStats(alice.id()));

        LocalDateTime now = LocalDateTime.now();
        IAttachment<?, ?> unclaimedActive = new ItemAttachment(
                UUID.randomUUID(), "Gem", false, dummyIcon, now, Duration.ofDays(1), dummyIcon);
        IAttachment<?, ?> claimed = new CommandAttachment(
                UUID.randomUUID(), "Claimed", true, dummyIcon, now, Duration.ofDays(1), "say 1");
        IAttachment<?, ?> expired = new CommandAttachment(
                UUID.randomUUID(), "Expired", false, dummyIcon, now.minusHours(2), Duration.ofHours(1), "say 2");
        IAttachment<?, ?> pendingCodAtt = new ItemAttachment(
                UUID.randomUUID(), "Locked", false, dummyIcon, now, Duration.ofDays(1), dummyIcon);
        IAttachment<?, ?> paidCodAtt = new ItemAttachment(
                UUID.randomUUID(), "Unlocked", false, dummyIcon, now, Duration.ofDays(1), dummyIcon);

        database.createMail(mapper.toStoredMail(new MailImpl(UUID.randomUUID(), bob, alice, "Old Mail", "c",
                List.of(unclaimedActive, claimed, expired), false, now.minusMinutes(10))));
        database.createMail(mapper.toStoredMail(new MailImpl(UUID.randomUUID(), bob, alice, "Pending COD", "c",
                List.of(pendingCodAtt), false, now.minusMinutes(5), 100.0, CodStatus.PENDING, now.plusDays(1), null)));
        database.createMail(mapper.toStoredMail(new MailImpl(UUID.randomUUID(), bob, alice, "<gold>Latest Mail</gold>", "c",
                List.of(paidCodAtt), true, now, 50.0, CodStatus.PAID, now.plusDays(1), now)));

        PlayerMailStats stats = database.getPlayerMailStats(alice.id());
        assertEquals(3, stats.totalMails());
        assertEquals(2, stats.unreadMails());
        assertEquals(1, stats.readMails());
        assertEquals(2L, stats.unclaimedAttachments());
        assertEquals(1, stats.pendingCodMails());
        assertEquals("<gold>Latest Mail</gold>", stats.latestSubject());
        assertEquals("ShopBot", stats.latestSenderName());

        // Verify ON DELETE SET NULL sender fallback
        MailUser tempSender = SystemMailUser.createUser(UUID.randomUUID(), "TempSender", "temp_sender", null);
        database.getOrCreateUser(tempSender);
        database.createMail(mapper.toStoredMail(new MailImpl(UUID.randomUUID(), tempSender, alice, "Orphaned", "c",
                List.of(), false, now.plusMinutes(1))));
        try (Connection conn = database.getConnection();
                var stmt = conn.prepareStatement("DELETE FROM mailbox_users WHERE uuid = ?")) {
            stmt.setString(1, tempSender.id().toString());
            stmt.executeUpdate();
        }

        PlayerMailStats afterDelete = database.getPlayerMailStats(alice.id());
        assertEquals(4, afterDelete.totalMails());
        assertEquals("Orphaned", afterDelete.latestSubject());
        assertEquals(SystemMailUser.SYSTEM_USER.name(), afterDelete.latestSenderName());
    }
}
