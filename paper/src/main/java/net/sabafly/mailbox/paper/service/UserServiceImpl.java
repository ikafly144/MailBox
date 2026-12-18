package net.sabafly.mailbox.paper.service;

import net.sabafly.mailbox.common.concurrent.AsyncExecutor;
import net.sabafly.mailbox.common.service.UserLifecycleGuard;

import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.paper.mail.PlayerMailUser;
import net.sabafly.mailbox.paper.mail.PluginMailUser;
import net.sabafly.mailbox.common.model.SimplePlayerMailUser;
import net.sabafly.mailbox.common.model.SimplePluginMailUser;
import net.sabafly.mailbox.common.model.SystemMailUser;
import net.sabafly.mailbox.api.event.EventBus;
import net.sabafly.mailbox.api.event.PlayerRegisterEvent;
import net.sabafly.mailbox.api.event.UserStatusChangeEvent;
import net.sabafly.mailbox.api.event.UserUnregisterEvent;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.PluginUser;
import net.sabafly.mailbox.api.model.SystemUser;
import net.sabafly.mailbox.api.model.UserStatus;
import net.sabafly.mailbox.api.query.CodFilter;
import net.sabafly.mailbox.api.query.MailQuery;
import net.sabafly.mailbox.api.query.Page;
import net.sabafly.mailbox.api.query.UserQuery;
import net.sabafly.mailbox.api.service.UserService;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.api.storage.StoredMail;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;
import java.util.function.Consumer;

import static net.sabafly.mailbox.common.storage.StorageFutures.await;

@NullMarked
public class UserServiceImpl implements UserService {

    public enum InboxCloseReason {
        DISABLED,
        UNREGISTERED
    }

    public record VersionedUser(Optional<MailUser> user, long lifecycleGeneration) {
    }

    @FunctionalInterface
    public interface PostDisableHook {
        void onUserUnavailable(UUID userId, InboxCloseReason reason, long lifecycleGeneration);
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(UserServiceImpl.class);
    private static final int PENDING_COD_BATCH_SIZE = 100;

    private final DataStore dataStore;
    private final AsyncExecutor executor;
    private final EventBus eventBus;
    private final Consumer<UUID> statsEvictor;
    private final BiFunction<UUID, Boolean, CompletableFuture<?>> forceCancelCodHook;
    private final BiFunction<UUID, String, OfflinePlayer> offlinePlayerResolver;
    private final UserLifecycleGuard lifecycleGuard;
    private final ConcurrentHashMap<UUID, AtomicLong> lifecycleGenerations = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Object> userLifecycleLocks = new ConcurrentHashMap<>();
    private volatile Consumer<PlayerUser> postRegisterHook = _ -> {};
    private volatile PostDisableHook postDisableHook = (_, _, _) -> {};

    public UserServiceImpl(
            DataStore dataStore,
            AsyncExecutor executor,
            EventBus eventBus,
            Consumer<UUID> statsEvictor,
            BiFunction<UUID, Boolean, CompletableFuture<?>> forceCancelCodHook) {
        this(
                dataStore,
                executor,
                eventBus,
                statsEvictor,
                forceCancelCodHook,
                (id, _) -> Bukkit.getOfflinePlayer(id),
                new UserLifecycleGuard());
    }

    public UserServiceImpl(
            DataStore dataStore,
            AsyncExecutor executor,
            EventBus eventBus,
            Consumer<UUID> statsEvictor,
            BiFunction<UUID, Boolean, CompletableFuture<?>> forceCancelCodHook,
            UserLifecycleGuard lifecycleGuard) {
        this(
                dataStore,
                executor,
                eventBus,
                statsEvictor,
                forceCancelCodHook,
                (id, _) -> Bukkit.getOfflinePlayer(id),
                lifecycleGuard);
    }

