package net.sabafly.mailbox.api.service;

import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.PluginUser;
import net.sabafly.mailbox.api.model.SystemUser;
import net.sabafly.mailbox.api.model.UserStatus;
import net.sabafly.mailbox.api.query.Page;
import net.sabafly.mailbox.api.query.UserQuery;
import net.sabafly.mailbox.api.storage.DataStoreCapabilities;
import net.sabafly.mailbox.api.storage.MailStore;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Asynchronous service for managing, registering, and looking up mail users.
 *
 * <h2>Minimum API Guarantees</h2>
 * <p>All compliant {@link net.sabafly.mailbox.api.storage.DataStore} implementations
 * (including Plugin Messaging slave or proxy-backed stores) guarantee lookups and
 * lifecycle operations for currently connected registered players, as well as recipient
 * resolution ({@link #findById(UUID)} / {@link #findByAddress(Key)}) required to deliver
 * mail while a player is connected. Headless operations on a slave with no connected
 * players require a player-independent transport (such as Valkey/Redis or direct DB).
 * {@link #unregisterUser(UUID, boolean)} additionally requires the active
 * {@link MailStore} to implement {@link MailStore#getPendingCodMailsBySender(UUID)}
 * (and atomic {@link MailStore#cancelCodAndCreateReturnMail} when {@code force} is
 * {@code true} and incoming pending COD mails must be returned).
 * Lookups for arbitrary offline users depend on
 * {@link DataStoreCapabilities#supportsOfflineUserAccess()}, and global user enumeration
 * and search ({@link #listAll()}, {@link #search(UserQuery)}, {@link #searchAddresses(String, int)})
 * depend on {@link DataStoreCapabilities#supportsGlobalUserEnumeration()}; unsupported operations
 * fail with {@link MailException.ErrorCode#UNSUPPORTED_OPERATION}.
 */
public interface UserService {

    SystemUser systemUser();

    /**
     * Looks up a registered user by UUID without creating a record.
     *
     * <p>For offline users on slave datastores with
     * {@link DataStoreCapabilities#supportsOfflineUserAccess()} set to {@code false},
     * this method may fail with {@link MailException.ErrorCode#UNSUPPORTED_OPERATION}.
     *
     * @param id user UUID
     * @return the registered {@link MailUser}, or empty if not registered
     */
    CompletableFuture<Optional<MailUser>> findById(UUID id);

    /**
     * Looks up a registered user by mail address without creating a record.
     *
     * @param address canonical mail address key
     * @return the registered {@link MailUser}, or empty if not registered
     */
    CompletableFuture<Optional<MailUser>> findByAddress(Key address);

    /**
     * Checks whether a player with the given UUID is registered in MailBox.
     *
     * @param playerId player UUID
     * @return {@code true} if the player is registered (regardless of {@link UserStatus})
     */
    CompletableFuture<Boolean> isPlayerRegistered(UUID playerId);

    /**
     * Explicitly registers a player as an {@link UserStatus#ACTIVE} MailBox user.
     *
     * <p>Fires {@link net.sabafly.mailbox.api.event.PlayerRegisterEvent} before persisting.
     * Fails exceptionally with:
     * <ul>
     *     <li>{@link MailException.ErrorCode#USER_ALREADY_EXISTS} if already registered</li>
     *     <li>{@link MailException.ErrorCode#CANCELLED} if a listener cancels the event</li>
     * </ul>
     *
     * @param playerId player UUID
     * @param name     player's username
     * @return the newly registered {@link PlayerUser}
     */
    CompletableFuture<PlayerUser> registerPlayer(UUID playerId, String name);

    /**
     * Synchronizes profile metadata (username, address, skin) for an already-registered
     * player without creating a new user record.
     *
     * @param playerId player UUID
     * @param name     current player username
     * @return the updated {@link PlayerUser}, or empty if the player is not registered
     */
    CompletableFuture<Optional<PlayerUser>> syncPlayerProfile(UUID playerId, String name);

    /**
     * Disables a registered user ({@link UserStatus#DISABLED}), suspending sending,
     * receiving, inbox access, notifications, and automated deliveries while retaining
     * existing mailbox data.
     *
     * <p>Fires {@link net.sabafly.mailbox.api.event.UserStatusChangeEvent} when transitioning
     * from {@link UserStatus#ACTIVE}. Calling this method on an already-disabled user is a
     * no-op returning the current user. {@link SystemUser} cannot be disabled.
     *
     * @param userId target user UUID
     * @return the updated {@link MailUser}
     */
    CompletableFuture<MailUser> disableUser(UUID userId);

    /**
     * Re-enables a disabled user ({@link UserStatus#ACTIVE}).
     *
     * <p>Fires {@link net.sabafly.mailbox.api.event.UserStatusChangeEvent} when transitioning
     * from {@link UserStatus#DISABLED}. Calling this method on an already-active user is a
     * no-op returning the current user.
     *
     * @param userId target user UUID
     * @return the updated {@link MailUser}
     */
    CompletableFuture<MailUser> enableUser(UUID userId);

    /**
     * Permanently unregisters and removes a user, refusing if the user has pending COD
     * mails. Equivalent to {@link #unregisterUser(UUID, boolean) unregisterUser(userId, false)}.
     *
     * @param userId target user UUID
     * @return completion future
     */
    default CompletableFuture<Void> unregisterUser(UUID userId) {
        return unregisterUser(userId, false);
    }

    /**
     * Permanently unregisters and removes a user and their inbox data.
     *
     * <p>If the user has pending incoming or outgoing COD mails:
     * <ul>
     *     <li>When {@code force} is {@code false}, fails with
     *         {@link MailException.ErrorCode#COD_STATE_INVALID}.</li>
     *     <li>When {@code force} is {@code true}, returns incoming pending COD mails to their
     *         senders (excluding self-sent and system-sent COD mails) and cancels outgoing
     *         pending COD mails without creating return mails before removing the user.</li>
     * </ul>
     *
     * <p>Fires {@link net.sabafly.mailbox.api.event.UserUnregisterEvent} before deleting.
     * {@link SystemUser} cannot be unregistered.
     *
     * @param userId target user UUID
     * @param force  whether to force-resolve pending incoming and outgoing COD mails prior to deletion
     * @return completion future
     */
    CompletableFuture<Void> unregisterUser(UUID userId, boolean force);

    /**
     * Registers a new virtual mail user owned by an external plugin or mod.
     *
     * <p>Fails exceptionally with {@link MailException}
     * ({@link MailException.ErrorCode#USER_ALREADY_EXISTS}) if a user with the
     * same {@code pluginId} and {@code name} already exists. Use
     * {@link #findPluginUser(String, String)} to look up an existing plugin
     * user.
     *
     * @param pluginId owning plugin/mod identifier (normalized to Adventure
     *                 namespace)
     * @param name     user name within the plugin namespace
     * @param skinId   optional skin identifier / texture reference
     * @return the newly registered {@link PluginUser}
     */
    CompletableFuture<PluginUser> registerPluginUser(String pluginId, String name, @Nullable String skinId);

    CompletableFuture<Optional<PluginUser>> findPluginUser(String pluginId, String name);

    /**
     * Lists all registered users.
     *
     * <p>Requires {@link DataStoreCapabilities#supportsGlobalUserEnumeration()};
     * otherwise fails with {@link MailException.ErrorCode#UNSUPPORTED_OPERATION}.
     *
     * @return all registered mail users
     */
    CompletableFuture<List<MailUser>> listAll();

    /**
     * Searches registered users with filtering, sorting, and pagination.
     *
     * <p>Requires {@link DataStoreCapabilities#supportsGlobalUserEnumeration()};
     * otherwise fails with {@link MailException.ErrorCode#UNSUPPORTED_OPERATION}.
     *
     * @param query search, filter, sort, and pagination criteria
     * @return a {@link Page} of matching {@link MailUser} records
     */
    CompletableFuture<Page<MailUser>> search(UserQuery query);

    /**
     * Searches active user addresses matching the given prefix, suitable for lightweight
     * autocomplete and command tab-completion.
     *
     * <p>Requires {@link DataStoreCapabilities#supportsGlobalUserEnumeration()};
     * otherwise fails with {@link MailException.ErrorCode#UNSUPPORTED_OPERATION}.
     *
     * @param prefix case-insensitive address prefix (optional; {@code null} or blank matches all)
     * @param limit  maximum number of addresses to return (must be >= 1)
     * @return matching active user addresses in ascending order
     */
    CompletableFuture<List<Key>> searchAddresses(@Nullable String prefix, int limit);
}
