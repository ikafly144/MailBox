package net.sabafly.mailbox.api.storage;

import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.UserStatus;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Asynchronous store for {@link MailUser} records, lifecycle state, and address resolution.
 *
 * <p>Implementations with {@link DataStoreCapabilities#supportsGlobalUserEnumeration()}
 * set to {@code false} may fail {@link #getAllUsers()}, {@link #getAllPlayerUsers()}, and
 * {@link #getAllUserAddresses()} with {@link MailException.ErrorCode#UNSUPPORTED_OPERATION}.
 * Implementations with {@link DataStoreCapabilities#supportsOfflineUserAccess()} set to
 * {@code false} are only required to serve connected registered players and recipient
 * lookups ({@link #getUser(UUID)} and {@link #getUserByAddress(Key)}) required for mail
 * delivery while a player is connected. Headless operations on a slave with no connected
 * players require a player-independent transport (such as Valkey/Redis or direct DB).
 */
public interface UserStore {

    CompletableFuture<Boolean> createUser(MailUser user);

    /**
     * Updates profile data (name, address, skin) for an existing user record without
     * creating a new record.
     *
     * @param user updated user snapshot
     * @return {@code true} if an existing record was updated, {@code false} if not found
     */
    CompletableFuture<Boolean> updateUser(MailUser user);

    /**
     * Updates the lifecycle {@link UserStatus} of an existing user record.
     *
     * @param uuid   user UUID
     * @param status target status
     * @return {@code true} if an existing record was updated, {@code false} if not found
     */
    CompletableFuture<Boolean> setUserStatus(UUID uuid, UserStatus status);

    /**
     * Permanently deletes a user record and associated user-scoped data (such as inbox
     * mails, notifications, preferences, and delivery markers).
     *
     * @param uuid user UUID
     * @return {@code true} if an existing record was deleted, {@code false} if not found
     */
    CompletableFuture<Boolean> deleteUser(UUID uuid);

    <U extends MailUser> CompletableFuture<U> getOrCreateUser(U user);

    CompletableFuture<Optional<MailUser>> getUser(@Nullable UUID uuid);

    CompletableFuture<Optional<MailUser>> getUserByAddress(Key address);

    CompletableFuture<Boolean> isUserExists(UUID uuid);

    CompletableFuture<List<MailUser>> getAllUsers();

    default CompletableFuture<List<PlayerUser>> getAllPlayerUsers() {
        return getAllUsers().thenApply(users -> users.stream()
                .filter(PlayerUser.class::isInstance)
                .map(PlayerUser.class::cast)
                .toList());
    }

    CompletableFuture<Map<UUID, MailUser>> getUsersByIds(Collection<UUID> ids);

    CompletableFuture<List<Key>> getAllUserAddresses();
}
