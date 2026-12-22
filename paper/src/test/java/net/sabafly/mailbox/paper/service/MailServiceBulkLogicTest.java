package net.sabafly.mailbox.paper.service;

import net.sabafly.mailbox.common.service.MailServiceImpl;

import net.sabafly.mailbox.paper.TestStorageMappers;
import net.sabafly.mailbox.api.attachment.AttachmentIcon;
import net.sabafly.mailbox.common.concurrent.AsyncExecutor;

import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.paper.database.ItemCodec;
import net.sabafly.mailbox.common.storage.h2.H2DataStore;
import net.sabafly.mailbox.common.storage.StorageMapper;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import net.sabafly.mailbox.common.mail.MailImpl;
import net.sabafly.mailbox.common.model.SystemMailUser;
import net.sabafly.mailbox.common.mail.attachments.CommonCommandAttachment;
import net.sabafly.mailbox.api.event.MailDeleteEvent;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.query.BulkOperationResult;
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

class MailServiceBulkLogicTest {

    private H2DataStore database;
    private StorageMapper mapper;
    private AsyncExecutor executor;
    private TestPlayerRuntime playerRuntime;
    private MailServiceImpl mailService;
    private MailUser receiver;
    private ItemStack dummyIcon;
    private UUID blockedMailId;

    @BeforeEach
    void setUp() {
        playerRuntime = new TestPlayerRuntime();
        dummyIcon = Mockito.mock(ItemStack.class);
        when(dummyIcon.clone()).thenReturn(dummyIcon);
        when(dummyIcon.serializeAsBytes()).thenReturn("ITEM".getBytes(StandardCharsets.UTF_8));
        ItemCodec stubCodec = new ItemCodec() {
            @Override
            public byte[] serialize(ItemStack item) {
                return "X".getBytes(StandardCharsets.UTF_8);
            }

            @Override
            public ItemStack deserialize(byte[] bytes) {
                return dummyIcon;
            }

            @Override
            public byte[] fallbackPreviewBytes() {
                return "F".getBytes(StandardCharsets.UTF_8);
            }
        };

        mapper = TestStorageMappers.mapper(stubCodec);
        database = new H2DataStore("jdbc:h2:mem:bulk_test_" + UUID.randomUUID() + ";mode=MySQL;DB_CLOSE_DELAY=-1", Runnable::run);
        database.initialize().join();
        executor = new AsyncExecutor("Test-Worker", 2);

        mailService = new MailServiceImpl(
                database,
                mapper,
                executor,
                Config::new,
                () -> false,
                event -> {
                    if (event instanceof MailDeleteEvent deleteEvent && deleteEvent.mail().id().equals(blockedMailId)) {
                        deleteEvent.setCancelled(true);
                    }
                },
                playerRuntime,
                net.sabafly.mailbox.common.configuration.Messages::new,
                MailServiceImpl.EconomyOperations.defaultFromExtensions(),
                (amount, expireDuration) -> { var att = net.sabafly.mailbox.common.mail.attachments.CommonCurrencyAttachment.createNew(java.math.BigDecimal.valueOf(amount), null); att.setExpireDuration(expireDuration); return att; },
                _ -> {});

        receiver = SystemMailUser.createUser(UUID.randomUUID(), "Receiver", "receiver", null);
        database.getOrCreateUser(receiver);
    }

    @AfterEach
    void tearDown() {
        executor.shutdown();
        database.closeAsync().join();
    }

    @Test
    void deleteBulkSkipsUnclaimedUnexpiredAttachmentsAndCancelledEvents() {
        LocalDateTime now = LocalDateTime.now();

        MailImpl noAttachments = new MailImpl(UUID.randomUUID(), SystemMailUser.SYSTEM_USER, receiver, "NoAtt", "body",
                List.of(), false, now);
        CommonAttachment<?> claimed = new CommonCommandAttachment(UUID.randomUUID(), "Claimed", true, AttachmentIcon.defaultIcon(), now,
                Duration.ofDays(1), "say 1");
        MailImpl onlyClaimed = new MailImpl(UUID.randomUUID(), SystemMailUser.SYSTEM_USER, receiver, "Claimed", "body",
                List.of(claimed), false, now);

        CommonAttachment<?> expired = new CommonCommandAttachment(UUID.randomUUID(), "Expired", false, AttachmentIcon.defaultIcon(),
                now.minusHours(2), Duration.ofHours(1), "say 2");
        MailImpl onlyExpired = new MailImpl(UUID.randomUUID(), SystemMailUser.SYSTEM_USER, receiver, "Expired", "body",
                List.of(expired), false, now.minusHours(2));

        CommonAttachment<?> active = new CommonCommandAttachment(UUID.randomUUID(), "Active", false, AttachmentIcon.defaultIcon(), now,
                Duration.ofDays(1), "say 3");
        MailImpl withUnclaimed = new MailImpl(UUID.randomUUID(), SystemMailUser.SYSTEM_USER, receiver, "Active", "body",
                List.of(active), false, now);

        MailImpl cancelledByEvent = new MailImpl(UUID.randomUUID(), SystemMailUser.SYSTEM_USER, receiver, "Cancelled",
                "body", List.of(), false, now);
        blockedMailId = cancelledByEvent.id();

        database.createMail(mapper.toStoredMail(noAttachments));
        database.createMail(mapper.toStoredMail(onlyClaimed));
        database.createMail(mapper.toStoredMail(onlyExpired));
        database.createMail(mapper.toStoredMail(withUnclaimed));
        database.createMail(mapper.toStoredMail(cancelledByEvent));

        BulkOperationResult result = mailService.deleteBulk(
                List.of(noAttachments.id(), onlyClaimed.id(), onlyExpired.id(), withUnclaimed.id(),
                        cancelledByEvent.id()),
                true).join();

        assertEquals(3, result.succeeded());
        assertEquals(2, result.skipped());
        assertTrue(result.affectedIds().containsAll(List.of(noAttachments.id(), onlyClaimed.id(), onlyExpired.id())));
        assertTrue(result.skippedIds().containsAll(List.of(withUnclaimed.id(), cancelledByEvent.id())));

        assertTrue(database.getMail(noAttachments.id()).isEmpty());
        assertTrue(database.getMail(onlyClaimed.id()).isEmpty());
        assertTrue(database.getMail(onlyExpired.id()).isEmpty());
        assertTrue(database.getMail(withUnclaimed.id()).isPresent());
        assertTrue(database.getMail(cancelledByEvent.id()).isPresent());
    }

    @Test
    void markReadBulkUpdatesOnlyUnreadMails() {
        LocalDateTime now = LocalDateTime.now();
        MailImpl unread = new MailImpl(UUID.randomUUID(), SystemMailUser.SYSTEM_USER, receiver, "Unread", "body",
                List.of(), false, now);
        MailImpl alreadyRead = new MailImpl(UUID.randomUUID(), SystemMailUser.SYSTEM_USER, receiver, "Read", "body",
                List.of(), true, now);
        database.createMail(mapper.toStoredMail(unread));
        database.createMail(mapper.toStoredMail(alreadyRead));

        BulkOperationResult result = mailService.markReadBulk(List.of(unread.id(), alreadyRead.id()), true).join();
        assertEquals(1, result.succeeded());
        assertEquals(1, result.skipped());
        assertEquals(List.of(unread.id()), result.affectedIds());
        assertEquals(List.of(alreadyRead.id()), result.skippedIds());
        assertTrue(database.getMail(unread.id()).orElseThrow().read());
    }
}
