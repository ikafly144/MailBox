package net.sabafly.mailbox.paper.database;

import net.sabafly.mailbox.paper.TestStorageMappers;
import net.sabafly.mailbox.api.attachment.AttachmentIcon;
import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.common.storage.h2.H2DataStore;
import net.sabafly.mailbox.common.storage.StorageMapper;
import net.sabafly.mailbox.api.storage.StoredMail;
import net.sabafly.mailbox.api.storage.StoredMailTemplate;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import net.sabafly.mailbox.common.mail.MailImpl;
import net.sabafly.mailbox.common.mail.MailTemplateImpl;
import net.sabafly.mailbox.paper.mail.PluginMailUser;
import net.sabafly.mailbox.common.model.SystemMailUser;
import net.sabafly.mailbox.common.mail.attachments.CommonCommandAttachment;
import net.sabafly.mailbox.common.mail.attachments.CommonMessageAttachment;
import net.sabafly.mailbox.paper.mail.attachments.ItemAttachment;
import net.sabafly.mailbox.api.model.CodStatus;
import net.sabafly.mailbox.api.model.MailMetadata;
import net.sabafly.mailbox.api.model.MailMetadataKeys;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.query.AttachmentFilter;
import net.sabafly.mailbox.api.query.CodFilter;
import net.sabafly.mailbox.api.query.MailQuery;
import net.sabafly.mailbox.api.query.MailSort;
import net.sabafly.mailbox.api.query.MetadataFilter;
import net.sabafly.mailbox.api.query.ReadFilter;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

class DatabaseQueryTest {

        private H2DataStore database;
        private StorageMapper mapper;
        private ItemStack dummyIcon;
        private MailUser alice;
        private MailUser bob;

