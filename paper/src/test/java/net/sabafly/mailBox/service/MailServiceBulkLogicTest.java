package net.sabafly.mailBox.service;

import net.sabafly.mailBox.configuration.Config;
import net.sabafly.mailBox.database.ItemCodec;
import net.sabafly.mailBox.database.impl.H2;
import net.sabafly.mailBox.mail.IAttachment;
import net.sabafly.mailBox.mail.MailImpl;
import net.sabafly.mailBox.mail.SystemMailUser;
import net.sabafly.mailBox.mail.attachments.CommandAttachment;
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

    private H2 database;
    private AsyncExecutor executor;
    private MailServiceImpl mailService;
    private MailUser receiver;
    private ItemStack dummyIcon;
    private UUID blockedMailId;

    @BeforeEach
    void setUp() {
        dummyIcon = Mockito.mock(ItemStack.class);
        when(dummyIcon.clone()).thenReturn(dummyIcon);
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

        database = new H2("jdbc:h2:mem:bulk_test_" + UUID.randomUUID() + ";mode=MySQL;DB_CLOSE_DELAY=-1", stubCodec);
        database.setup();
        executor = new AsyncExecutor("Test-Worker", 2);

        mailService = new MailServiceImpl(
                database,
                executor,
                Config::new,
                () -> false,
                event -> {
                    if (event instanceof MailDeleteEvent deleteEvent && deleteEvent.mail().id().equals(blockedMailId)) {
                        deleteEvent.setCancelled(true);
                    }
                },
                (_, task) -> task.run());

        receiver = SystemMailUser.createUser(UUID.randomUUID(), "Receiver", "receiver", null);
        database.getOrCreateUser(receiver);
    }

    @AfterEach
    void tearDown() {
        executor.shutdown();
        database.close();
    }

    @Test
    void deleteBulkSkipsUnclaimedUnexpiredAttachmentsAndCancelledEvents() {
        LocalDateTime now = LocalDateTime.now();

        MailImpl noAttachments = new MailImpl(UUID.randomUUID(), SystemMailUser.SYSTEM_USER, receiver, "NoAtt", "body",
                List.of(), false, now);
        IAttachment<?, ?> claimed = new CommandAttachment(UUID.randomUUID(), "Claimed", true, dummyIcon, now,
                Duration.ofDays(1), "say 1");
        MailImpl onlyClaimed = new MailImpl(UUID.randomUUID(), SystemMailUser.SYSTEM_USER, receiver, "Claimed", "body",
                List.of(claimed), false, now);

        IAttachment<?, ?> expired = new CommandAttachment(UUID.randomUUID(), "Expired", false, dummyIcon,
                now.minusHours(2), Duration.ofHours(1), "say 2");
        MailImpl onlyExpired = new MailImpl(UUID.randomUUID(), SystemMailUser.SYSTEM_USER, receiver, "Expired", "body",
                List.of(expired), false, now.minusHours(2));

        IAttachment<?, ?> active = new CommandAttachment(UUID.randomUUID(), "Active", false, dummyIcon, now,
                Duration.ofDays(1), "say 3");
        MailImpl withUnclaimed = new MailImpl(UUID.randomUUID(), SystemMailUser.SYSTEM_USER, receiver, "Active", "body",
                List.of(active), false, now);

        MailImpl cancelledByEvent = new MailImpl(UUID.randomUUID(), SystemMailUser.SYSTEM_USER, receiver, "Cancelled",
                "body", List.of(), false, now);
        blockedMailId = cancelledByEvent.id();

        database.createMail(noAttachments);
        database.createMail(onlyClaimed);
        database.createMail(onlyExpired);
        database.createMail(withUnclaimed);
        database.createMail(cancelledByEvent);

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
        database.createMail(unread);
        database.createMail(alreadyRead);

        BulkOperationResult result = mailService.markReadBulk(List.of(unread.id(), alreadyRead.id()), true).join();
        assertEquals(1, result.succeeded());
        assertEquals(1, result.skipped());
        assertEquals(List.of(unread.id()), result.affectedIds());
        assertEquals(List.of(alreadyRead.id()), result.skippedIds());
        assertTrue(database.getMail(unread.id()).orElseThrow().read());
    }
}
