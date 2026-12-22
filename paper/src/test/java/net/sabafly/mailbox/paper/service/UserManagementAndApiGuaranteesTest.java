package net.sabafly.mailbox.paper.service;

import net.sabafly.mailbox.common.service.MailServiceImpl;
import net.sabafly.mailbox.common.service.TemplateServiceImpl;

import net.sabafly.mailbox.paper.TestStorageMappers;
import net.sabafly.mailbox.api.attachment.AttachmentIcon;
import net.sabafly.mailbox.common.service.UserServiceImpl;

import net.sabafly.mailbox.common.concurrent.AsyncExecutor;
import net.sabafly.mailbox.common.event.EventBusImpl;
import net.sabafly.mailbox.common.service.UserLifecycleGuard;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.util.TriState;
import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.paper.database.ItemCodec;
import net.sabafly.mailbox.paper.mail.PlayerMailUser;
import net.sabafly.mailbox.common.model.SystemMailUser;
import net.sabafly.mailbox.paper.mail.attachments.ItemAttachment;
import net.sabafly.mailbox.common.module.ModuleManagerImpl;
import net.sabafly.mailbox.common.storage.h2.H2DataStore;
import net.sabafly.mailbox.common.storage.StorageMapper;
import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.event.PlayerRegisterEvent;
import net.sabafly.mailbox.api.event.UserStatusChangeEvent;
import net.sabafly.mailbox.api.event.UserUnregisterEvent;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.CodStatus;
import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailDraft;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.PluginUser;
import net.sabafly.mailbox.api.model.UserStatus;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import net.sabafly.mailbox.api.module.ModulePhase;
import net.sabafly.mailbox.api.service.PlayerRegistrationHandler;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.api.storage.DataStoreCapabilities;
import net.sabafly.mailbox.api.storage.MailStore;
import net.sabafly.mailbox.api.storage.NotificationStore;
import net.sabafly.mailbox.api.storage.TemplateStore;
import net.sabafly.mailbox.api.storage.UserStore;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import java.lang.reflect.Field;
import org.mockito.Mockito;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UserManagementAndApiGuaranteesTest {

    private H2DataStore database;
    private AsyncExecutor executor;
    private EventBusImpl eventBus;
    private Config config;
    private TestPlayerRuntime playerRuntime;
    private MailServiceImpl mailService;
    private UserLifecycleGuard lifecycleGuard;
    private UserServiceImpl userService;
    private TemplateServiceImpl templateService;
    private record EconomyOp(UUID playerId, double amount) {}

    private List<UUID> evictedStats;
    private List<EconomyOp> withdrawals;
    private List<EconomyOp> deposits;
    private ItemStack dummyIcon;
    private Server previousServer;
    private Map<UUID, OfflinePlayer> offlinePlayers;

    @BeforeEach
    void setUp() {
        playerRuntime = new TestPlayerRuntime();
        offlinePlayers = new ConcurrentHashMap<>();
        Server mockServer = mock(Server.class);
        when(mockServer.getPluginManager()).thenReturn(mock(org.bukkit.plugin.PluginManager.class));
        when(mockServer.getOfflinePlayer(Mockito.any(UUID.class))).thenAnswer(inv -> {
            UUID id = inv.getArgument(0);
            return offlinePlayers.computeIfAbsent(id, uid -> mockOfflinePlayer(uid, "Player_" + uid.toString().substring(0, 6)));
        });
        previousServer = swapBukkitServer(mockServer);
        dummyIcon = mock(ItemStack.class);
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

        StorageMapper mapper = TestStorageMappers.mapper(stubCodec);
        config = new Config();
        config.cod.enabled = true;
        config.cod.taxRate = 0.0;

        executor = new AsyncExecutor("user-mgmt-test-", 2);
        database = new H2DataStore(
                "jdbc:h2:mem:user_mgmt_" + UUID.randomUUID() + ";mode=MySQL;DB_CLOSE_DELAY=-1",
                Runnable::run);
        database.initialize().join();
        eventBus = new EventBusImpl();
        evictedStats = new ArrayList<>();
        withdrawals = new ArrayList<>();
        deposits = new ArrayList<>();

        MailServiceImpl.EconomyOperations economyOps = new MailServiceImpl.EconomyOperations() {
            @Override
            public boolean has(UUID playerId, double amount) {
                return true;
            }

            @Override
            public boolean withdraw(UUID playerId, double amount) {
                withdrawals.add(new EconomyOp(playerId, amount));
                return true;
            }

            @Override
            public boolean deposit(UUID playerId, double amount) {
                deposits.add(new EconomyOp(playerId, amount));
                return true;
            }

            @Override
            public String format(double amount) {
                return String.format("$%.2f", amount);
            }
        };

        lifecycleGuard = new UserLifecycleGuard();
        mailService = new MailServiceImpl(
                database,
                mapper,
                executor,
                () -> config,
                () -> true,
                eventBus::post,
                playerRuntime,
                Messages::new,
                economyOps,
                (amount, expireDuration) -> { var att = net.sabafly.mailbox.common.mail.attachments.CommonCurrencyAttachment.createNew(java.math.BigDecimal.valueOf(amount), null); att.setExpireDuration(expireDuration); return att; },
                _ -> {});
        mailService.setLifecycleGuard(lifecycleGuard);

        userService = new UserServiceImpl(
                database,
                executor,
                eventBus,
                evictedStats::add,
                (mailId, returnToSender) -> mailService.adminForceCancelCod("system:unregister", mailId, returnToSender),
                new PaperUserFactory((id, name) -> offlinePlayers.computeIfAbsent(id, _ -> mockOfflinePlayer(id, name))),
                lifecycleGuard);

        templateService = new TemplateServiceImpl(
                database,
                mapper,
                executor,
                mailService,
                () -> config,
                () -> true,
                _ -> {});
        templateService.setLifecycleGuard(lifecycleGuard);
    }

    @AfterEach
    void tearDown() {
        executor.shutdown();
        database.close();
        swapBukkitServer(previousServer);
    }

    @Test
    void registerDuplicateCancelAndSyncPlayerProfile() {
        UUID aliceId = UUID.randomUUID();
        assertFalse(userService.isPlayerRegistered(aliceId).join());

        // syncPlayerProfile must NOT auto-register unregistered players
        assertTrue(userService.syncPlayerProfile(aliceId, "Alice").join().isEmpty());
        assertFalse(userService.isPlayerRegistered(aliceId).join());

        // Cancelled PlayerRegisterEvent blocks registration
        var cancelSub = eventBus.subscribe(PlayerRegisterEvent.class, e -> e.setCancelled(true));
        MailException cancelledEx = assertThrowsMailException(
                () -> userService.registerPlayer(aliceId, "Alice").join());
        assertEquals(MailException.ErrorCode.CANCELLED, cancelledEx.errorCode());
        assertFalse(userService.isPlayerRegistered(aliceId).join());
        cancelSub.unsubscribe();

        // Successful registration
        AtomicReference<PlayerRegisterEvent> observedEvent = new AtomicReference<>();
        eventBus.subscribe(PlayerRegisterEvent.class, observedEvent::set);

        PlayerUser registered = userService.registerPlayer(aliceId, "Alice").join();
        assertEquals(aliceId, registered.id());
        assertEquals("Alice", registered.name());
        assertEquals(UserStatus.ACTIVE, registered.status());
        assertTrue(registered.isActive());
        assertTrue(userService.isPlayerRegistered(aliceId).join());
        assertNotNull(observedEvent.get());
        assertEquals(PlayerRegisterEvent.Source.API, observedEvent.get().source());

        // Duplicate registration fails with USER_ALREADY_EXISTS
        MailException dupEx = assertThrowsMailException(
                () -> userService.registerPlayer(aliceId, "Alice").join());
        assertEquals(MailException.ErrorCode.USER_ALREADY_EXISTS, dupEx.errorCode());

        // syncPlayerProfile updates name & address
        PlayerUser synced = userService.syncPlayerProfile(aliceId, "AliceRenamed").join().orElseThrow();
        assertEquals("AliceRenamed", synced.name());
        assertEquals(Key.key("minecraft", "alicerenamed"), synced.key());
        assertEquals(UserStatus.ACTIVE, synced.status());
    }

    @Test
    void unregisteredAndDisabledUsersAreBlockedFromMailAndAnnouncements() {
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        UUID unregisteredId = UUID.randomUUID();

        PlayerUser alice = userService.registerPlayer(aliceId, "Alice").join();
        PlayerUser bob = userService.registerPlayer(bobId, "Bob").join();
        PlayerMailUser unregistered = new PlayerMailUser(
                mockOfflinePlayer(unregisteredId, "Ghost"),
                Key.key("minecraft", "ghost"));

        // Sending to unregistered player fails with USER_NOT_FOUND
        MailException unregReceiverEx = assertThrowsMailException(() -> mailService.send(MailDraft.builder()
                .sender(alice)
                .receiver(unregistered)
                .subject("Hi")
                .content("Hello")
                .build()).join());
        assertEquals(MailException.ErrorCode.USER_NOT_FOUND, unregReceiverEx.errorCode());

        // Sending from unregistered player fails with USER_NOT_FOUND
        MailException unregSenderEx = assertThrowsMailException(() -> mailService.send(MailDraft.builder()
                .sender(unregistered)
                .receiver(alice)
                .subject("Hi")
                .content("Hello")
                .build()).join());
        assertEquals(MailException.ErrorCode.USER_NOT_FOUND, unregSenderEx.errorCode());

        // Cancelled UserStatusChangeEvent preserves ACTIVE status
        var cancelSub = eventBus.subscribe(UserStatusChangeEvent.class, e -> e.setCancelled(true));
        MailException cancelDisable = assertThrowsMailException(() -> userService.disableUser(bobId).join());
        assertEquals(MailException.ErrorCode.CANCELLED, cancelDisable.errorCode());
        assertTrue(userService.findById(bobId).join().orElseThrow().isActive());
        cancelSub.unsubscribe();

        // Disable Bob
        AtomicReference<UserStatusChangeEvent> statusEvent = new AtomicReference<>();
        eventBus.subscribe(UserStatusChangeEvent.class, statusEvent::set);
        MailUser disabledBob = userService.disableUser(bobId).join();
        assertEquals(UserStatus.DISABLED, disabledBob.status());
        assertFalse(disabledBob.isActive());
        assertNotNull(statusEvent.get());
        assertEquals(UserStatus.ACTIVE, statusEvent.get().previousStatus());
        assertEquals(UserStatus.DISABLED, statusEvent.get().newStatus());

        // Disabled user excluded from active address enumeration
        List<Key> addresses = database.users().getAllUserAddresses().join();
        assertTrue(addresses.contains(alice.key()));
        assertFalse(addresses.contains(bob.key()));

        // syncPlayerProfile preserves DISABLED status
        PlayerUser syncedDisabled = userService.syncPlayerProfile(bobId, "BobNew").join().orElseThrow();
        assertEquals(UserStatus.DISABLED, syncedDisabled.status());

        // Sending to/from disabled user fails with USER_DISABLED
        MailException toDisabledEx = assertThrowsMailException(() -> mailService.send(MailDraft.builder()
                .sender(alice)
                .receiver(disabledBob)
                .subject("Hi")
                .content("Hello")
                .build()).join());
        assertEquals(MailException.ErrorCode.USER_DISABLED, toDisabledEx.errorCode());

        MailException fromDisabledEx = assertThrowsMailException(() -> mailService.send(MailDraft.builder()
                .sender(disabledBob)
                .receiver(alice)
                .subject("Hi")
                .content("Hello")
                .build()).join());
        assertEquals(MailException.ErrorCode.USER_DISABLED, fromDisabledEx.errorCode());

        // Announcements skip disabled users
        var template = templateService.create(builder -> builder
                .sender(SystemMailUser.SYSTEM_USER)
                .subject("News")
                .content("Body")).join();
        var announcement = templateService.announce(template.id(), LocalDateTime.now().plusHours(1)).join();
        assertEquals(1L, announcement.deliveredCount());
        assertEquals(1L, database.mails().countMails(alice, TriState.NOT_SET).join().longValue());
        assertEquals(0L, database.mails().countMails(disabledBob, TriState.NOT_SET).join().longValue());
        assertEquals(0, templateService.deliverActiveAnnouncements((PlayerUser) disabledBob));

        // Re-enable Bob restores mail sending/receiving
        MailUser enabledBob = userService.enableUser(bobId).join();
        assertTrue(enabledBob.isActive());
        Mail delivered = mailService.send(MailDraft.builder()
                .sender(alice)
                .receiver(enabledBob)
                .subject("Welcome back")
                .content("Restored")
                .build()).join();
        assertEquals(bobId, delivered.receiver().id());

        // SystemUser cannot be disabled or enabled
        MailException sysEx = assertThrowsMailException(
                () -> userService.disableUser(SystemMailUser.SYSTEM_UUID).join());
        assertEquals(MailException.ErrorCode.UNSUPPORTED_OPERATION, sysEx.errorCode());
    }

    @Test
    void unregisterUserDeletesDataEnforcesCodSafetyAndSupportsForce() {
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();

        PlayerUser alice = userService.registerPlayer(aliceId, "Alice").join();
        PlayerUser bob = userService.registerPlayer(bobId, "Bob").join();

        // SystemUser cannot be unregistered
        MailException sysEx = assertThrowsMailException(
                () -> userService.unregisterUser(SystemMailUser.SYSTEM_UUID).join());
        assertEquals(MailException.ErrorCode.UNSUPPORTED_OPERATION, sysEx.errorCode());

        // Create a pending COD mail from Alice to Bob
        ItemAttachment itemAttachment = new ItemAttachment(
                UUID.randomUUID(), "Sword", false, AttachmentIcon.defaultIcon(), null, null, dummyIcon);
        Mail codMail = mailService.send(MailDraft.builder()
                .sender(alice)
                .receiver(bob)
                .subject("COD Sword")
                .content("Pay 100")
                .attachments(List.of(itemAttachment))
                .codPrice(100.0)
                .build()).join();
        assertEquals(CodStatus.PENDING, codMail.codStatus());

        // Non-force unregister fails with COD_STATE_INVALID for both receiver and sender
        MailException bobCodEx = assertThrowsMailException(() -> userService.unregisterUser(bobId, false).join());
        assertEquals(MailException.ErrorCode.COD_STATE_INVALID, bobCodEx.errorCode());
        assertTrue(userService.isPlayerRegistered(bobId).join());

        MailException aliceCodEx = assertThrowsMailException(() -> userService.unregisterUser(aliceId, false).join());
        assertEquals(MailException.ErrorCode.COD_STATE_INVALID, aliceCodEx.errorCode());
        assertTrue(userService.isPlayerRegistered(aliceId).join());

        // Cancelled UserUnregisterEvent aborts force unregister
        var cancelSub = eventBus.subscribe(UserUnregisterEvent.class, e -> e.setCancelled(true));
        MailException cancelEx = assertThrowsMailException(() -> userService.unregisterUser(bobId, true).join());
        assertEquals(MailException.ErrorCode.CANCELLED, cancelEx.errorCode());
        assertTrue(userService.isPlayerRegistered(bobId).join());
        cancelSub.unsubscribe();

        // Save a notification preference for Bob to verify cleanup
        database.notifications().setUserNotificationPreference(bobId, "chat", false).join();
        assertFalse(database.notifications().getUserNotificationPreferences(bobId).join().isEmpty());

        // Force unregister cancels pending COD (returning attachments to Alice) and deletes Bob
        evictedStats.clear();
        userService.unregisterUser(bobId, true).join();
        assertFalse(userService.isPlayerRegistered(bobId).join());
        assertTrue(userService.findById(bobId).join().isEmpty());
        assertTrue(database.notifications().getUserNotificationPreferences(bobId).join().isEmpty());
        assertTrue(evictedStats.contains(bobId));

        // Alice should have received the COD return mail
        assertEquals(1L, database.mails().countMails(alice, TriState.NOT_SET).join().longValue());

        // Unregistering non-existent user fails with USER_NOT_FOUND
        MailException missingEx = assertThrowsMailException(() -> userService.unregisterUser(bobId).join());
        assertEquals(MailException.ErrorCode.USER_NOT_FOUND, missingEx.errorCode());
    }

    @Test
    void slaveDataStoreWithoutGlobalEnumerationRejectsListAllAndAnnounce() {
        DataStore slaveStore = mock(DataStore.class);
        UserStore userStore = mock(UserStore.class);
        TemplateStore templateStore = mock(TemplateStore.class);
        MailStore mailStore = mock(MailStore.class);
        NotificationStore notificationStore = mock(NotificationStore.class);

        when(slaveStore.id()).thenReturn("slave-store");
        when(slaveStore.capabilities()).thenReturn(
                new DataStoreCapabilities(false, false, false, true, true, false, false));
        when(slaveStore.users()).thenReturn(userStore);
        when(slaveStore.mails()).thenReturn(mailStore);
        when(slaveStore.notifications()).thenReturn(notificationStore);
        when(slaveStore.templates()).thenReturn(Optional.of(templateStore));
        when(slaveStore.announcements()).thenReturn(Optional.empty());

        UserServiceImpl slaveUsers = new UserServiceImpl(
                slaveStore, executor, eventBus, _ -> {},
                (_, _) -> CompletableFuture.completedFuture(null),
                new PaperUserFactory((id, name) -> {
                    OfflinePlayer op = mockOfflinePlayer(id, name);
                    offlinePlayers.put(id, op);
                    return op;
                }),
                new UserLifecycleGuard());
        MailException listAllEx = assertThrowsMailException(() -> slaveUsers.listAll().join());
        assertEquals(MailException.ErrorCode.UNSUPPORTED_OPERATION, listAllEx.errorCode());

        TemplateServiceImpl slaveTemplates = new TemplateServiceImpl(slaveStore, TestStorageMappers.DEFAULT_MAPPER, executor, mailService, () -> config, () -> true, _ -> {});
        MailException countEx = assertThrowsMailException(() -> slaveTemplates.countRegisteredPlayers().join());
        assertEquals(MailException.ErrorCode.UNSUPPORTED_OPERATION, countEx.errorCode());
    }

    @Test
    void moduleRegistrationHandlersRespectPriorityIsolateErrorsAndCleanUpOnDisable(@TempDir Path tempDir) {
        MailBoxAPI mockApi = mock(MailBoxAPI.class);
        ModuleManagerImpl manager = new ModuleManagerImpl(
                tempDir.resolve("modules"),
                tempDir.resolve("modules.yml"),
                "paper",
                () -> mockApi,
                eventBus,
                getClass().getClassLoader());

        List<String> calls = new ArrayList<>();
        AtomicBoolean highShouldThrow = new AtomicBoolean(false);
        AtomicBoolean highShouldHandle = new AtomicBoolean(true);

        ModuleDescriptor lowDesc = ModuleDescriptor.builder("low-reg", "Low Reg", "1.0.0")
                .platforms(List.of("paper")).build();
        ModuleDescriptor highDesc = ModuleDescriptor.builder("high-reg", "High Reg", "1.0.0")
                .platforms(List.of("paper")).build();

        manager.registerBuiltin(lowDesc, new MailBoxModule() {
            @Override
            public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
                context.phase().registerPlayerRegistrationHandler(new PlayerRegistrationHandler() {
                    @Override
                    public int priority() {
                        return 10;
                    }

                    @Override
                    public boolean openRegistration(UUID playerId, String playerName, Runnable onRegistered) {
                        calls.add("low");
                        return true;
                    }
                });
            }
        });
        manager.registerBuiltin(highDesc, new MailBoxModule() {
            @Override
            public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
                context.phase().registerPlayerRegistrationHandler(new PlayerRegistrationHandler() {
                    @Override
                    public int priority() {
                        return 100;
                    }

                    @Override
                    public boolean openRegistration(UUID playerId, String playerName, Runnable onRegistered) {
                        calls.add("high");
                        if (highShouldThrow.get()) {
                            throw new IllegalStateException("boom");
                        }
                        return highShouldHandle.get();
                    }
                });
            }
        });

        manager.loadAndEnableRemainingModules();

        UUID playerId = UUID.randomUUID();
        // High priority handles first
        assertTrue(manager.openPlayerRegistration(playerId, "Tester", () -> {}));
        assertEquals(List.of("high"), calls);

        // If high throws, falls through to low
        calls.clear();
        highShouldThrow.set(true);
        assertTrue(manager.openPlayerRegistration(playerId, "Tester", () -> {}));
        assertEquals(List.of("high", "low"), calls);

        // If high returns false, falls through to low
        calls.clear();
        highShouldThrow.set(false);
        highShouldHandle.set(false);
        assertTrue(manager.openPlayerRegistration(playerId, "Tester", () -> {}));
        assertEquals(List.of("high", "low"), calls);

        // Disabling high unregisters its handler automatically
        calls.clear();
        highShouldHandle.set(true);
        manager.disable("high-reg");
        assertTrue(manager.openPlayerRegistration(playerId, "Tester", () -> {}));
        assertEquals(List.of("low"), calls);

        // Disabling low leaves no handlers
        calls.clear();
        manager.disable("low-reg");
        assertFalse(manager.openPlayerRegistration(playerId, "Tester", () -> {}));
        assertTrue(calls.isEmpty());
    }

    private static OfflinePlayer mockOfflinePlayer(UUID id, String name) {
        OfflinePlayer player = mock(OfflinePlayer.class);
        when(player.getUniqueId()).thenReturn(id);
        when(player.getName()).thenReturn(name);
        when(player.hasPlayedBefore()).thenReturn(true);
        return player;
    }

    private static MailException assertThrowsMailException(Runnable action) {
        Throwable thrown = assertThrows(Throwable.class, action::run);
        if (thrown instanceof CompletionException ce && ce.getCause() instanceof MailException me) {
            return me;
        }
        if (thrown instanceof MailException me) {
            return me;
        }
        fail("Expected MailException but got: " + thrown);
        return null;
    }

    private static Server swapBukkitServer(Server replacement) {
        try {
            Field field = Bukkit.class.getDeclaredField("server");
            field.setAccessible(true);
            Server prev = (Server) field.get(null);
            field.set(null, replacement);
            return prev;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to swap Bukkit.server for test", e);
        }
    }

    @Test
    void reviewRegressionFixesCoverPluginUserStatusSelfCodPreJoinAndReEnable(@TempDir Path tempDir) {
        // 1. Default MailStore#getPendingCodMailsBySender fails with UNSUPPORTED_OPERATION
        MailStore minimalMailStore = mock(MailStore.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        MailException unsupportedCod = assertThrowsMailException(
                () -> minimalMailStore.getPendingCodMailsBySender(UUID.randomUUID()).join());
        assertEquals(MailException.ErrorCode.UNSUPPORTED_OPERATION, unsupportedCod.errorCode());

        // 2. Pre-registered never-joined player (hasPlayedBefore=false, isOnline=false) via public registerPlayer
        // preserves API-supplied name both when Bukkit OfflinePlayer#getName() is null and when it differs ("CachedName")
        for (String bukkitName : new String[] { null, "CachedName" }) {
            UUID neverJoinedId = UUID.randomUUID();
            OfflinePlayer neverJoinedOp = mock(OfflinePlayer.class);
            when(neverJoinedOp.getUniqueId()).thenReturn(neverJoinedId);
            when(neverJoinedOp.getName()).thenReturn(bukkitName);
            when(neverJoinedOp.hasPlayedBefore()).thenReturn(false);
            when(neverJoinedOp.isOnline()).thenReturn(false);
            offlinePlayers.put(neverJoinedId, neverJoinedOp);
            PlayerUser registeredNeverJoined = userService.registerPlayer(neverJoinedId, "NeverJoined").join();
            assertEquals("NeverJoined", registeredNeverJoined.name());
            Optional<MailUser> readBack = userService.findById(neverJoinedId).join();
            assertTrue(readBack.isPresent());
            assertEquals(neverJoinedId, readBack.get().id());
            assertEquals("NeverJoined", readBack.get().name());
            userService.unregisterUser(neverJoinedId, false).join();
        }

        // 3. syncPlayerProfile retains stored address on address collision
        UUID existingOwnerId = UUID.randomUUID();
        userService.registerPlayer(existingOwnerId, "TakenName").join();
        UUID renamingId = UUID.randomUUID();
        PlayerUser renaming = userService.registerPlayer(renamingId, "OriginalName").join();
        assertEquals(Key.key("minecraft", "originalname"), renaming.key());
        PlayerUser afterCollision = userService.syncPlayerProfile(renamingId, "TakenName").join().orElseThrow();
        assertEquals(Key.key("minecraft", "originalname"), afterCollision.key());

        // 4. Disabled PluginUser is rejected by MailService#send even when passing a fresh ACTIVE PluginUser instance
        PluginUser pluginSender = userService.registerPluginUser("shop", "market", null).join();
        userService.disableUser(pluginSender.id()).join();
        PluginUser staleActiveHandle = net.sabafly.mailbox.paper.mail.PluginMailUser.createPlugin("market", "shop", null);
        assertEquals(UserStatus.ACTIVE, staleActiveHandle.status());
        MailException pluginDisabledEx = assertThrowsMailException(() -> mailService.send(MailDraft.builder()
                .sender(staleActiveHandle)
                .receiver(renaming)
                .subject("Blocked")
                .content("Should fail")
                .build()).join());
        assertEquals(MailException.ErrorCode.USER_DISABLED, pluginDisabledEx.errorCode());

        // 5. Self-addressed COD is cancelled once without error during force unregister
        UUID selfCodId = UUID.randomUUID();
        PlayerUser selfUser = userService.registerPlayer(selfCodId, "SelfCodPlayer").join();
        mailService.send(MailDraft.builder()
                .sender(selfUser)
                .receiver(selfUser)
                .subject("Self COD")
                .content("Self COD body")
                .attachments(List.of(new ItemAttachment(UUID.randomUUID(), "Note", false, AttachmentIcon.defaultIcon(), null, null, dummyIcon)))
                .codPrice(10.0)
                .build()).join();
        assertDoesNotThrow(() -> userService.unregisterUser(selfCodId, true).join());
        assertFalse(userService.isPlayerRegistered(selfCodId).join());

        // 6. ModuleManager allows registerPlayerRegistrationHandler during re-enable and rejects stale scope
        MailBoxAPI mockApi = mock(MailBoxAPI.class);
        ModuleManagerImpl manager = new ModuleManagerImpl(
                tempDir.resolve("modules-reenable"),
                tempDir.resolve("modules-reenable.yml"),
                "paper",
                () -> mockApi,
                eventBus,
                getClass().getClassLoader());
        var capturedContext = new java.util.concurrent.atomic.AtomicReference<ModuleContext<ModulePhase.Runtime>>();
        ModuleDescriptor desc = ModuleDescriptor.builder("reenable-reg", "Reenable Reg", "1.0.0")
                .platforms(List.of("paper")).build();
        manager.registerBuiltin(desc, new MailBoxModule() {
            @Override
            public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
                capturedContext.set(context);
                context.phase().registerPlayerRegistrationHandler((id, name, cb) -> true);
            }
        });
        manager.loadAndEnableRemainingModules();
        ModuleContext<ModulePhase.Runtime> staleCtx = capturedContext.get();
        assertTrue(manager.openPlayerRegistration(UUID.randomUUID(), "Test", () -> {}));
        assertTrue(manager.disable("reenable-reg"));
        assertThrows(IllegalStateException.class,
                () -> staleCtx.phase().registerPlayerRegistrationHandler((id, name, cb) -> true));
        assertTrue(manager.enable("reenable-reg"));
        assertTrue(manager.openPlayerRegistration(UUID.randomUUID(), "Test", () -> {}));
    }

    @Test
    void round2ReviewFixesCoverGuardTokensCancellationSubjectClampPluginGuardAndAnnouncements() {
        // 1. Default MailStore#cancelCodAndCreateReturnMail rejects non-null returnMail without mutating state,
        // and delegates null returnMail (propagating both true and false)
        MailStore minimalMailStore = mock(MailStore.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        net.sabafly.mailbox.api.storage.StoredMail dummyReturn = mock(net.sabafly.mailbox.api.storage.StoredMail.class);
        MailException nonAtomicEx = assertThrowsMailException(() -> minimalMailStore.cancelCodAndCreateReturnMail(
                UUID.randomUUID(),
                net.sabafly.mailbox.api.model.CodStatus.PENDING,
                net.sabafly.mailbox.api.model.CodStatus.REJECTED,
                dummyReturn).join());
        assertEquals(MailException.ErrorCode.UNSUPPORTED_OPERATION, nonAtomicEx.errorCode());
        org.mockito.Mockito.verify(minimalMailStore, org.mockito.Mockito.never())
                .transitionCodStatus(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.verify(minimalMailStore, org.mockito.Mockito.never())
                .createMail(org.mockito.ArgumentMatchers.any());

        UUID nullReturnMailId = UUID.randomUUID();
        when(minimalMailStore.transitionCodStatus(
                nullReturnMailId,
                net.sabafly.mailbox.api.model.CodStatus.PENDING,
                net.sabafly.mailbox.api.model.CodStatus.REJECTED,
                null,
                null)).thenReturn(CompletableFuture.completedFuture(true));
        assertTrue(minimalMailStore.cancelCodAndCreateReturnMail(
                nullReturnMailId,
                net.sabafly.mailbox.api.model.CodStatus.PENDING,
                net.sabafly.mailbox.api.model.CodStatus.REJECTED,
                null).join());
        UUID nullReturnFalseId = UUID.randomUUID();
        when(minimalMailStore.transitionCodStatus(
                nullReturnFalseId,
                net.sabafly.mailbox.api.model.CodStatus.PENDING,
                net.sabafly.mailbox.api.model.CodStatus.REJECTED,
                null,
                null)).thenReturn(CompletableFuture.completedFuture(false));
        assertFalse(minimalMailStore.cancelCodAndCreateReturnMail(
                nullReturnFalseId,
                net.sabafly.mailbox.api.model.CodStatus.PENDING,
                net.sabafly.mailbox.api.model.CodStatus.REJECTED,
                null).join());

        // 2. UserLifecycleGuard ownership token prevents failed/wrong-token release from unlocking active unregister
        UserLifecycleGuard guard = new UserLifecycleGuard();
        UUID guardedUser = UUID.randomUUID();
        UserLifecycleGuard.UnregisterTicket firstTicket = guard.beginUnregister(guardedUser);
        MailException dupUnregEx = assertThrowsMailException(() -> guard.beginUnregister(guardedUser));
        assertEquals(MailException.ErrorCode.COD_STATE_INVALID, dupUnregEx.errorCode());
        guard.endUnregister(guardedUser, firstTicket.token() + 999L);
        MailException stillLockedEx = assertThrowsMailException(() -> guard.acquireSend(guardedUser, guardedUser));
        assertEquals(MailException.ErrorCode.USER_DISABLED, stillLockedEx.errorCode());
        guard.endUnregister(guardedUser, firstTicket.token());
        assertDoesNotThrow(() -> {
            guard.acquireSend(guardedUser, guardedUser);
            guard.releaseSend(guardedUser, guardedUser);
        });

        // 3. Cancelling returned unregisterUser future does not leak lifecycleGuard (bounded waits on both guard & DB)
        UUID cancelTargetId = UUID.randomUUID();
        userService.registerPlayer(cancelTargetId, "CancelTarget").join();
        lifecycleGuard.acquireSend(cancelTargetId, cancelTargetId);
        CompletableFuture<Void> unregFuture = userService.unregisterUser(cancelTargetId, false);
        assertTrue(unregFuture.cancel(true));
        lifecycleGuard.releaseSend(cancelTargetId, cancelTargetId);
        long deadlineNanos = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        boolean guardReleased = false;
        while (System.nanoTime() < deadlineNanos) {
            try {
                lifecycleGuard.acquireSend(cancelTargetId, cancelTargetId);
                lifecycleGuard.releaseSend(cancelTargetId, cancelTargetId);
                guardReleased = true;
                break;
            } catch (MailException stillUnregistering) {
                Thread.yield();
            }
        }
        assertTrue(guardReleased, "Unregister lifecycle guard was not released within 5 seconds");
        boolean stillRegistered = assertDoesNotThrow(() -> userService.isPlayerRegistered(cancelTargetId)
                .get(5, java.util.concurrent.TimeUnit.SECONDS));
        assertFalse(stillRegistered);

        // 4. 250-char COD subject is clamped to <= 255 chars on return mail during force unregister
        UUID longSenderId = UUID.randomUUID();
        UUID longReceiverId = UUID.randomUUID();
        PlayerUser longSender = userService.registerPlayer(longSenderId, "LongSender").join();
        PlayerUser longReceiver = userService.registerPlayer(longReceiverId, "LongReceiver").join();
        String longSubject = "A".repeat(250);
        mailService.send(MailDraft.builder()
                .sender(longSender)
                .receiver(longReceiver)
                .subject(longSubject)
                .content("Long COD body")
                .attachments(List.of(new ItemAttachment(UUID.randomUUID(), "Box", false, AttachmentIcon.defaultIcon(), null, null, dummyIcon)))
                .codPrice(25.0)
                .build()).join();
        assertDoesNotThrow(() -> userService.unregisterUser(longReceiverId, true).join());
        assertFalse(userService.isPlayerRegistered(longReceiverId).join());
        List<net.sabafly.mailbox.api.storage.StoredMail> returnedMails =
                database.mails().getAllMails(longSender, net.kyori.adventure.util.TriState.NOT_SET).join();
        assertEquals(1, returnedMails.size());
        String expectedFullSubject = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().deserialize(
                        new Messages().codReturnRejectedMailSubject,
                        net.kyori.adventure.text.minimessage.tag.resolver.Placeholder.unparsed("subject", longSubject)));
        assertEquals(expectedFullSubject.substring(0, 255), returnedMails.getFirst().subject());
        assertTrue(returnedMails.getFirst().content().contains(longSubject));

        // 5. PluginUser address-fallback resolves canonical UUID before acquiring UserLifecycleGuard
        PluginUser canonicalPlugin = userService.registerPluginUser("auction", "broker", null).join();
        UUID buyerId = UUID.randomUUID();
        PlayerUser buyer = userService.registerPlayer(buyerId, "BrokerBuyer").join();
        PluginUser freshHandleDifferentUuid = net.sabafly.mailbox.paper.mail.PluginMailUser.createPlugin("broker", "auction", null);
        assertNotEquals(canonicalPlugin.id(), freshHandleDifferentUuid.id());
        UserLifecycleGuard.UnregisterTicket pluginTicket = lifecycleGuard.beginUnregister(canonicalPlugin.id());
        try {
            MailException blockedByGuard = assertThrowsMailException(() -> mailService.send(MailDraft.builder()
                    .sender(freshHandleDifferentUuid)
                    .receiver(buyer)
                    .subject("Guard check")
                    .content("Should be blocked by canonical plugin guard")
                    .build()).join());
            assertEquals(MailException.ErrorCode.USER_DISABLED, blockedByGuard.errorCode());
        } finally {
            lifecycleGuard.endUnregister(canonicalPlugin.id(), pluginTicket.token());
        }

        // 6. PostDisableHook receives distinct DISABLED vs UNREGISTERED reasons and monotonic generations
        List<String> hookEvents = new ArrayList<>();
        userService.setPostDisableHook((uid, reason, gen) -> hookEvents.add(uid + ":" + reason + ":" + gen));
        UUID hookUserId = UUID.randomUUID();
        userService.registerPlayer(hookUserId, "HookPlayer").join();
        long genAfterRegister = userService.currentLifecycleGeneration(hookUserId);
        userService.disableUser(hookUserId).join();
        long genAfterDisable = userService.currentLifecycleGeneration(hookUserId);
        assertTrue(genAfterDisable > genAfterRegister);
        userService.enableUser(hookUserId).join();
        long genAfterEnable = userService.currentLifecycleGeneration(hookUserId);
        assertTrue(genAfterEnable > genAfterDisable);
        userService.unregisterUser(hookUserId, false).join();
        long genAfterUnregister = userService.currentLifecycleGeneration(hookUserId);
        assertTrue(genAfterUnregister > genAfterEnable);
        assertEquals(List.of(
                hookUserId + ":DISABLED:" + genAfterDisable,
                hookUserId + ":UNREGISTERED:" + genAfterUnregister), hookEvents);

        // 7. Disabled user is rejected by JDBC tryDeliverAnnouncementMail (leaving no mail/record),
        // and ACTIVE user is blocked while unregister ticket is held and delivered once released
        UUID annUserId = UUID.randomUUID();
        userService.registerPlayer(annUserId, "AnnUser").join();
        net.sabafly.mailbox.api.model.MailTemplate tmpl = templateService.create(b -> b
                .subject("Server Notice")
                .content("Hello!")).join();
        net.sabafly.mailbox.api.model.TemplateAnnouncement ann = templateService.announce(
                tmpl.id(), java.time.LocalDateTime.now().plusHours(1)).join();

        UUID activeLateUserId = UUID.randomUUID();
        PlayerUser activeLateUser = userService.registerPlayer(activeLateUserId, "ActiveLateAnnUser").join();
        UserLifecycleGuard.UnregisterTicket annGuardTicket = lifecycleGuard.beginUnregister(activeLateUserId);
        try {
            assertEquals(0, templateService.deliverActiveAnnouncements(activeLateUser));
        } finally {
            lifecycleGuard.endUnregister(activeLateUserId, annGuardTicket.token());
        }
        assertEquals(1, templateService.deliverActiveAnnouncements(activeLateUser));

        UUID disabledAnnUserId = UUID.randomUUID();
        PlayerUser disabledAnnUser = userService.registerPlayer(disabledAnnUserId, "DisabledAnnUser").join();
        userService.disableUser(disabledAnnUserId).join();
        assertEquals(0, templateService.deliverActiveAnnouncements(disabledAnnUser));
        net.sabafly.mailbox.api.storage.StoredTemplateAnnouncement storedAnn =
                database.announcements().orElseThrow().getAnnouncement(ann.id()).join().orElseThrow();
        net.sabafly.mailbox.api.storage.StoredMail directMail = new net.sabafly.mailbox.api.storage.StoredMail(
                UUID.randomUUID(),
                userService.systemUser(),
                disabledAnnUser,
                "Server Notice",
                "Hello!",
                List.of(),
                false,
                java.time.LocalDateTime.now(),
                0.0,
                net.sabafly.mailbox.api.model.CodStatus.NONE,
                null,
                null,
                net.sabafly.mailbox.api.model.MailMetadata.empty());
        assertFalse(database.announcements().orElseThrow()
                .tryDeliverAnnouncementMail(disabledAnnUser, storedAnn, directMail).join());
        assertTrue(database.mails().getAllMails(disabledAnnUser, net.kyori.adventure.util.TriState.NOT_SET).join().isEmpty());
        assertTrue(database.announcements().orElseThrow()
                .getDeliveredAnnouncementIds(disabledAnnUserId, List.of(ann.id())).join().isEmpty());

        // 8. JdbcDataStore#getOrCreateUser persists DISABLED status on fresh insert
        PluginUser disabledPluginHandle = net.sabafly.mailbox.paper.mail.PluginMailUser
                .createPlugin("disabled_fresh", "shop", null)
                .withStatus(UserStatus.DISABLED);
        database.getOrCreateUser(disabledPluginHandle);
        MailUser reloadedDisabledPlugin = database.users().getUser(disabledPluginHandle.id()).join().orElseThrow();
        assertEquals(UserStatus.DISABLED, reloadedDisabledPlugin.status());

        // 9. Unregistering a template/announcement sender revokes auto_send and cancels active announcements
        UUID authorId = UUID.randomUUID();
        PlayerUser author = userService.registerPlayer(authorId, "TemplateAuthor").join();
        net.sabafly.mailbox.api.model.MailTemplate authorTmpl = templateService.create(b -> b
                .sender(author)
                .subject("Author AutoSend")
                .content("Auto body")
                .autoSend(true)).join();
        net.sabafly.mailbox.api.model.TemplateAnnouncement authorAnn = templateService.announce(authorTmpl.id(), null).join();
        assertFalse(authorAnn.isCancelled());
        userService.unregisterUser(authorId, false).join();
        net.sabafly.mailbox.api.model.MailTemplate reloadedAuthorTmpl = templateService.findById(authorTmpl.id()).join().orElseThrow();
        assertFalse(reloadedAuthorTmpl.autoSend());
        net.sabafly.mailbox.api.model.TemplateAnnouncement reloadedAuthorAnn = templateService.findAnnouncement(authorAnn.id()).join().orElseThrow();
        assertTrue(reloadedAuthorAnn.isCancelled());

        // 10. payCod respects UserLifecycleGuard and rejects payment while payer is being unregistered
        UUID codSellerId = UUID.randomUUID();
        UUID codBuyerId = UUID.randomUUID();
        PlayerUser codSeller = userService.registerPlayer(codSellerId, "CodSellerGuard").join();
        PlayerUser codBuyer = userService.registerPlayer(codBuyerId, "CodBuyerGuard").join();
        net.sabafly.mailbox.api.model.Mail codMail = mailService.send(MailDraft.builder()
                .sender(codSeller)
                .receiver(codBuyer)
                .subject("Guarded COD")
                .content("Pay me")
                .attachments(List.of(new ItemAttachment(UUID.randomUUID(), "Parcel", false, AttachmentIcon.defaultIcon(), null, null, dummyIcon)))
                .codPrice(15.0)
                .build()).join();
        Player onlineBuyer = mock(Player.class);
        when(onlineBuyer.getUniqueId()).thenReturn(codBuyerId);
            playerRuntime.register(onlineBuyer);
        UserLifecycleGuard.UnregisterTicket buyerTicket = lifecycleGuard.beginUnregister(codBuyerId);
        try {
            MailException payBlockedEx = assertThrowsMailException(() -> mailService.payCod(onlineBuyer.getUniqueId(), codMail.id()).join());
            assertEquals(MailException.ErrorCode.USER_DISABLED, payBlockedEx.errorCode());
        } finally {
            lifecycleGuard.endUnregister(codBuyerId, buyerTicket.token());
        }
    }

    @Test
    void round4ReviewFixesCoverPayCodSenderGuardRetiredReleaseAndRevokedDeliveries() {
        // 1. payCod guards sender before withdrawal so concurrent sender unregister cannot race with payout save
        UUID sellerId = UUID.randomUUID();
        UUID buyerId = UUID.randomUUID();
        PlayerUser seller = userService.registerPlayer(sellerId, "Round4Seller").join();
        PlayerUser buyer = userService.registerPlayer(buyerId, "Round4Buyer").join();
        net.sabafly.mailbox.api.model.Mail codMail = mailService.send(MailDraft.builder()
                .sender(seller)
                .receiver(buyer)
                .subject("Round4 COD")
                .content("Pay me")
                .attachments(List.of(new ItemAttachment(UUID.randomUUID(), "Parcel", false, AttachmentIcon.defaultIcon(), null, null, dummyIcon)))
                .codPrice(25.0)
                .build()).join();

        Player onlineBuyer = mock(Player.class);
        when(onlineBuyer.getUniqueId()).thenReturn(buyerId);
            playerRuntime.register(onlineBuyer);
        when(onlineBuyer.getName()).thenReturn("Round4Buyer");

        UserLifecycleGuard.UnregisterTicket sellerTicket = lifecycleGuard.beginUnregister(sellerId);
        try {
            MailException blocked = assertThrowsMailException(() -> mailService.payCod(onlineBuyer.getUniqueId(), codMail.id()).join());
            assertEquals(MailException.ErrorCode.USER_DISABLED, blocked.errorCode());
        } finally {
            lifecycleGuard.endUnregister(sellerId, sellerTicket.token());
        }
        // Verify payer guard was released even when sender guard acquisition failed
        assertDoesNotThrow(() -> {
            UserLifecycleGuard.UnregisterTicket t = lifecycleGuard.beginUnregister(buyerId);
            try {
                assertTrue(t.ready().isDone());
            } finally {
                lifecycleGuard.endUnregister(buyerId, t.token());
            }
        });

        // 2. payCod when withdraw scheduling fails (returns false) or retired fires -> fails cleanly and releases guards
        mailService.setPlayerSyncScheduler((player, task, retired) -> false);
        try {
            MailException retiredEx = assertThrowsMailException(() -> mailService.payCod(onlineBuyer.getUniqueId(), codMail.id()).join());
            assertEquals(MailException.ErrorCode.USER_NOT_FOUND, retiredEx.errorCode());
        } finally {
            mailService.setPlayerSyncScheduler((player, task, retired) -> {
                task.run();
                return true;
            });
        }
        // Both buyer and seller guards must be completely drained
        for (UUID uid : List.of(buyerId, sellerId)) {
            UserLifecycleGuard.UnregisterTicket t = lifecycleGuard.beginUnregister(uid);
            try {
                assertTrue(t.ready().isDone());
            } finally {
                lifecycleGuard.endUnregister(uid, t.token());
            }
        }

        // 2b. payCod when withdraw invokes retired callback asynchronously
        mailService.setPlayerSyncScheduler((player, task, retired) -> {
            retired.run();
            return true;
        });
        try {
            MailException retiredEx = assertThrowsMailException(() -> mailService.payCod(onlineBuyer.getUniqueId(), codMail.id()).join());
            assertEquals(MailException.ErrorCode.USER_NOT_FOUND, retiredEx.errorCode());
        } finally {
            mailService.setPlayerSyncScheduler((player, task, retired) -> {
                task.run();
                return true;
            });
        }
        for (UUID uid : List.of(buyerId, sellerId)) {
            UserLifecycleGuard.UnregisterTicket t = lifecycleGuard.beginUnregister(uid);
            try {
                assertTrue(t.ready().isDone());
            } finally {
                lifecycleGuard.endUnregister(uid, t.token());
            }
        }

        // 3. payCod when CAS fails after withdrawal and refund task retires -> still refunds and releases guards
        withdrawals.clear();
        deposits.clear();
        java.util.concurrent.atomic.AtomicInteger syncCallCount = new java.util.concurrent.atomic.AtomicInteger();
        mailService.setPlayerSyncScheduler((player, task, retired) -> {
            if (syncCallCount.incrementAndGet() == 1) {
                // Run withdrawal, then concurrently cancel COD in DB before CAS runs
                task.run();
                database.mails().transitionCodStatus(
                        codMail.id(),
                        net.sabafly.mailbox.api.model.CodStatus.PENDING,
                        net.sabafly.mailbox.api.model.CodStatus.PAID,
                        null,
                        null).join();
                return true;
            }
            // Refund task fails to schedule (player disconnected right after withdraw)
            return false;
        });
        try {
            MailException casEx = assertThrowsMailException(() -> mailService.payCod(onlineBuyer.getUniqueId(), codMail.id()).join());
            assertEquals(MailException.ErrorCode.COD_STATE_INVALID, casEx.errorCode());
            assertEquals(List.of(new EconomyOp(buyerId, 25.0)), withdrawals);
            assertEquals(List.of(new EconomyOp(buyerId, 25.0)), deposits);
        } finally {
            mailService.setPlayerSyncScheduler((player, task, retired) -> {
                task.run();
                return true;
            });
        }
        // Guards must be drained after retired refund
        for (UUID uid : List.of(buyerId, sellerId)) {
            UserLifecycleGuard.UnregisterTicket t = lifecycleGuard.beginUnregister(uid);
            try {
                assertTrue(t.ready().isDone());
            } finally {
                lifecycleGuard.endUnregister(uid, t.token());
            }
        }

        // 4. Stale auto_send template / cancelled announcement snapshots cannot deliver even after author re-registers
        UUID authorId = UUID.randomUUID();
        UUID recipientId = UUID.randomUUID();
        PlayerUser author = userService.registerPlayer(authorId, "Round4Author").join();
        net.sabafly.mailbox.api.model.MailTemplate tmpl = templateService.create(b -> b
                .sender(author)
                .subject("Stale AutoSend")
                .content("Body")
                .autoSend(true)).join();
        net.sabafly.mailbox.api.model.TemplateAnnouncement ann = templateService.announce(tmpl.id(), null).join();
        net.sabafly.mailbox.api.storage.StoredTemplateAnnouncement staleAnnSnapshot =
                database.announcements().orElseThrow().getAnnouncement(ann.id()).join().orElseThrow();

        // Unregister author (revokes auto_send and cancels announcement), then re-register with same UUID
        userService.unregisterUser(authorId, false).join();
        PlayerUser reregisteredAuthor = userService.registerPlayer(authorId, "Round4Author").join();
        PlayerUser recipient = userService.registerPlayer(recipientId, "Round4Recipient").join();

        net.sabafly.mailbox.api.storage.StoredMail staleAutoMail = new net.sabafly.mailbox.api.storage.StoredMail(
                UUID.randomUUID(),
                reregisteredAuthor,
                recipient,
                "Stale AutoSend",
                "Body",
                List.of(),
                false,
                LocalDateTime.now(),
                0.0,
                net.sabafly.mailbox.api.model.CodStatus.NONE,
                null,
                null,
                net.sabafly.mailbox.api.model.MailMetadata.empty());
        assertFalse(database.templates().orElseThrow()
                .tryDeliverAutoSendMail(recipient, tmpl.id(), 0, null, staleAutoMail).join());

        net.sabafly.mailbox.api.storage.StoredMail staleAnnMail = new net.sabafly.mailbox.api.storage.StoredMail(
                UUID.randomUUID(),
                reregisteredAuthor,
                recipient,
                "Stale Ann",
                "Body",
                List.of(),
                false,
                LocalDateTime.now(),
                0.0,
                net.sabafly.mailbox.api.model.CodStatus.NONE,
                null,
                null,
                net.sabafly.mailbox.api.model.MailMetadata.empty());
        assertFalse(database.announcements().orElseThrow()
                .tryDeliverAnnouncementMail(recipient, staleAnnSnapshot, staleAnnMail).join());

        assertTrue(database.mails().getAllMails(recipient, net.kyori.adventure.util.TriState.NOT_SET).join().isEmpty());
        assertTrue(database.announcements().orElseThrow()
                .getDeliveredAnnouncementIds(recipientId, List.of(ann.id())).join().isEmpty());

        // 5. Disabled sender cannot deliver via auto_send or announcement, while SystemUser deliveries continue to work
        UUID disabledAuthorId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        PlayerUser disabledAuthor = userService.registerPlayer(disabledAuthorId, "Round5DisabledAuthor").join();
        net.sabafly.mailbox.api.model.MailTemplate disabledTmpl = templateService.create(b -> b
                .sender(disabledAuthor)
                .subject("Disabled Author AutoSend")
                .content("Body")
                .autoSend(true)).join();
        net.sabafly.mailbox.api.model.TemplateAnnouncement disabledAnn = templateService.announce(disabledTmpl.id(), null).join();
        net.sabafly.mailbox.api.storage.StoredTemplateAnnouncement disabledAnnSnapshot =
                database.announcements().orElseThrow().getAnnouncement(disabledAnn.id()).join().orElseThrow();
        PlayerUser targetUser = userService.registerPlayer(targetId, "Round5Target").join();

        userService.disableUser(disabledAuthorId).join();

        net.sabafly.mailbox.api.storage.StoredMail disabledAutoMail = new net.sabafly.mailbox.api.storage.StoredMail(
                UUID.randomUUID(),
                disabledAuthor,
                targetUser,
                "Disabled Author AutoSend",
                "Body",
                List.of(),
                false,
                LocalDateTime.now(),
                0.0,
                net.sabafly.mailbox.api.model.CodStatus.NONE,
                null,
                null,
                net.sabafly.mailbox.api.model.MailMetadata.empty());
        assertFalse(database.templates().orElseThrow()
                .tryDeliverAutoSendMail(targetUser, disabledTmpl.id(), 0, null, disabledAutoMail).join());

        net.sabafly.mailbox.api.storage.StoredMail disabledAnnMail = new net.sabafly.mailbox.api.storage.StoredMail(
                UUID.randomUUID(),
                disabledAuthor,
                targetUser,
                "Disabled Author Ann",
                "Body",
                List.of(),
                false,
                LocalDateTime.now(),
                0.0,
                net.sabafly.mailbox.api.model.CodStatus.NONE,
                null,
                null,
                net.sabafly.mailbox.api.model.MailMetadata.empty());
        assertFalse(database.announcements().orElseThrow()
                .tryDeliverAnnouncementMail(targetUser, disabledAnnSnapshot, disabledAnnMail).join());

        assertTrue(database.mails().getAllMails(targetUser, net.kyori.adventure.util.TriState.NOT_SET).join().isEmpty());
        assertTrue(database.announcements().orElseThrow()
                .getDeliveredAnnouncementIds(targetId, List.of(disabledAnn.id())).join().isEmpty());

        net.sabafly.mailbox.api.model.MailUser sysUser = SystemMailUser.SYSTEM_USER;
        net.sabafly.mailbox.api.model.MailTemplate sysTmpl = templateService.create(b -> b
                .sender(sysUser)
                .subject("System AutoSend")
                .content("Body")
                .autoSend(true)).join();
        net.sabafly.mailbox.api.model.TemplateAnnouncement sysAnn = templateService.announce(sysTmpl.id(), null).join();
        net.sabafly.mailbox.api.storage.StoredTemplateAnnouncement sysAnnSnapshot =
                database.announcements().orElseThrow().getAnnouncement(sysAnn.id()).join().orElseThrow();
        UUID sysRecipientId = UUID.randomUUID();
        PlayerUser sysRecipient = userService.registerPlayer(sysRecipientId, "Round5SysRecipient").join();

        net.sabafly.mailbox.api.storage.StoredMail sysAutoMail = new net.sabafly.mailbox.api.storage.StoredMail(
                UUID.randomUUID(),
                sysUser,
                sysRecipient,
                "System AutoSend",
                "Body",
                List.of(),
                false,
                LocalDateTime.now(),
                0.0,
                net.sabafly.mailbox.api.model.CodStatus.NONE,
                null,
                null,
                net.sabafly.mailbox.api.model.MailMetadata.empty());
        assertTrue(database.templates().orElseThrow()
                .tryDeliverAutoSendMail(sysRecipient, sysTmpl.id(), 0, null, sysAutoMail).join());

        net.sabafly.mailbox.api.storage.StoredMail sysAnnMail = new net.sabafly.mailbox.api.storage.StoredMail(
                UUID.randomUUID(),
                sysUser,
                sysRecipient,
                "System Ann",
                "Body",
                List.of(),
                false,
                LocalDateTime.now(),
                0.0,
                net.sabafly.mailbox.api.model.CodStatus.NONE,
                null,
                null,
                net.sabafly.mailbox.api.model.MailMetadata.empty());
        assertTrue(database.announcements().orElseThrow()
                .tryDeliverAnnouncementMail(sysRecipient, sysAnnSnapshot, sysAnnMail).join());
    }
}
