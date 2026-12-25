package net.sabafly.mailbox.paper.commands;

import net.sabafly.mailbox.paper.storage.PaperAttachmentCodec;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.util.TriState;
import net.sabafly.mailbox.paper.commands.arguments.MailTemplateRef;
import net.sabafly.mailbox.paper.commands.arguments.MailUserRef;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.paper.mail.PlayerMailUser;
import net.sabafly.mailbox.common.model.SystemMailUser;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import net.sabafly.mailbox.common.service.MailServiceImpl;
import net.sabafly.mailbox.common.storage.StorageFutures;
import net.sabafly.mailbox.common.storage.StorageMapper;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailMetadata;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.UserStatus;
import net.sabafly.mailbox.api.query.BulkOperationResult;
import net.sabafly.mailbox.api.query.MailQuery;
import net.sabafly.mailbox.api.query.Page;
import net.sabafly.mailbox.api.service.TemplateService;
import net.sabafly.mailbox.api.storage.AttachmentStore;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.api.storage.StoredAttachment;
import net.sabafly.mailbox.api.storage.StoredMail;
import net.sabafly.mailbox.api.storage.StoredMailTemplate;
import net.sabafly.mailbox.api.storage.TemplateStore;
import net.sabafly.mailbox.api.storage.UserStore;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AsyncCommandsTest {

    private static final BiConsumer<CommandSender, Runnable> IMMEDIATE_DISPATCH = (sender, task) -> task.run();

    private static PlayerMailUser playerUser(UUID id, String name) {
        OfflinePlayer offline = mock(OfflinePlayer.class);
        when(offline.getUniqueId()).thenReturn(id);
        when(offline.getName()).thenReturn(name);
        return new PlayerMailUser(offline, Key.key("minecraft", name.toLowerCase()), UserStatus.ACTIVE);
    }

    private static StoredMailTemplate storedTemplate(UUID id, String subject, double codPrice) {
        return new StoredMailTemplate(
                id,
                subject,
                "Body",
                List.of(),
                false,
                SystemMailUser.SYSTEM_USER,
                null,
                null,
                null,
                null,
                codPrice,
                MailMetadata.empty());
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    @Test
    void templateSendBatches50PlayersInSingleGetUsersByIdsCall() {
        DataStore store = mock(DataStore.class);
        UserStore userStore = mock(UserStore.class);
        TemplateStore templateStore = mock(TemplateStore.class);
        TemplateService templateService = mock(TemplateService.class);
        when(store.users()).thenReturn(userStore);
        when(store.templates()).thenReturn(Optional.of(templateStore));

        UUID templateId = UUID.randomUUID();
        StoredMailTemplate template = storedTemplate(templateId, "EventGift", 0.0);
        when(templateStore.getTemplateBySubject("EventGift", true))
                .thenReturn(CompletableFuture.completedFuture(Optional.of(template)));

        List<UUID> uuids = new ArrayList<>();
        Map<UUID, MailUser> userMap = new HashMap<>();
        for (int i = 0; i < 50; i++) {
            UUID uid = UUID.randomUUID();
            uuids.add(uid);
            userMap.put(uid, playerUser(uid, "player" + i));
        }

        when(userStore.getUsersByIds(anyCollection()))
                .thenReturn(CompletableFuture.completedFuture(userMap));
        when(templateService.sendTemplate(eq(templateId), any(PlayerUser.class)))
                .thenReturn(CompletableFuture.completedFuture(mock(Mail.class)));

        CommandSender sender = mock(CommandSender.class);
        Messages msg = new Messages();

        MailCommands.executeTemplateSendAsync(
                sender,
                uuids,
                MailTemplateRef.of("EventGift"),
                store,
                PaperAttachmentCodec.DEFAULT_MAPPER,
                templateService,
                msg,
                IMMEDIATE_DISPATCH).join();

        verify(userStore, times(1)).getUsersByIds(uuids);
        verify(userStore, never()).getUser(any(UUID.class));
        verify(templateService, times(50)).sendTemplate(eq(templateId), any(PlayerUser.class));

        ArgumentCaptor<Component> msgCaptor = ArgumentCaptor.forClass(Component.class);
        verify(sender, times(1)).sendMessage(msgCaptor.capture());
        assertTrue(plain(msgCaptor.getValue()).contains("50"));
    }

    @Test
    void templateSendReportsPartialMissAndNoTargetsCleanly() {
        DataStore store = mock(DataStore.class);
        UserStore userStore = mock(UserStore.class);
        TemplateStore templateStore = mock(TemplateStore.class);
        TemplateService templateService = mock(TemplateService.class);
        when(store.users()).thenReturn(userStore);
        when(store.templates()).thenReturn(Optional.of(templateStore));

        UUID templateId = UUID.randomUUID();
        when(templateStore.getTemplateBySubject("Promo", true))
                .thenReturn(CompletableFuture.completedFuture(Optional.of(storedTemplate(templateId, "Promo", 0.0))));
        when(templateService.sendTemplate(eq(templateId), any(PlayerUser.class)))
                .thenReturn(CompletableFuture.completedFuture(mock(Mail.class)));

        UUID foundId = UUID.randomUUID();
        UUID missingId = UUID.randomUUID();
        PlayerMailUser foundUser = playerUser(foundId, "alice");
        when(userStore.getUsersByIds(List.of(foundId, missingId)))
                .thenReturn(CompletableFuture.completedFuture(Map.of(foundId, foundUser)));

        CommandSender sender = mock(CommandSender.class);
        Messages msg = new Messages();

        MailCommands.executeTemplateSendAsync(
                sender,
                List.of(foundId, missingId),
                MailTemplateRef.of("Promo"),
                store,
                PaperAttachmentCodec.DEFAULT_MAPPER,
                templateService,
                msg,
                IMMEDIATE_DISPATCH).join();

        verify(sender, times(2)).sendMessage(any(Component.class));
        verify(templateService, times(1)).sendTemplate(eq(templateId), any(PlayerUser.class));

        // No targets found case
        CommandSender sender2 = mock(CommandSender.class);
        when(userStore.getUsersByIds(List.of(missingId)))
                .thenReturn(CompletableFuture.completedFuture(Map.of()));
        MailCommands.executeTemplateSendAsync(
                sender2,
                List.of(missingId),
                MailTemplateRef.of("Promo"),
                store,
                PaperAttachmentCodec.DEFAULT_MAPPER,
                templateService,
                msg,
                IMMEDIATE_DISPATCH).join();

        verify(sender2, times(1)).sendMessage(any(Component.class));
        verify(templateService, times(1)).sendTemplate(eq(templateId), any(PlayerUser.class));
    }

    @Test
    void templateCrudAndEditHandlersExecuteAsynchronouslyAndHandleErrors() {
        DataStore store = mock(DataStore.class);
        UserStore userStore = mock(UserStore.class);
        TemplateStore templateStore = mock(TemplateStore.class);
        AttachmentStore attachmentStore = mock(AttachmentStore.class);
        when(store.id()).thenReturn("test");
        when(store.users()).thenReturn(userStore);
        when(store.templates()).thenReturn(Optional.of(templateStore));
        when(store.attachments()).thenReturn(attachmentStore);

        UUID templateId = UUID.randomUUID();
        StoredMailTemplate existing = storedTemplate(templateId, "Welcome", 0.0);
        when(templateStore.existsTemplateBySubject("NewTpl"))
                .thenReturn(CompletableFuture.completedFuture(false));
        when(templateStore.createTemplate(any(StoredMailTemplate.class)))
                .thenReturn(CompletableFuture.completedFuture(null));
        when(templateStore.getTemplateBySubject("Welcome", true))
                .thenReturn(CompletableFuture.completedFuture(Optional.of(existing)));
        when(templateStore.existsTemplateBySubject("Renamed"))
                .thenReturn(CompletableFuture.completedFuture(false));
        when(templateStore.updateTemplate(any(StoredMailTemplate.class)))
                .thenReturn(CompletableFuture.completedFuture(null));
        when(templateStore.deleteTemplate(templateId))
                .thenReturn(CompletableFuture.completedFuture(null));

        Key aliceKey = Key.key("minecraft", "alice");
        PlayerMailUser alice = playerUser(UUID.randomUUID(), "alice");
        when(userStore.getUserByAddress(aliceKey))
                .thenReturn(CompletableFuture.completedFuture(Optional.of(alice)));

        when(attachmentStore.getTemplateAttachments(templateId))
                .thenReturn(CompletableFuture.completedFuture(List.of()));
        when(attachmentStore.createTemplateAttachment(eq(templateId), any(StoredAttachment.class)))
                .thenReturn(CompletableFuture.completedFuture(null));

        CommandSender sender = mock(CommandSender.class);
        Messages msg = new Messages();

        // Create
        MailCommands.executeTemplateCreateAsync(sender, "NewTpl", store, PaperAttachmentCodec.DEFAULT_MAPPER, msg, IMMEDIATE_DISPATCH).join();
        verify(templateStore).createTemplate(any(StoredMailTemplate.class));

        // Edit subject
        MailCommands.executeTemplateEditSubjectAsync(
                sender, MailTemplateRef.of("Welcome"), "Renamed", store, PaperAttachmentCodec.DEFAULT_MAPPER, msg, IMMEDIATE_DISPATCH).join();
        verify(templateStore, times(1)).updateTemplate(any(StoredMailTemplate.class));

        // Edit content
        MailCommands.executeTemplateEditContentAsync(
                sender, MailTemplateRef.of("Welcome"), "Updated body", store, PaperAttachmentCodec.DEFAULT_MAPPER, msg, IMMEDIATE_DISPATCH).join();
        verify(templateStore, times(2)).updateTemplate(any(StoredMailTemplate.class));

        // Edit sender
        MailCommands.executeTemplateEditSenderAsync(
                sender, MailTemplateRef.of("Welcome"), new MailUserRef(aliceKey), store, PaperAttachmentCodec.DEFAULT_MAPPER, msg, IMMEDIATE_DISPATCH).join();
        verify(templateStore, times(3)).updateTemplate(any(StoredMailTemplate.class));

        // Edit COD (with currency conflict)
        StoredAttachment currencyAtt = mock(StoredAttachment.class);
        when(currencyAtt.type()).thenReturn(AttachmentType.CURRENCY);
        when(attachmentStore.getTemplateAttachments(templateId))
                .thenReturn(CompletableFuture.completedFuture(List.of(currencyAtt)));
        MailCommands.executeTemplateEditCodAsync(
                sender, MailTemplateRef.of("Welcome"), 100.0, store, PaperAttachmentCodec.DEFAULT_MAPPER, msg, IMMEDIATE_DISPATCH).join();
        // Should NOT update template when currency attachment exists
        verify(templateStore, times(3)).updateTemplate(any(StoredMailTemplate.class));

        // Attachment list & delete out-of-range
        when(attachmentStore.getTemplateAttachments(templateId))
                .thenReturn(CompletableFuture.completedFuture(List.of()));
        MailCommands.executeTemplateAttachmentListAsync(
                sender, MailTemplateRef.of("Welcome"), store, PaperAttachmentCodec.DEFAULT_MAPPER, msg, IMMEDIATE_DISPATCH).join();
        MailCommands.executeTemplateAttachmentDeleteAsync(
                sender, MailTemplateRef.of("Welcome"), 0, store, PaperAttachmentCodec.DEFAULT_MAPPER, msg, IMMEDIATE_DISPATCH).join();
        verify(attachmentStore, never()).deleteTemplateAttachment(any(), any());

        // Attachment add forbidden when template has COD > 0
        StoredMailTemplate codTemplate = storedTemplate(templateId, "CodTpl", 50.0);
        when(templateStore.getTemplateBySubject("CodTpl", true))
                .thenReturn(CompletableFuture.completedFuture(Optional.of(codTemplate)));
        CommonAttachment<?> currencyAttachment = mock(CommonAttachment.class);
        when(currencyAttachment.type()).thenReturn(AttachmentType.CURRENCY);
        MailCommands.executeTemplateAttachmentAddAsync(
                sender, MailTemplateRef.of("CodTpl"), currencyAttachment, currencyAttachment,
                store, PaperAttachmentCodec.DEFAULT_MAPPER, msg, IMMEDIATE_DISPATCH).join();
        verify(attachmentStore, never()).createTemplateAttachment(eq(templateId), any());

        // Delete
        MailCommands.executeTemplateDeleteAsync(
                sender, MailTemplateRef.of("Welcome"), store, PaperAttachmentCodec.DEFAULT_MAPPER, msg, IMMEDIATE_DISPATCH).join();
        verify(templateStore).deleteTemplate(templateId);

        // Storage error handling
        when(templateStore.getTemplateBySubject("Broken", true))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("db timeout")));
        CommandSender errSender = mock(CommandSender.class);
        MailCommands.executeTemplateDeleteAsync(
                errSender, MailTemplateRef.of("Broken"), store, PaperAttachmentCodec.DEFAULT_MAPPER, msg, IMMEDIATE_DISPATCH).join();
        ArgumentCaptor<Component> errCaptor = ArgumentCaptor.forClass(Component.class);
        verify(errSender).sendMessage(errCaptor.capture());
        assertTrue(plain(errCaptor.getValue()).contains("db timeout"));
    }

    @Test
    void inboxOfAndSendMailResolveAsyncAndGuardPlayerDisconnect() {
        DataStore store = mock(DataStore.class);
        UserStore userStore = mock(UserStore.class);
        when(store.users()).thenReturn(userStore);

        UUID senderId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        Key targetKey = Key.key("minecraft", "bob");
        Key selfKey = Key.key("minecraft", "alice");
        PlayerMailUser bob = playerUser(targetId, "bob");
        PlayerMailUser alice = playerUser(senderId, "alice");
        when(userStore.getUserByAddress(targetKey)).thenReturn(CompletableFuture.completedFuture(Optional.of(bob)));
        when(userStore.getUserByAddress(selfKey)).thenReturn(CompletableFuture.completedFuture(Optional.of(alice)));

        Player onlinePlayer = mock(Player.class);
        when(onlinePlayer.getUniqueId()).thenReturn(senderId);
        when(onlinePlayer.isOnline()).thenReturn(true);

        AtomicReference<MailUser> openedInbox = new AtomicReference<>();
        MailCommands.executeInboxOfAsync(
                onlinePlayer, new MailUserRef(targetKey), store,
                (p, u) -> openedInbox.set(u), IMMEDIATE_DISPATCH).join();
        assertEquals(bob, openedInbox.get());

        // Disconnected player does not open UI
        Player offlinePlayer = mock(Player.class);
        when(offlinePlayer.getUniqueId()).thenReturn(senderId);
        when(offlinePlayer.isOnline()).thenReturn(false);
        AtomicBoolean openedWhileOffline = new AtomicBoolean(false);
        MailCommands.executeInboxOfAsync(
                offlinePlayer, new MailUserRef(targetKey), store,
                (p, u) -> openedWhileOffline.set(true), IMMEDIATE_DISPATCH).join();
        assertFalse(openedWhileOffline.get());

        // Sendmail blocks self-send for non-admin, allows for admin
        Messages msg = new Messages();
        AtomicReference<MailUser> openedCompose = new AtomicReference<>();
        MailCommands.executeSendMailAsync(
                onlinePlayer, new MailUserRef(selfKey), false, store, msg,
                (p, u) -> openedCompose.set(u), IMMEDIATE_DISPATCH).join();
        assertNull(openedCompose.get());
        verify(onlinePlayer, times(1)).sendMessage(any(Component.class));

        MailCommands.executeSendMailAsync(
                onlinePlayer, new MailUserRef(selfKey), true, store, msg,
                (p, u) -> openedCompose.set(u), IMMEDIATE_DISPATCH).join();
        assertEquals(alice, openedCompose.get());

        // Disconnected player skips compose UI
        AtomicBoolean composeWhileOffline = new AtomicBoolean(false);
        MailCommands.executeSendMailAsync(
                offlinePlayer, new MailUserRef(targetKey), false, store, msg,
                (p, u) -> composeWhileOffline.set(true), IMMEDIATE_DISPATCH).join();
        assertFalse(composeWhileOffline.get());
    }

    @Test
    void adminCommandsResolveUsersAsynchronouslyWithoutBlocking() {
        DataStore store = mock(DataStore.class);
        UserStore userStore = mock(UserStore.class);
        var mailStore = mock(net.sabafly.mailbox.api.storage.MailStore.class);
        MailServiceImpl mailService = mock(MailServiceImpl.class);
        when(store.users()).thenReturn(userStore);
        when(store.mails()).thenReturn(mailStore);

        Key targetKey = Key.key("minecraft", "charlie");
        PlayerMailUser charlie = playerUser(UUID.randomUUID(), "charlie");
        when(userStore.getUserByAddress(targetKey))
                .thenReturn(CompletableFuture.completedFuture(Optional.of(charlie)));

        when(mailService.queryInbox(eq(charlie), any(MailQuery.class)))
                .thenReturn(CompletableFuture.completedFuture(new Page<>(List.of(), 1, 10, 0)));

        StoredMail m1 = mock(StoredMail.class);
        UUID m1Id = UUID.randomUUID();
        when(m1.id()).thenReturn(m1Id);
        when(mailStore.getMails(eq(charlie), eq(TriState.NOT_SET), eq(Integer.MAX_VALUE), eq(0)))
                .thenReturn(CompletableFuture.completedFuture(List.of(m1)));
        when(mailService.adminDeleteBulk(anyString(), eq(charlie), eq(List.of(m1Id)), eq(true)))
                .thenReturn(CompletableFuture.completedFuture(new BulkOperationResult(1, 0, List.of(m1Id), List.of())));

        Mail sentMail = mock(Mail.class);
        when(sentMail.id()).thenReturn(UUID.randomUUID());
        when(sentMail.sender()).thenReturn(SystemMailUser.SYSTEM_USER);
        when(sentMail.receiver()).thenReturn(charlie);
        when(mailService.adminSendMail(anyString(), eq(SystemMailUser.SYSTEM_USER), eq(charlie),
                eq("Subj"), eq("Body"), anyList(), anyDouble()))
                .thenReturn(CompletableFuture.completedFuture(sentMail));

        CommandSender admin = mock(CommandSender.class);
        when(admin.getName()).thenReturn("CONSOLE");
        Messages msg = new Messages();

        AdminMailCommands.executeListAsync(
                admin, new MailUserRef(targetKey), 1, "all", mailService, store, msg, IMMEDIATE_DISPATCH).join();
        verify(mailService).queryInbox(eq(charlie), any(MailQuery.class));

        AdminMailCommands.executeDeleteAllAsync(
                admin, new MailUserRef(targetKey), false, mailService, store, msg, IMMEDIATE_DISPATCH).join();
        verify(mailService).adminDeleteBulk(anyString(), eq(charlie), eq(List.of(m1Id)), eq(true));

        AdminMailCommands.executeAdminSendAsync(
                admin, CompletableFuture.completedFuture(SystemMailUser.SYSTEM_USER),
                new MailUserRef(targetKey), "Subj", "Body", mailService, store, msg, IMMEDIATE_DISPATCH).join();
        verify(mailService).adminSendMail(anyString(), eq(SystemMailUser.SYSTEM_USER), eq(charlie),
                eq("Subj"), eq("Body"), anyList(), eq(0.0));
    }

    @Test
    void benchmarkMainThreadLatencyWith20msSimulatedStorage() {
        final long latencyMs = 20L;
        final int playerCount = 50;
        ScheduledExecutorService ioPool = Executors.newScheduledThreadPool(4);
        try {
            DataStore store = mock(DataStore.class);
            UserStore userStore = mock(UserStore.class);
            TemplateStore templateStore = mock(TemplateStore.class);
            TemplateService templateService = mock(TemplateService.class);
            when(store.id()).thenReturn("bench");
            when(store.users()).thenReturn(userStore);
            when(store.templates()).thenReturn(Optional.of(templateStore));

            UUID templateId = UUID.randomUUID();
            StoredMailTemplate template = storedTemplate(templateId, "BenchTemplate", 0.0);

            List<UUID> playerIds = new ArrayList<>(playerCount);
            Map<UUID, MailUser> playersById = new HashMap<>(playerCount);
            for (int i = 0; i < playerCount; i++) {
                UUID uid = UUID.randomUUID();
                playerIds.add(uid);
                playersById.put(uid, playerUser(uid, "bench" + i));
            }
            Key aliceKey = Key.key("minecraft", "bench0");
            MailUser alice = playersById.get(playerIds.getFirst());

            AtomicInteger batchLookupCalls = new AtomicInteger();
            AtomicInteger perPlayerLookupCalls = new AtomicInteger();

            when(templateStore.getTemplateBySubject("BenchTemplate", true))
                    .thenAnswer(inv -> delayed(ioPool, latencyMs, () -> Optional.of(template)));
            when(templateStore.existsTemplateBySubject("BenchRenamed"))
                    .thenAnswer(inv -> delayed(ioPool, latencyMs, () -> false));
            when(templateStore.updateTemplate(any(StoredMailTemplate.class)))
                    .thenAnswer(inv -> delayed(ioPool, latencyMs, () -> (Void) null));
            when(userStore.getUser(any(UUID.class)))
                    .thenAnswer(inv -> {
                        perPlayerLookupCalls.incrementAndGet();
                        UUID uid = inv.getArgument(0);
                        return delayed(ioPool, latencyMs, () -> Optional.ofNullable(playersById.get(uid)));
                    });
            when(userStore.getUsersByIds(anyCollection()))
                    .thenAnswer(inv -> {
                        batchLookupCalls.incrementAndGet();
                        Collection<UUID> ids = inv.getArgument(0);
                        return delayed(ioPool, latencyMs, () -> {
                            Map<UUID, MailUser> res = new HashMap<>();
                            for (UUID id : ids) {
                                MailUser u = playersById.get(id);
                                if (u != null) {
                                    res.put(id, u);
                                }
                            }
                            return res;
                        });
                    });
            when(userStore.getUserByAddress(aliceKey))
                    .thenAnswer(inv -> delayed(ioPool, latencyMs, () -> Optional.of(alice)));
            when(templateService.sendTemplate(eq(templateId), any(PlayerUser.class)))
                    .thenAnswer(inv -> delayed(ioPool, latencyMs, () -> mock(Mail.class)));

            CommandSender sender = mock(CommandSender.class);
            Player player = mock(Player.class);
            when(player.getUniqueId()).thenReturn(UUID.randomUUID());
            when(player.isOnline()).thenReturn(true);
            Messages msg = new Messages();

            // 1. /mail template send (50 players)
            // Baseline (before): Brigadier parse awaits template + command awaits 50 sequential getUser calls
            long t0 = System.nanoTime();
            Optional<StoredMailTemplate> baselineTpl = StorageFutures.await(templateStore.getTemplateBySubject("BenchTemplate", true));
            assertNotNull(baselineTpl.orElseThrow());
            for (UUID uid : playerIds) {
                StorageFutures.await(userStore.getUser(uid));
            }
            double sendBeforeMs = (System.nanoTime() - t0) / 1_000_000.0;
            assertEquals(playerCount, perPlayerLookupCalls.get());

            // After: parse creates MailTemplateRef (no I/O) + executeTemplateSendAsync returns immediately
            perPlayerLookupCalls.set(0);
            batchLookupCalls.set(0);
            long t1 = System.nanoTime();
            MailTemplateRef sendRef = MailTemplateRef.of("BenchTemplate");
            CompletableFuture<Void> sendFuture = MailCommands.executeTemplateSendAsync(
                    sender, playerIds, sendRef, store, PaperAttachmentCodec.DEFAULT_MAPPER, templateService, msg, IMMEDIATE_DISPATCH);
            double sendAfterMainMs = (System.nanoTime() - t1) / 1_000_000.0;
            sendFuture.join();
            assertEquals(1, batchLookupCalls.get());
            assertEquals(0, perPlayerLookupCalls.get());

            // 2. Template edit command (/mail template edit subject)
            long t2 = System.nanoTime();
            StorageFutures.await(templateStore.getTemplateBySubject("BenchTemplate", true));
            StorageFutures.await(templateStore.existsTemplateBySubject("BenchRenamed"));
            StorageFutures.await(templateStore.updateTemplate(template));
            double editBeforeMs = (System.nanoTime() - t2) / 1_000_000.0;

            long t3 = System.nanoTime();
            MailTemplateRef editRef = MailTemplateRef.of("BenchTemplate");
            CompletableFuture<Void> editFuture = MailCommands.executeTemplateEditSubjectAsync(
                    sender, editRef, "BenchRenamed", store, PaperAttachmentCodec.DEFAULT_MAPPER, msg, IMMEDIATE_DISPATCH);
            double editAfterMainMs = (System.nanoTime() - t3) / 1_000_000.0;
            editFuture.join();

            // 3. User-addressed command (/inbox of <user>)
            long t4 = System.nanoTime();
            StorageFutures.await(userStore.getUserByAddress(aliceKey));
            double userBeforeMs = (System.nanoTime() - t4) / 1_000_000.0;

            AtomicReference<MailUser> resolvedInboxUser = new AtomicReference<>();
            long t5 = System.nanoTime();
            MailUserRef userRef = new MailUserRef(aliceKey);
            CompletableFuture<Void> userFuture = MailCommands.executeInboxOfAsync(
                    player, userRef, store, (p, u) -> resolvedInboxUser.set(u), IMMEDIATE_DISPATCH);
            double userAfterMainMs = (System.nanoTime() - t5) / 1_000_000.0;
            userFuture.join();
            assertEquals(alice, resolvedInboxUser.get());

            System.out.printf(
                    "BENCHMARK (20ms simulated storage latency):%n"
                            + "  /mail template send (50 players): before=%.2f ms (50x getUser), after_main_thread=%.2f ms (1x getUsersByIds)%n"
                            + "  /mail template edit subject:      before=%.2f ms, after_main_thread=%.2f ms%n"
                            + "  /inbox of <user>:                 before=%.2f ms, after_main_thread=%.2f ms%n",
                    sendBeforeMs, sendAfterMainMs,
                    editBeforeMs, editAfterMainMs,
                    userBeforeMs, userAfterMainMs);

            assertTrue(sendBeforeMs >= 900.0, "Baseline 50-player sequential await should exceed 900ms, was " + sendBeforeMs);
            assertTrue(sendAfterMainMs < 15.0, "Async /mail template send main-thread time should be < 15ms, was " + sendAfterMainMs);

            assertTrue(editBeforeMs >= 50.0, "Baseline template edit should exceed 50ms, was " + editBeforeMs);
            assertTrue(editAfterMainMs < 15.0, "Async template edit main-thread time should be < 15ms, was " + editAfterMainMs);

            assertTrue(userBeforeMs >= 15.0, "Baseline user-addressed parse should exceed 15ms, was " + userBeforeMs);
            assertTrue(userAfterMainMs < 15.0, "Async user-addressed main-thread time should be < 15ms, was " + userAfterMainMs);
        } finally {
            ioPool.shutdownNow();
        }
    }

    private static <T> CompletableFuture<T> delayed(
            ScheduledExecutorService pool, long delayMs, Supplier<T> supplier) {
        CompletableFuture<T> future = new CompletableFuture<>();
        pool.schedule(() -> {
            try {
                future.complete(supplier.get());
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        }, delayMs, TimeUnit.MILLISECONDS);
        return future;
    }
}
