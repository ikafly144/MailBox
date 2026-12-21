package net.sabafly.mailbox.api.storage;

import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.PluginUser;
import net.sabafly.mailbox.api.model.SystemUser;
import net.sabafly.mailbox.api.model.UserStatus;
import net.sabafly.mailbox.api.query.UserQuery;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Asynchronous store for {@link MailUser} records, lifecycle state, and address resolution.
 *
 * <p>Implementations with {@link DataStoreCapabilities#supportsGlobalUserEnumeration()}
 * set to {@code false} may fail {@link #getAllUsers()}, {@link #getAllPlayerUsers()},
 * {@link #getAllUserAddresses()}, {@link #queryUsers(UserQuery)}, {@link #countUsers(UserQuery)},
 * {@link #searchUserAddresses(String, int)}, and {@link #searchUserAddresses(String, int, String)}
 * with {@link MailException.ErrorCode#UNSUPPORTED_OPERATION}.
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

    /**
     * Counts active registered {@link PlayerUser} records.
     *
     * <p>The default implementation delegates to {@link #getAllPlayerUsers()} for
     * compatibility with custom {@link DataStore} implementations.</p>
     *
     * @return number of active player users
     */
    default CompletableFuture<Integer> countActivePlayerUsers() {
        return getAllPlayerUsers().thenApply(players -> (int) players.stream()
                .filter(MailUser::isActive)
                .count());
    }

    /**
     * Returns a keyset-paged slice of active {@link PlayerUser} records that have not yet
     * been delivered the given announcement, ordered by ascending UUID string.
     *
     * <p>The default implementation delegates to {@link #getAllUsers()} and filters active
     * players in memory; duplicate deliveries are still suppressed by
     * {@link AnnouncementStore#tryDeliverAnnouncementMail}.</p>
     *
     * @param announcementId announcement identifier used to exclude already-delivered users
     * @param afterUserId    exclusive lower-bound UUID cursor from the previous page, or {@code null} for the first page
     * @param limit          maximum number of players to return (clamped to at least 1)
     * @return ordered list of up to {@code limit} active player users
     */
    default CompletableFuture<List<PlayerUser>> getUndeliveredActivePlayerUsers(
            UUID announcementId, @Nullable UUID afterUserId, int limit) {
        int safeLimit = Math.max(1, limit);
        String cursor = afterUserId != null ? afterUserId.toString() : null;
        return getAllUsers().thenApply(users -> users.stream()
                .filter(PlayerUser.class::isInstance)
                .map(PlayerUser.class::cast)
                .filter(MailUser::isActive)
                .filter(u -> cursor == null || u.id().toString().compareTo(cursor) > 0)
                .sorted(Comparator.comparing(u -> u.id().toString()))
                .limit(safeLimit)
                .toList());
    }

    CompletableFuture<Map<UUID, MailUser>> getUsersByIds(Collection<UUID> ids);

    /**
     * Returns the subset of {@code ids} that correspond to existing, active
     * {@link PlayerUser} records.
     *
     * <p>Implementations should override this method with a lightweight projection
     * that avoids reading or deserializing full user payloads.
     *
     * @param ids candidate user UUIDs
     * @return set of active {@link PlayerUser} UUIDs
     */
    default CompletableFuture<Set<UUID>> getActivePlayerUserIds(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return CompletableFuture.completedFuture(Set.of());
        }
        return getUsersByIds(ids).thenApply(users -> {
            Set<UUID> activeIds = new HashSet<>();
            for (Map.Entry<UUID, MailUser> entry : users.entrySet()) {
                if (entry.getValue() instanceof PlayerUser playerUser && playerUser.isActive()) {
                    activeIds.add(entry.getKey());
                }
            }
            return Set.copyOf(activeIds);
        });
    }

    CompletableFuture<List<Key>> getAllUserAddresses();

    /**
     * Queries registered users matching the given {@link UserQuery} with sorting and pagination.
     *
     * <p>Requires {@link DataStoreCapabilities#supportsGlobalUserEnumeration()}.
     * The default implementation falls back to filtering and sorting {@link #getAllUsers()} in memory.
     *
     * @param query search, filter, sort, and pagination criteria
     * @return matching users for the requested page
     */
    default CompletableFuture<List<MailUser>> queryUsers(UserQuery query) {
        Objects.requireNonNull(query, "query");
        return getAllUsers().thenApply(users -> users.stream()
                .filter(user -> matchesUserQuery(user, query))
                .sorted(userComparator(query.sort()))
                .skip(query.offset())
                .limit(query.pageSize())
                .toList());
    }

    /**
     * Counts registered users matching the given {@link UserQuery} (ignoring page and pageSize).
     *
     * <p>Requires {@link DataStoreCapabilities#supportsGlobalUserEnumeration()}.
     * The default implementation falls back to filtering {@link #getAllUsers()} in memory.
     *
     * @param query search and filter criteria
     * @return total number of matching users
     */
    default CompletableFuture<Long> countUsers(UserQuery query) {
        Objects.requireNonNull(query, "query");
        return getAllUsers().thenApply(users -> users.stream()
                .filter(user -> matchesUserQuery(user, query))
                .count());
    }

    /**
     * Searches active user addresses matching the given prefix, sorted ascending by address.
     *
     * <p>Requires {@link DataStoreCapabilities#supportsGlobalUserEnumeration()}.
     * A {@code null} or blank prefix matches all active addresses up to {@code limit}.
     * Prefixes starting with {@code "minecraft:"} match addresses in the {@code minecraft}
     * namespace against the value portion.
     *
     * @param prefix case-insensitive address prefix (optional)
     * @param limit  maximum number of addresses to return (must be >= 1)
     * @return matching active user addresses
     */
    default CompletableFuture<List<Key>> searchUserAddresses(@Nullable String prefix, int limit) {
        if (limit < 1) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("limit must be >= 1: " + limit));
        }
        String normalized = prefix == null ? "" : prefix.trim().toLowerCase(Locale.ROOT);
        return getAllUsers().thenApply(users -> users.stream()
                .filter(MailUser::isActive)
                .map(MailUser::key)
                .filter(key -> matchesAddressPrefix(key, normalized))
                .sorted(Comparator.comparing(k -> k.asMinimalString().toLowerCase(Locale.ROOT)))
                .limit(limit)
                .toList());
    }

    /**
     * Searches active user addresses matching the given prefix after an exclusive lower-bound
     * minimal address cursor, sorted ascending by address.
     *
     * <p>Requires {@link DataStoreCapabilities#supportsGlobalUserEnumeration()}.
     * When {@code afterAddress} is {@code null} or blank, this delegates to
     * {@link #searchUserAddresses(String, int)}.
     *
     * @param prefix       case-insensitive address prefix (optional)
     * @param limit        maximum number of addresses to return (must be >= 1)
     * @param afterAddress exclusive lower-bound minimal address cursor from the previous page (optional)
     * @return matching active user addresses strictly greater than {@code afterAddress}
     */
    default CompletableFuture<List<Key>> searchUserAddresses(
            @Nullable String prefix, int limit, @Nullable String afterAddress) {
        if (limit < 1) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("limit must be >= 1: " + limit));
        }
        String normalizedCursor = afterAddress == null ? "" : afterAddress.trim().toLowerCase(Locale.ROOT);
        if (normalizedCursor.isEmpty()) {
            return searchUserAddresses(prefix, limit);
        }
        String normalized = prefix == null ? "" : prefix.trim().toLowerCase(Locale.ROOT);
        return getAllUsers().thenApply(users -> users.stream()
                .filter(MailUser::isActive)
                .map(MailUser::key)
                .filter(key -> matchesAddressPrefix(key, normalized))
                .filter(key -> key.asMinimalString().toLowerCase(Locale.ROOT).compareTo(normalizedCursor) > 0)
                .sorted(Comparator.comparing(k -> k.asMinimalString().toLowerCase(Locale.ROOT)))
                .limit(limit)
                .toList());
    }

    private static boolean matchesUserQuery(MailUser user, UserQuery query) {
        switch (query.statusFilter()) {
            case ACTIVE -> {
                if (user.status() != UserStatus.ACTIVE) {
                    return false;
                }
            }
            case DISABLED -> {
                if (user.status() != UserStatus.DISABLED) {
                    return false;
                }
            }
            case ALL -> {
            }
        }
        switch (query.userTypeFilter()) {
            case PLAYER -> {
                if (!(user instanceof PlayerUser)) {
                    return false;
                }
            }
            case PLUGIN -> {
                if (!(user instanceof PluginUser)) {
                    return false;
                }
            }
            case SYSTEM -> {
                if (!(user instanceof SystemUser)) {
                    return false;
                }
            }
            case ALL -> {
            }
        }
        String namespace = query.namespace();
        if (namespace != null && !user.key().namespace().equalsIgnoreCase(namespace)) {
            return false;
        }
        String searchText = query.searchText();
        if (searchText != null) {
            String needle = searchText.toLowerCase(Locale.ROOT);
            String name = user.name() == null ? "" : user.name().toLowerCase(Locale.ROOT);
            String minimalAddress = user.key().asMinimalString().toLowerCase(Locale.ROOT);
            String fullAddress = user.key().asString().toLowerCase(Locale.ROOT);
            if (!name.contains(needle) && !minimalAddress.contains(needle) && !fullAddress.contains(needle)) {
                return false;
            }
        }
        return true;
    }

    private static Comparator<MailUser> userComparator(UserQuery.UserSort sort) {
        Comparator<MailUser> byName = Comparator.comparing(
                u -> u.name() == null ? "" : u.name().toLowerCase(Locale.ROOT));
        Comparator<MailUser> byAddress = Comparator.comparing(
                u -> u.key().asMinimalString().toLowerCase(Locale.ROOT));
        Comparator<MailUser> byId = Comparator.comparing(u -> u.id().toString());
        return switch (sort) {
            case NAME_ASC -> byName.thenComparing(byId);
            case NAME_DESC -> byName.reversed().thenComparing(byId);
            case ADDRESS_ASC -> byAddress.thenComparing(byId);
            case ADDRESS_DESC -> byAddress.reversed().thenComparing(byId);
        };
    }

    private static boolean matchesAddressPrefix(Key key, String normalizedPrefix) {
        if (normalizedPrefix.isEmpty()) {
            return true;
        }
        if (normalizedPrefix.startsWith(Key.MINECRAFT_NAMESPACE + ":")) {
            if (!Key.MINECRAFT_NAMESPACE.equals(key.namespace())) {
                return false;
            }
            String valuePrefix = normalizedPrefix.substring(Key.MINECRAFT_NAMESPACE.length() + 1);
            return key.value().toLowerCase(Locale.ROOT).startsWith(valuePrefix);
        }
        return key.asMinimalString().toLowerCase(Locale.ROOT).startsWith(normalizedPrefix);
    }
}
