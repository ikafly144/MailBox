package net.sabafly.mailBox.service;

import net.kyori.adventure.key.Key;
import net.sabafly.mailBox.mail.PlayerMailUser;
import net.sabafly.mailBox.mail.PluginMailUser;
import net.sabafly.mailBox.mail.SystemMailUser;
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
import net.sabafly.mailbox.api.service.UserService;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.api.storage.StoredMail;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;

import static net.sabafly.mailBox.storage.StorageFutures.await;

@NullMarked
public class UserServiceImpl implements UserService {

    private static final int PENDING_COD_BATCH_SIZE = 100;

    private final DataStore dataStore;
    private final AsyncExecutor executor;
    private final EventBus eventBus;
    private final Consumer<UUID> statsEvictor;
    private final BiConsumer<UUID, Boolean> forceCancelCodHook;
    private final BiFunction<UUID, String, OfflinePlayer> offlinePlayerResolver;

    public UserServiceImpl(
            DataStore dataStore,
            AsyncExecutor executor,
            EventBus eventBus,
            Consumer<UUID> statsEvictor,
            BiConsumer<UUID, Boolean> forceCancelCodHook) {
        this(
                dataStore,
                executor,
                eventBus,
                statsEvictor,
                forceCancelCodHook,
                (id, _) -> Bukkit.getOfflinePlayer(id));
    }

    UserServiceImpl(
            DataStore dataStore,
            AsyncExecutor executor,
            EventBus eventBus,
            Consumer<UUID> statsEvictor,
            BiConsumer<UUID, Boolean> forceCancelCodHook,
            BiFunction<UUID, String, OfflinePlayer> offlinePlayerResolver) {
        this.dataStore = Objects.requireNonNull(dataStore, "dataStore");
        this.executor = Objects.requireNonNull(executor, "executor");
        this.eventBus = Objects.requireNonNull(eventBus, "eventBus");
        this.statsEvictor = Objects.requireNonNull(statsEvictor, "statsEvictor");
        this.forceCancelCodHook = Objects.requireNonNull(forceCancelCodHook, "forceCancelCodHook");
        this.offlinePlayerResolver = Objects.requireNonNull(offlinePlayerResolver, "offlinePlayerResolver");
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
        PlayerMailUser mailUser = new PlayerMailUser(offlinePlayer, address, UserStatus.ACTIVE);
        boolean created = await(dataStore.users().createUser(mailUser));
        if (!created) {
            throw MailException.userAlreadyExists(playerId.toString());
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
        PlayerMailUser updated = new PlayerMailUser(offlinePlayer, address, existingPlayer.status());
        boolean saved = await(dataStore.users().updateUser(updated));
        return saved ? Optional.of(updated) : Optional.empty();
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
            boolean updated = await(dataStore.users().setUserStatus(userId, targetStatus));
            if (!updated) {
                throw MailException.userNotFound(userId.toString());
            }
            statsEvictor.accept(userId);
            return withStatus(existing, targetStatus);
        });
    }

    private static MailUser withStatus(MailUser user, UserStatus status) {
        if (user instanceof PlayerMailUser playerMailUser) {
            return playerMailUser.withStatus(status);
        }
        if (user instanceof PluginMailUser pluginMailUser) {
            return pluginMailUser.withStatus(status);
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
        return executor.runAsync(() -> {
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
            int pendingTotal = incomingPendingCod.size() + outgoingPendingCod.size();
            if (pendingTotal > 0 && !force) {
                throw MailException.codStateInvalid(
                        "Cannot unregister user with pending COD mails (" + pendingTotal
                                + "); resolve them or pass force=true");
            }

            UserUnregisterEvent event = eventBus.post(new UserUnregisterEvent(existing, force));
            if (event.isCancelled()) {
                throw MailException.cancelled("User unregistration cancelled: " + userId);
            }

            if (force) {
                List<StoredMail> incomingBatch = incomingPendingCod;
                while (!incomingBatch.isEmpty()) {
                    for (StoredMail pendingMail : incomingBatch) {
                        forceCancelCodHook.accept(pendingMail.id(), true);
                    }
                    incomingBatch = await(dataStore.mails().queryMails(existing, pendingCodQuery));
                }
                for (StoredMail outgoingMail : outgoingPendingCod) {
                    forceCancelCodHook.accept(outgoingMail.id(), false);
                }
            }

            boolean deleted = await(dataStore.users().deleteUser(userId));
            if (!deleted) {
                throw MailException.userNotFound(userId.toString());
            }
            statsEvictor.accept(userId);
        });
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
}