    UserServiceImpl(
            DataStore dataStore,
            AsyncExecutor executor,
            EventBus eventBus,
            Consumer<UUID> statsEvictor,
            BiFunction<UUID, Boolean, CompletableFuture<?>> forceCancelCodHook,
            BiFunction<UUID, String, OfflinePlayer> offlinePlayerResolver,
            UserLifecycleGuard lifecycleGuard) {
        this.dataStore = Objects.requireNonNull(dataStore, "dataStore");
        this.executor = Objects.requireNonNull(executor, "executor");
        this.eventBus = Objects.requireNonNull(eventBus, "eventBus");
        this.statsEvictor = Objects.requireNonNull(statsEvictor, "statsEvictor");
        this.forceCancelCodHook = Objects.requireNonNull(forceCancelCodHook, "forceCancelCodHook");
        this.offlinePlayerResolver = Objects.requireNonNull(offlinePlayerResolver, "offlinePlayerResolver");
        this.lifecycleGuard = Objects.requireNonNull(lifecycleGuard, "lifecycleGuard");
    }

    public void setPostRegisterHook(Consumer<PlayerUser> postRegisterHook) {
        this.postRegisterHook = Objects.requireNonNull(postRegisterHook, "postRegisterHook");
    }

    public void setPostDisableHook(PostDisableHook postDisableHook) {
        this.postDisableHook = Objects.requireNonNull(postDisableHook, "postDisableHook");
    }

    private Object lifecycleLock(UUID userId) {
        return userLifecycleLocks.computeIfAbsent(userId, _ -> new Object());
    }

    public long currentLifecycleGeneration(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        AtomicLong counter = lifecycleGenerations.get(userId);
        return counter != null ? counter.get() : 0L;
    }

    public CompletableFuture<VersionedUser> findByIdWithGeneration(UUID id) {
        Objects.requireNonNull(id, "id");
        return executor.supplyAsync(() -> {
            synchronized (lifecycleLock(id)) {
                Optional<MailUser> user = await(dataStore.users().getUser(id));
                return new VersionedUser(user, currentLifecycleGeneration(id));
            }
        });
    }

    private long advanceLifecycleGeneration(UUID userId) {
        return lifecycleGenerations.computeIfAbsent(userId, _ -> new AtomicLong(0L)).incrementAndGet();
    }

    @Override
    public SystemUser systemUser() {
        return SystemMailUser.SYSTEM_USER;
    }

    @Override
    public CompletableFuture<Optional<MailUser>> findById(UUID id) {
        Objects.requireNonNull(id, "id");
        return dataStore.users().getUser(id);
    }

    @Override
    public CompletableFuture<Optional<MailUser>> findByAddress(Key address) {
        Objects.requireNonNull(address, "address");
        return dataStore.users().getUserByAddress(address);
    }

    @Override
    public CompletableFuture<Boolean> isPlayerRegistered(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        return dataStore.users().isUserExists(playerId);
    }

    @Override
    public CompletableFuture<PlayerUser> registerPlayer(UUID playerId, String name) {
        return registerPlayer(playerId, name, PlayerRegisterEvent.Source.API);
    }