        @BeforeEach
        void setUp() {
                dummyIcon = Mockito.mock(ItemStack.class);
                when(dummyIcon.clone()).thenReturn(dummyIcon);
        when(dummyIcon.serializeAsBytes()).thenReturn("ITEM".getBytes(StandardCharsets.UTF_8));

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

                String jdbcUrl = "jdbc:h2:mem:db_query_test_" + UUID.randomUUID() + ";mode=MySQL;DB_CLOSE_DELAY=-1";
                mapper = TestStorageMappers.mapper(stubCodec);
                database = new H2DataStore(jdbcUrl, Runnable::run);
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

        private MailImpl createMail(
                        MailUser sender,
                        MailUser receiver,
                        String subject,
                        String content,
                        boolean read,
                        LocalDateTime sentAt,
                        List<CommonAttachment<?>> attachments) {
                MailImpl mail = new MailImpl(UUID.randomUUID(), sender, receiver, subject, content, attachments, read,
                                sentAt);
                database.createMail(mapper.toStoredMail(mail));
                return mail;
        }

        @Test
        void searchEscapesWildcardsAndMatchesSubjectContentAndSenderAddress() {
                LocalDateTime now = LocalDateTime.now();
                createMail(bob, alice, "Weekly Reward", "Claim your gems!", false, now.minusMinutes(3), List.of());
                createMail(SystemMailUser.SYSTEM_USER, alice, "100%_bonus! notice", "Normal body", false,
                                now.minusMinutes(2), List.of());
                createMail(SystemMailUser.SYSTEM_USER, alice, "1000X bonus notice", "Other body", false,
                                now.minusMinutes(1), List.of());

                List<StoredMail> byWildcard = database.queryMails(alice,
                                MailQuery.builder().searchText("100%_bonus!").build());
                assertEquals(1, byWildcard.size());
                assertEquals("100%_bonus! notice", byWildcard.getFirst().subject());

                List<StoredMail> byContent = database.queryMails(alice, MailQuery.builder().searchText("GEMS").build());
                assertEquals(1, byContent.size());
                assertEquals("Weekly Reward", byContent.getFirst().subject());

                List<StoredMail> bySender = database.queryMails(alice,
                                MailQuery.builder().searchText("shop:shopbot").build());
                assertEquals(1, bySender.size());
                assertEquals("Weekly Reward", bySender.getFirst().subject());
        }

        @Test
        void filtersByReadAndUnclaimedAttachmentAndExcludesExpired() {
                LocalDateTime now = LocalDateTime.now();

                CommonAttachment<?> unclaimedActive = new ItemAttachment(
                                UUID.randomUUID(), "Diamond", false, AttachmentIcon.defaultIcon(), now, Duration.ofDays(7), dummyIcon);
                CommonAttachment<?> claimedAtt = new CommonCommandAttachment(
                                UUID.randomUUID(), "ClaimedCmd", true, AttachmentIcon.defaultIcon(), now, Duration.ofDays(7), "say hi");
                CommonAttachment<?> expiredUnclaimed = new CommonCommandAttachment(
                                UUID.randomUUID(), "ExpiredCmd", false, AttachmentIcon.defaultIcon(), now.minusHours(2),
                                Duration.ofHours(1), "say expired");

                MailImpl m1 = createMail(bob, alice, "Unclaimed Active", "c1", false, now.minusMinutes(4),
                                List.of(unclaimedActive));
                MailImpl m2 = createMail(bob, alice, "Claimed Only", "c2", true, now.minusMinutes(3),
                                List.of(claimedAtt));
                MailImpl m3 = createMail(bob, alice, "Expired Only", "c3", false, now.minusHours(2),
                                List.of(expiredUnclaimed));
                MailImpl m4 = createMail(bob, alice, "No Attachments", "c4", true, now.minusMinutes(1), List.of());

                List<StoredMail> unread = database.queryMails(alice,
                                MailQuery.builder().readFilter(ReadFilter.UNREAD).build());
                assertEquals(List.of(m1.id(), m3.id()), unread.stream().map(StoredMail::id).toList());

                List<StoredMail> read = database.queryMails(alice,
                                MailQuery.builder().readFilter(ReadFilter.READ).build());
                assertEquals(List.of(m4.id(), m2.id()), read.stream().map(StoredMail::id).toList());

                List<StoredMail> hasUnclaimed = database.queryMails(alice,
                                MailQuery.builder().attachmentFilter(AttachmentFilter.HAS_UNCLAIMED).build());
                assertEquals(List.of(m1.id()), hasUnclaimed.stream().map(StoredMail::id).toList());

                List<StoredMail> none = database.queryMails(alice,
                                MailQuery.builder().attachmentFilter(AttachmentFilter.NONE).build());
                assertEquals(List.of(m4.id()), none.stream().map(StoredMail::id).toList());
        }

        @Test
        void sortsPaginatesAndExecutesBulkReadAndDelete() {
                LocalDateTime base = LocalDateTime.now().minusMinutes(10);
                MailImpl oldestRead = createMail(bob, alice, "M1", "b1", true, base.plusMinutes(1), List.of());
                MailImpl middleUnread = createMail(bob, alice, "M2", "b2", false, base.plusMinutes(2), List.of());
                MailImpl newestRead = createMail(bob, alice, "M3", "b3", true, base.plusMinutes(3), List.of());

                List<StoredMail> unreadFirst = database.queryMails(alice,
                                MailQuery.builder().sort(MailSort.UNREAD_FIRST).build());
                assertEquals(List.of(middleUnread.id(), newestRead.id(), oldestRead.id()),
                                unreadFirst.stream().map(StoredMail::id).toList());

                MailQuery page1Query = MailQuery.builder().sort(MailSort.OLDEST_FIRST).page(1).pageSize(2).build();
                MailQuery page2Query = MailQuery.builder().sort(MailSort.OLDEST_FIRST).page(2).pageSize(2).build();
                assertEquals(3L, database.countMails(alice, page1Query));
                assertEquals(List.of(oldestRead.id(), middleUnread.id()),
                                database.queryMails(alice, page1Query).stream().map(StoredMail::id).toList());
                assertEquals(List.of(newestRead.id()),
                                database.queryMails(alice, page2Query).stream().map(StoredMail::id).toList());

                int updated = database.markMailsRead(List.of(middleUnread.id()), true);
                assertEquals(1, updated);
                assertTrue(database.getMail(middleUnread.id()).orElseThrow().read());

                int deleted = database.deleteMails(List.of(oldestRead.id(), middleUnread.id()));
                assertEquals(2, deleted);
                assertEquals(1L, database.countMails(alice, MailQuery.defaultQuery()));
        }

        @Test
        void codFieldsPersistFilterCasTransitionAndResetReceiveTime() {
                LocalDateTime now = LocalDateTime.now();

                CommonAttachment<?> pendingAtt = new CommonCommandAttachment(
                                UUID.randomUUID(), "PendingCmd", false, AttachmentIcon.defaultIcon(), now.minusHours(5),
                                Duration.ofDays(7), "say pending");
                CommonAttachment<?> paidAtt = new CommonCommandAttachment(
                                UUID.randomUUID(), "PaidCmd", false, AttachmentIcon.defaultIcon(), now.minusHours(5), Duration.ofDays(7),
                                "say paid");
                CommonAttachment<?> expiredAtt = new CommonCommandAttachment(
                                UUID.randomUUID(), "ExpiredCodCmd", false, AttachmentIcon.defaultIcon(), now.minusHours(5),
                                Duration.ofDays(7), "say exp");

                MailImpl pendingCod = new MailImpl(
                                UUID.randomUUID(), bob, alice, "Pending COD", "body", List.of(pendingAtt),
                                false, now.minusMinutes(10), 150.0, CodStatus.PENDING, now.plusDays(1), null);
                MailImpl paidCod = new MailImpl(
                                UUID.randomUUID(), bob, alice, "Paid COD", "body", List.of(paidAtt),
                                false, now.minusMinutes(9), 200.0, CodStatus.PAID, now.plusDays(1),
                                now.minusMinutes(1));
                MailImpl overdueCod = new MailImpl(
                                UUID.randomUUID(), bob, alice, "Overdue COD", "body", List.of(expiredAtt),
                                false, now.minusHours(5), 300.0, CodStatus.PENDING, now.minusMinutes(5), null);
                MailImpl regular = createMail(bob, alice, "Normal", "body", false, now, List.of());

                database.createMail(mapper.toStoredMail(pendingCod));
                database.createMail(mapper.toStoredMail(paidCod));
                database.createMail(mapper.toStoredMail(overdueCod));

                MailImpl loadedPending = mapper.fromStoredMail(database.getMail(pendingCod.id()).orElseThrow());
                assertEquals(150.0, loadedPending.codPrice());
                assertEquals(CodStatus.PENDING, loadedPending.codStatus());
                assertNotNull(loadedPending.codExpiresAt());
                assertNull(loadedPending.codPaidAt());

                // CodFilter queries
                assertEquals(List.of(pendingCod.id(), overdueCod.id()),
                                database.queryMails(alice, MailQuery.builder().codFilter(CodFilter.PENDING).build())
                                                .stream().map(StoredMail::id).toList());
                assertEquals(List.of(paidCod.id()),
                                database.queryMails(alice, MailQuery.builder().codFilter(CodFilter.PAID).build())
                                                .stream().map(StoredMail::id).toList());
                assertEquals(List.of(regular.id()),
                                database.queryMails(alice, MailQuery.builder().codFilter(CodFilter.NON_COD).build())
                                                .stream().map(StoredMail::id).toList());

                // HAS_UNCLAIMED excludes PENDING COD mails
                assertEquals(List.of(paidCod.id()),
                                database.queryMails(alice,
                                                MailQuery.builder().attachmentFilter(AttachmentFilter.HAS_UNCLAIMED)
                                                                .build())
                                                .stream().map(StoredMail::id).toList());

                // Expired pending COD query returns only overdue pending mail
                List<StoredMail> expiredList = database.getExpiredPendingCodMails(now);
                assertEquals(List.of(overdueCod.id()), expiredList.stream().map(StoredMail::id).toList());

                // CAS prevents paying an already overdue COD mail when requireNotExpiredAt is
                // provided
                assertFalse(database.transitionCodStatus(overdueCod.id(), CodStatus.PENDING, CodStatus.PAID, now, now));
                assertTrue(database.transitionCodStatus(overdueCod.id(), CodStatus.PENDING, CodStatus.EXPIRED, null,
                                null));
                assertFalse(database.transitionCodStatus(overdueCod.id(), CodStatus.PENDING, CodStatus.EXPIRED, null,
                                null));

                // CAS succeeds once on valid pending mail, fails second time
                assertTrue(database.transitionCodStatus(pendingCod.id(), CodStatus.PENDING, CodStatus.PAID, now, now));
                assertFalse(database.transitionCodStatus(pendingCod.id(), CodStatus.PENDING, CodStatus.PAID, now, now));

                LocalDateTime resetTime = now.plusMinutes(1);
                database.resetMailAttachmentsReceiveTime(pendingCod.id(), resetTime);
                MailImpl reloaded = mapper.fromStoredMail(database.getMail(pendingCod.id()).orElseThrow());
                assertEquals(CodStatus.PAID, reloaded.codStatus());
                assertNotNull(reloaded.codPaidAt());
                assertEquals(resetTime.withNano(0),
                                reloaded.attachmentsInternal().getFirst().getReceivedTime().withNano(0));
        }

        @Test
        void metadataPersistsOnMailsAndTemplatesSupportsFilteringAndCrossInboxQueries() {
                database.reload().join(); // Verify addIndexIfMissing is idempotent

                LocalDateTime base = LocalDateTime.now().minusMinutes(10);
                Key orderKey = Key.key("shop", "order_id");
                Key tierKey = Key.key("shop", "tier");

                MailImpl aliceOrder = new MailImpl(
                                UUID.randomUUID(), bob, alice, "Alice Order", "b1", List.of(),
                                false, base.plusMinutes(1), 0.0, CodStatus.NONE, null, null,
                                MailMetadata.builder()
                                                .put(orderKey, "ORD-1")
                                                .put(tierKey, "gold")
                                                .put(MailMetadataKeys.SOURCE, MailMetadataKeys.SOURCE_API)
                                                .build());
                MailImpl aliceSilver = new MailImpl(
                                UUID.randomUUID(), bob, alice, "Alice Silver", "b2", List.of(),
                                false, base.plusMinutes(2), 0.0, CodStatus.NONE, null, null,
                                MailMetadata.builder()
                                                .put(orderKey, "ORD-2")
                                                .put(tierKey, "silver")
                                                .build());
                MailImpl bobGold = new MailImpl(
                                UUID.randomUUID(), SystemMailUser.SYSTEM_USER, bob, "Bob Gold", "b3", List.of(),
                                false, base.plusMinutes(3), 0.0, CodStatus.NONE, null, null,
                                MailMetadata.builder()
                                                .put(orderKey, "ORD-3")
                                                .put(tierKey, "gold")
                                                .put(MailMetadataKeys.SOURCE, MailMetadataKeys.SOURCE_API)
                                                .build());

                database.createMail(mapper.toStoredMail(aliceOrder));
                database.createMail(mapper.toStoredMail(aliceSilver));
                database.createMail(mapper.toStoredMail(bobGold));

                MailImpl loaded = mapper.fromStoredMail(database.getMail(aliceOrder.id()).orElseThrow());
                assertEquals("ORD-1", loaded.metadata().getString(orderKey).orElseThrow());
                assertEquals("gold", loaded.metadata().getString(tierKey).orElseThrow());
                assertEquals(MailMetadataKeys.SOURCE_API,
                                loaded.metadata().getString(MailMetadataKeys.SOURCE).orElseThrow());

                // Inbox query filtering (presence + exact value)
                MailQuery aliceHasOrder = MailQuery.builder().hasMetadata(orderKey).sort(MailSort.OLDEST_FIRST).build();
                assertEquals(2L, database.countMails(alice, aliceHasOrder));
                assertEquals(List.of(aliceOrder.id(), aliceSilver.id()),
                                database.queryMails(alice, aliceHasOrder).stream().map(StoredMail::id).toList());

                MailQuery aliceGoldApi = MailQuery.builder()
                                .metadataEquals(tierKey, "gold")
                                .metadataEquals(MailMetadataKeys.SOURCE, MailMetadataKeys.SOURCE_API)
                                .build();
                assertEquals(1L, database.countMails(alice, aliceGoldApi));
                assertEquals(List.of(aliceOrder.id()),
                                database.queryMails(alice, aliceGoldApi).stream().map(StoredMail::id).toList());

                // Cross-inbox query & pagination
                List<MetadataFilter> goldFilter = List.of(MetadataFilter.equalsValue(tierKey, "gold"));
                assertEquals(2L, database.countMailsByMetadata(goldFilter));
                assertEquals(List.of(bobGold.id(), aliceOrder.id()),
                                database.queryMailsByMetadata(goldFilter, MailSort.NEWEST_FIRST, 1, 10)
                                                .stream().map(StoredMail::id).toList());
                assertEquals(List.of(aliceOrder.id()),
                                database.queryMailsByMetadata(goldFilter, MailSort.OLDEST_FIRST, 1, 1)
                                                .stream().map(StoredMail::id).toList());

                // Single-key upsert / delete / bulk replace
                database.setMailMetadata(aliceSilver.id(), tierKey, "platinum");
                assertEquals("platinum",
                                database.getMail(aliceSilver.id()).orElseThrow().metadata().getString(tierKey)
                                                .orElseThrow());
                assertTrue(database.removeMailMetadata(aliceSilver.id(), tierKey));
                assertFalse(database.removeMailMetadata(aliceSilver.id(), tierKey));
                assertFalse(database.getMail(aliceSilver.id()).orElseThrow().metadata().containsKey(tierKey));

                database.replaceMailMetadata(aliceOrder.id(), MailMetadata.of(orderKey, "ORD-REPLACED"));
                MailImpl replaced = mapper.fromStoredMail(database.getMail(aliceOrder.id()).orElseThrow());
                assertEquals(1, replaced.metadata().size());
                assertEquals("ORD-REPLACED", replaced.metadata().getString(orderKey).orElseThrow());

                // Delete removes metadata cleanly
                assertEquals(1, database.deleteMails(List.of(bobGold.id())));
                assertTrue(database.getMailMetadataBatch(List.of(bobGold.id())).isEmpty());

                // Template metadata persistence, update, and delete
                MailTemplateImpl template = new MailTemplateImpl(
                                UUID.randomUUID(), "Season Pass", "Reward", List.of(), false,
                                SystemMailUser.SYSTEM_USER, null, null, null, null, 0.0,
                                MailMetadata.of(Key.key("seasons", "season"), "4"));
                database.createMailTemplate(mapper.toStoredTemplate(template));
                MailTemplateImpl loadedTemplate = mapper.fromStoredTemplate(database.getMailTemplate(template.id()).orElseThrow());
                assertEquals("4", loadedTemplate.metadata().getString(Key.key("seasons", "season")).orElseThrow());

                loadedTemplate.setMetadata(MailMetadata.of(Key.key("seasons", "season"), "5"));
                database.updateMailTemplate(mapper.toStoredTemplate(loadedTemplate));
                assertEquals("5", database.getTemplateMetadata(template.id())
                                .getString(Key.key("seasons", "season")).orElseThrow());

                database.deleteMailTemplate(loadedTemplate.id());
                assertTrue(database.getTemplateMetadata(template.id()).isEmpty());
        }

    @Test
    void notificationPreferencesPersistUpdateAndClear() {
        UUID userId = UUID.randomUUID();
        assertTrue(database.getUserNotificationPreferences(userId).isEmpty());

        database.setUserNotificationPreference(userId, "chat", false);
        database.setUserNotificationPreference(userId, "Toast", true);
        var prefs = database.getUserNotificationPreferences(userId);
        assertEquals(Boolean.FALSE, prefs.get("chat"));
        assertEquals(Boolean.TRUE, prefs.get("toast"));

        database.setUserNotificationPreference(userId, "chat", true);
        assertEquals(Boolean.TRUE, database.getUserNotificationPreferences(userId).get("chat"));

        assertTrue(database.clearUserNotificationPreference(userId, "toast"));
        assertFalse(database.getUserNotificationPreferences(userId).containsKey("toast"));
    }

    @Test
    void concurrentFirstTimeNotificationPreferenceWritesSucceed() throws Exception {
        UUID userId = UUID.randomUUID();
        int threads = 8;
        var startLatch = new java.util.concurrent.CountDownLatch(1);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        try {
            List<java.util.concurrent.Future<?>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final boolean value = (i % 2 == 0);
                futures.add(pool.submit(() -> {
                    try {
                        startLatch.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    database.setUserNotificationPreference(userId, "chat", value);
                }));
            }
            startLatch.countDown();
            for (var f : futures) {
                f.get();
            }
            assertTrue(database.getUserNotificationPreferences(userId).containsKey("chat"));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void createMailRollsBackWhenAttachmentInsertFails() {
        UUID duplicateAttId = UUID.randomUUID();
        LocalDateTime now = LocalDateTime.now();
        CommonMessageAttachment firstAttachment = new CommonMessageAttachment(
                duplicateAttId, "Original", false, AttachmentIcon.defaultIcon(), now, null,
                net.kyori.adventure.text.Component.text("first"));
        createMail(bob, alice, "Existing Mail", "body", false, now, List.of(firstAttachment));

        CommonMessageAttachment collidingAttachment = new CommonMessageAttachment(
                duplicateAttId, "Duplicate", false, AttachmentIcon.defaultIcon(), now, null,
                net.kyori.adventure.text.Component.text("second"));
        UUID mailId = UUID.randomUUID();
        MailImpl mail = new MailImpl(
                mailId,
                bob,
                alice,
                "Should Rollback",
                "body",
                List.of(collidingAttachment),
                false,
                now,
                0.0,
                CodStatus.NONE,
                null,
                null);
        net.sabafly.mailbox.api.storage.StoredMail stored = mapper.toStoredMail(mail);

        assertThrows(net.sabafly.mailbox.api.exception.MailException.class, () -> database.createMail(stored));
        assertTrue(database.getMail(mailId).isEmpty(), "Orphaned mail row must be rolled back on SQL error");
    }

    @Test
    void attachmentUpdatesAndDeletesAreScopedByParentId() {
        LocalDateTime now = LocalDateTime.now();
        UUID attId = UUID.randomUUID();
        CommonMessageAttachment att = new CommonMessageAttachment(
                attId, "OrigName", false, AttachmentIcon.defaultIcon(), now, null,
                net.kyori.adventure.text.Component.text("hello"));
        MailImpl mail1 = createMail(bob, alice, "Mail 1", "body", false, now, List.of(att));
        MailImpl mail2 = createMail(bob, alice, "Mail 2", "body", false, now, List.of());

        // Deleting or updating with the wrong mailId must be a no-op
        database.deleteMailAttachment(mail2.id(), attId);
        assertEquals(1, database.getMailAttachments(mail1.id()).size());

        net.sabafly.mailbox.api.storage.StoredAttachment modified =
                net.sabafly.mailbox.api.storage.StoredAttachment.ofNbt(
                        attId, net.sabafly.mailbox.api.attachment.AttachmentType.MESSAGE, "Tampered", new byte[0],
                        net.kyori.adventure.nbt.CompoundBinaryTag.empty(), true, now, null);
        database.updateMailAttachment(mail2.id(), modified);
        assertEquals("OrigName", database.getMailAttachment(attId).orElseThrow().displayName());

        // Same parent-ID scoping for template attachments
        UUID tpl1Id = UUID.randomUUID();
        UUID tpl2Id = UUID.randomUUID();
        UUID tplAttId = UUID.randomUUID();
        CommonMessageAttachment tplAtt = new CommonMessageAttachment(
                tplAttId, "TplOrig", false, AttachmentIcon.defaultIcon(), now, null,
                net.kyori.adventure.text.Component.text("tpl"));
        net.sabafly.mailbox.common.mail.MailTemplateImpl tpl1 = new net.sabafly.mailbox.common.mail.MailTemplateImpl(
                tpl1Id, "Tpl1", "body", List.of(tplAtt), false, bob, null, null, null, null);
        net.sabafly.mailbox.common.mail.MailTemplateImpl tpl2 = new net.sabafly.mailbox.common.mail.MailTemplateImpl(
                tpl2Id, "Tpl2", "body", List.of(), false, bob, null, null, null, null);
        database.createMailTemplate(mapper.toStoredTemplate(tpl1));
        database.createMailTemplate(mapper.toStoredTemplate(tpl2));

        database.deleteTemplateAttachment(tpl2Id, tplAttId);
        assertEquals(1, database.getTemplateAttachments(tpl1Id).size());

        net.sabafly.mailbox.api.storage.StoredAttachment tamperedTplAtt =
                net.sabafly.mailbox.api.storage.StoredAttachment.ofNbt(
                        tplAttId, net.sabafly.mailbox.api.attachment.AttachmentType.MESSAGE, "TplTampered", new byte[0],
                        net.kyori.adventure.nbt.CompoundBinaryTag.empty(), false, null, null);
        assertThrows(IllegalArgumentException.class,
                () -> database.updateTemplateAttachment(tpl2Id, tamperedTplAtt));
        assertEquals("TplOrig", database.getTemplateAttachment(tplAttId).orElseThrow().displayName());
    }

    @Test
    void tryDeliverAutoSendMailRejectsWhenExpectedIntervalDoesNotMatchDb() {
        LocalDateTime now = LocalDateTime.now();
        net.sabafly.mailbox.common.mail.MailTemplateImpl template = new net.sabafly.mailbox.common.mail.MailTemplateImpl(
                UUID.randomUUID(), "IntervalCheck", "Body", List.of(), true,
                bob, now.minusHours(1), now.plusHours(1), java.time.Duration.ofHours(1), null);
        database.createMailTemplate(mapper.toStoredTemplate(template));

        MailImpl mail = template.createAutoSendMail(alice, 0);
        // Mismatched expectedInterval (5m vs DB 1h) must return false without delivering
        assertFalse(database.tryDeliverAutoSendMail(
                alice, template.id(), 0, java.time.Duration.ofMinutes(5), mapper.toStoredMail(mail)));
        assertTrue(database.getMail(mail.id()).isEmpty());

        // Matching expectedInterval succeeds
        assertTrue(database.tryDeliverAutoSendMail(
                alice, template.id(), 0, java.time.Duration.ofHours(1), mapper.toStoredMail(mail)));
        assertTrue(database.getMail(mail.id()).isPresent());
    }

    @Test
    void setMailAttachmentOpenedUpdatesFlagWithoutReserializingOversizedLegacyPayload() {
        String oversizedText = "x".repeat(300_000);
        byte[] legacyBytes = oversizedText.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        UUID attId = UUID.randomUUID();
        CommonMessageAttachment legacyMsg = CommonMessageAttachment.deserialize(
                attId, "HugeLegacy", false, legacyBytes, AttachmentIcon.defaultIcon(), LocalDateTime.now(), null);

        MailImpl mail = createMail(bob, alice, "Huge", "body", false, LocalDateTime.now(), List.of(legacyMsg));
        assertFalse(database.getMail(mail.id()).orElseThrow().attachments().getFirst().received());

        database.setMailAttachmentOpened(attId, true);
        MailImpl reloaded = mapper.fromStoredMail(database.getMail(mail.id()).orElseThrow());
        assertTrue(reloaded.attachmentsInternal().getFirst().opened());
        assertEquals(oversizedText, net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(((CommonMessageAttachment) reloaded.attachmentsInternal().getFirst()).content().value()));
    }

    @Test
    void tryClaimMailAttachmentSucceedsOnceUnderConcurrentCallsAndSupportsRollback() throws Exception {
        UUID attId = UUID.randomUUID();
        ItemAttachment attachment = new ItemAttachment(
                attId, "Gem", false, AttachmentIcon.defaultIcon(), LocalDateTime.now(), Duration.ofDays(1), dummyIcon);
        createMail(bob, alice, "AtomicClaim", "body", false, LocalDateTime.now(), List.of(attachment));

        int threads = 8;
        java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(threads);
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger successes = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        try {
            List<java.util.concurrent.Future<?>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await(5, java.util.concurrent.TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(e);
                    }
                    if (database.tryClaimMailAttachment(attId)) {
                        successes.incrementAndGet();
                    }
                }));
            }
            assertTrue(ready.await(5, java.util.concurrent.TimeUnit.SECONDS));
            start.countDown();
            for (java.util.concurrent.Future<?> future : futures) {
                future.get(5, java.util.concurrent.TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertEquals(1, successes.get());
        assertTrue(database.getMailAttachment(attId).orElseThrow().received());
        assertFalse(database.tryClaimMailAttachment(attId));

        // Rollback via setMailAttachmentOpened(false) allows a subsequent claim to succeed
        database.setMailAttachmentOpened(attId, false);
        assertFalse(database.getMailAttachment(attId).orElseThrow().received());
        assertTrue(database.tryClaimMailAttachment(attId));
        assertTrue(database.getMailAttachment(attId).orElseThrow().received());
    }
}