    public CompletableFuture<PlayerUser> registerPlayer(OfflinePlayer player, PlayerRegisterEvent.Source source) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(source, "source");
        String name = player.getName();
        if (name == null || name.isBlank()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("player name must not be blank"));
        }
        return executor.supplyAsync(() -> registerPlayerSync(player.getUniqueId(), name, player, source));
    }

    public CompletableFuture<PlayerUser> registerPlayer(
            UUID playerId,
            String name,
            PlayerRegisterEvent.Source source) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(source, "source");
        if (name.isBlank()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("playerName must not be blank"));
        }
        return executor.supplyAsync(() -> {
            OfflinePlayer offlinePlayer = offlinePlayerResolver.apply(playerId, name);
            return registerPlayerSync(playerId, name, offlinePlayer, source);
        });
    }

    @SuppressWarnings("PatternValidation")
    private PlayerUser registerPlayerSync(
            UUID playerId,
            String name,
            OfflinePlayer offlinePlayer,
            PlayerRegisterEvent.Source source) {
        if (await(dataStore.users().isUserExists(playerId))) {
            throw MailException.userAlreadyExists(playerId.toString());
        }
        Key address = Key.key("minecraft", MailUser.sanitizeName(name));
        PlayerRegisterEvent event = eventBus.post(new PlayerRegisterEvent(playerId, name, address, source));
        if (event.isCancelled()) {
            throw MailException.cancelled("Player registration cancelled: " + playerId);
        }
        PlayerMailUser mailUser = new PlayerMailUser(offlinePlayer, address, UserStatus.ACTIVE, name);
        synchronized (lifecycleLock(playerId)) {
            boolean created = await(dataStore.users().createUser(mailUser));
            if (!created) {
                throw MailException.userAlreadyExists(playerId.toString());
            }
            advanceLifecycleGeneration(playerId);
        }
        try {
            postRegisterHook.accept(mailUser);
        } catch (RuntimeException e) {
            LOGGER.warn("Post-register hook failed for player {} ({})", name, playerId, e);
        }
        return mailUser;
    }

    @Override
    public CompletableFuture<Optional<PlayerUser>> syncPlayerProfile(UUID playerId, String name) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(name, "name");
        if (name.isBlank()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("playerName must not be blank"));
        }
        return executor.supplyAsync(() -> {
            OfflinePlayer offlinePlayer = offlinePlayerResolver.apply(playerId, name);
            return syncPlayerProfileSync(playerId, name, offlinePlayer);
        });
    }

    public CompletableFuture<Optional<PlayerUser>> syncPlayerProfile(OfflinePlayer player) {
        Objects.requireNonNull(player, "player");
        String name = player.getName();
        if (name == null || name.isBlank()) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        return executor.supplyAsync(() -> syncPlayerProfileSync(player.getUniqueId(), name, player));
    }

    @SuppressWarnings("PatternValidation")
    private Optional<PlayerUser> syncPlayerProfileSync(UUID playerId, String name, OfflinePlayer offlinePlayer) {
        Optional<MailUser> existingOpt = await(dataStore.users().getUser(playerId));
        if (existingOpt.isEmpty() || !(existingOpt.get() instanceof PlayerUser existingPlayer)) {
            return Optional.empty();
        }
        Key address = Key.key("minecraft", MailUser.sanitizeName(name));
        PlayerMailUser updated = new PlayerMailUser(offlinePlayer, address, existingPlayer.status(), name);
        boolean saved = await(dataStore.users().updateUser(updated));
        if (!saved) {
            return Optional.empty();
        }
        // Re-read persisted user so any address-collision fallback retains the actual stored address,
        // and concurrent deletion returns empty rather than a stale in-memory instance.
        return await(dataStore.users().getUser(playerId))
                .filter(PlayerUser.class::isInstance)
                .map(PlayerUser.class::cast);
    }

    @Override
    public CompletableFuture<MailUser> disableUser(UUID userId) {
        return changeUserStatus(userId, UserStatus.DISABLED);
    }

    @Override
    public CompletableFuture<MailUser> enableUser(UUID userId) {
        return changeUserStatus(userId, UserStatus.ACTIVE);
    }

    private CompletableFuture<MailUser> changeUserStatus(UUID userId, UserStatus targetStatus) {
        Objects.requireNonNull(userId, "userId");
        if (SystemMailUser.SYSTEM_UUID.equals(userId)) {
            return CompletableFuture.failedFuture(
                    MailException.unsupportedOperation("Cannot change status of system user"));
        }
        return executor.supplyAsync(() -> {
            MailUser existing = await(dataStore.users().getUser(userId))
                    .orElseThrow(() -> MailException.userNotFound(userId.toString()));
            if (existing instanceof SystemUser) {
                throw MailException.unsupportedOperation("Cannot change status of system user");
            }
            if (existing.status() == targetStatus) {
                return existing;
            }
            UserStatusChangeEvent event = eventBus.post(
                    new UserStatusChangeEvent(existing, existing.status(), targetStatus));
            if (event.isCancelled()) {
                throw MailException.cancelled("User status change cancelled: " + userId);
            }
            long generation;
            synchronized (lifecycleLock(userId)) {
                boolean updated = await(dataStore.users().setUserStatus(userId, targetStatus));
                if (!updated) {
                    throw MailException.userNotFound(userId.toString());
                }
                generation = advanceLifecycleGeneration(userId);
            }
            statsEvictor.accept(userId);
            if (targetStatus == UserStatus.DISABLED) {
                try {
                    postDisableHook.onUserUnavailable(userId, InboxCloseReason.DISABLED, generation);
                } catch (RuntimeException e) {
                    LOGGER.warn("Post-disable hook failed for user {}", userId, e);
                }
            }
            return withStatus(existing, targetStatus);
        });
    }

    private static MailUser withStatus(MailUser user, UserStatus status) {
        if (user instanceof PlayerMailUser playerMailUser) {
            return playerMailUser.withStatus(status);
        }
        if (user instanceof SimplePlayerMailUser simplePlayer) {
            return simplePlayer.withStatus(status);
        }
        if (user instanceof PluginMailUser pluginMailUser) {
            return pluginMailUser.withStatus(status);
        }
        if (user instanceof SimplePluginMailUser simplePlugin) {
            return simplePlugin.withStatus(status);
        }
        return user;
    }

    @Override
    public CompletableFuture<Void> unregisterUser(UUID userId, boolean force) {
        Objects.requireNonNull(userId, "userId");
        if (SystemMailUser.SYSTEM_UUID.equals(userId)) {
            return CompletableFuture.failedFuture(
                    MailException.unsupportedOperation("Cannot unregister system user"));
        }
        final UserLifecycleGuard.UnregisterTicket ticket;
        try {
            ticket = lifecycleGuard.beginUnregister(userId);
        } catch (MailException e) {
            return CompletableFuture.failedFuture(e);
        }
        CompletableFuture<Void> internalFuture = ticket.ready()
                .thenCompose(_ -> executor.supplyAsync(() -> prepareUnregister(userId, force)))
                .thenCompose(plan -> {
                    CompletableFuture<Void> cancelChain = CompletableFuture.completedFuture(null);
                    if (force) {
                        Set<UUID> cancelledIds = new HashSet<>();
                        cancelChain = cancelIncomingPendingCodBatches(
                                plan.existing(), plan.pendingCodQuery(), plan.incomingPendingCod(), userId, cancelledIds)
                                .thenCompose(_ -> cancelOutgoingPendingCod(plan.outgoingPendingCod(), cancelledIds));
                    }
                    return cancelChain.thenCompose(_ -> executor.runAsync(() -> {
                        long generation;
                        synchronized (lifecycleLock(userId)) {
                            boolean deleted = await(dataStore.users().deleteUser(userId));
                            if (!deleted) {
                                throw MailException.userNotFound(userId.toString());
                            }
                            generation = advanceLifecycleGeneration(userId);
                        }
                        statsEvictor.accept(userId);
                        try {
                            postDisableHook.onUserUnavailable(userId, InboxCloseReason.UNREGISTERED, generation);
                        } catch (RuntimeException e) {
                            LOGGER.warn("Post-disable hook failed during unregister for user {}", userId, e);
                        }
                    }));
                })
                .whenComplete((_, _) -> lifecycleGuard.endUnregister(userId, ticket.token()));
        return internalFuture.copy();
    }

    private record UnregisterPlan(
            MailUser existing,
            MailQuery pendingCodQuery,
            List<StoredMail> incomingPendingCod,
            List<StoredMail> outgoingPendingCod) {
    }

    private UnregisterPlan prepareUnregister(UUID userId, boolean force) {
        MailUser existing = await(dataStore.users().getUser(userId))
                .orElseThrow(() -> MailException.userNotFound(userId.toString()));
        if (existing instanceof SystemUser) {
            throw MailException.unsupportedOperation("Cannot unregister system user");
        }

        MailQuery pendingCodQuery = MailQuery.builder()
                .codFilter(CodFilter.PENDING)
                .page(1)
                .pageSize(PENDING_COD_BATCH_SIZE)
                .build();
        List<StoredMail> incomingPendingCod = await(dataStore.mails().queryMails(existing, pendingCodQuery));
        List<StoredMail> outgoingPendingCod = await(dataStore.mails().getPendingCodMailsBySender(userId));
        Set<UUID> uniquePendingIds = new HashSet<>();
        for (StoredMail mail : incomingPendingCod) {
            uniquePendingIds.add(mail.id());
        }
        for (StoredMail mail : outgoingPendingCod) {
            uniquePendingIds.add(mail.id());
        }
        if (!uniquePendingIds.isEmpty() && !force) {
            throw MailException.codStateInvalid(
                    "Cannot unregister user with pending COD mails (" + uniquePendingIds.size()
                            + "); resolve them or pass force=true");
        }

        UserUnregisterEvent event = eventBus.post(new UserUnregisterEvent(existing, force));
        if (event.isCancelled()) {
            throw MailException.cancelled("User unregistration cancelled: " + userId);
        }
        return new UnregisterPlan(existing, pendingCodQuery, incomingPendingCod, outgoingPendingCod);
    }

    private CompletableFuture<Void> cancelIncomingPendingCodBatches(
            MailUser existing,
            MailQuery pendingCodQuery,
            List<StoredMail> batch,
            UUID unregisteringUserId,
            Set<UUID> cancelledIds) {
        if (batch.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (StoredMail pendingMail : batch) {
            UUID mailId = pendingMail.id();
            boolean returnToSender = !unregisteringUserId.equals(pendingMail.sender().id());
            chain = chain.thenCompose(_ -> {
                if (!cancelledIds.add(mailId)) {
                    return CompletableFuture.completedFuture(null);
                }
                return forceCancelCodHook.apply(mailId, returnToSender).thenApply(_ -> null);
            });
        }
        return chain.thenCompose(_ -> dataStore.mails().queryMails(existing, pendingCodQuery))
                .thenCompose(nextBatch -> cancelIncomingPendingCodBatches(
                        existing, pendingCodQuery, nextBatch, unregisteringUserId, cancelledIds));
    }

    private CompletableFuture<Void> cancelOutgoingPendingCod(
            List<StoredMail> outgoingPendingCod,
            Set<UUID> cancelledIds) {
        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (StoredMail outgoingMail : outgoingPendingCod) {
            UUID mailId = outgoingMail.id();
            chain = chain.thenCompose(_ -> {
                if (!cancelledIds.add(mailId)) {
                    return CompletableFuture.completedFuture(null);
                }
                return forceCancelCodHook.apply(mailId, false).thenApply(_ -> null);
            });
        }
        return chain;
    }

    @Override
    public CompletableFuture<PluginUser> registerPluginUser(String pluginId, String name, @Nullable String skinId) {
        Objects.requireNonNull(pluginId, "pluginId");
        Objects.requireNonNull(name, "name");
        if (pluginId.isBlank()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("pluginId must not be blank"));
        }
        PluginMailUser pluginUser = PluginMailUser.createPlugin(name, pluginId, skinId);
        return dataStore.users().createUser(pluginUser).thenApply(created -> {
            if (!created) {
                throw MailException.userAlreadyExists(pluginUser.key().asMinimalString());
            }
            return pluginUser;
        });
    }

    @SuppressWarnings("PatternValidation")
    @Override
    public CompletableFuture<Optional<PluginUser>> findPluginUser(String pluginId, String name) {
        Objects.requireNonNull(pluginId, "pluginId");
        Objects.requireNonNull(name, "name");
        if (pluginId.isBlank()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("pluginId must not be blank"));
        }
        Key key = Key.key(pluginId.toLowerCase(Locale.ROOT), MailUser.sanitizeName(name));
        return dataStore.users().getUserByAddress(key).thenApply(found -> found
                .filter(PluginUser.class::isInstance)
                .map(PluginUser.class::cast));
    }

    @Override
    public CompletableFuture<List<MailUser>> listAll() {
        if (!dataStore.capabilities().supportsGlobalUserEnumeration()) {
            return CompletableFuture.failedFuture(MailException.unsupportedOperation(
                    "Active DataStore '" + dataStore.id() + "' does not support global user enumeration"));
        }
        return dataStore.users().getAllUsers();
    }

    @Override
    public CompletableFuture<Page<MailUser>> search(UserQuery query) {
        Objects.requireNonNull(query, "query");
        if (!dataStore.capabilities().supportsGlobalUserEnumeration()) {
            return CompletableFuture.failedFuture(MailException.unsupportedOperation(
                    "Active DataStore '" + dataStore.id() + "' does not support global user enumeration"));
        }
        CompletableFuture<List<MailUser>> itemsFuture = dataStore.users().queryUsers(query);
        CompletableFuture<Long> countFuture = dataStore.users().countUsers(query);
        return itemsFuture.thenCombine(countFuture,
                (items, total) -> new Page<>(items, query.page(), query.pageSize(), total));
    }

    @Override
    public CompletableFuture<List<Key>> searchAddresses(@Nullable String prefix, int limit) {
        if (limit < 1) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("limit must be >= 1: " + limit));
        }
        if (!dataStore.capabilities().supportsGlobalUserEnumeration()) {
            return CompletableFuture.failedFuture(MailException.unsupportedOperation(
                    "Active DataStore '" + dataStore.id() + "' does not support global user enumeration"));
        }
        return dataStore.users().searchUserAddresses(prefix, limit);
    }
}
