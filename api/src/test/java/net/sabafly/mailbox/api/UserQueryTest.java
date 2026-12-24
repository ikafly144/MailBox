package net.sabafly.mailbox.api;

import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.PluginUser;
import net.sabafly.mailbox.api.model.SystemUser;
import net.sabafly.mailbox.api.model.UserStatus;
import net.sabafly.mailbox.api.query.UserQuery;
import net.sabafly.mailbox.api.storage.UserStore;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.*;

class UserQueryTest {

    @Test
    void defaultQueryHasExpectedDefaults() {
        UserQuery query = UserQuery.defaultQuery();
        assertNull(query.searchText());
        assertEquals(UserQuery.StatusFilter.ALL, query.statusFilter());
        assertEquals(UserQuery.UserTypeFilter.ALL, query.userTypeFilter());
        assertNull(query.namespace());
        assertEquals(UserQuery.UserSort.NAME_ASC, query.sort());
        assertEquals(1, query.page());
        assertEquals(UserQuery.DEFAULT_PAGE_SIZE, query.pageSize());
        assertEquals(0L, query.offset());
    }

    @Test
    void normalizesBlankAndCaseFieldsAndValidatesBounds() {
        UserQuery normalized = UserQuery.builder()
                .searchText("   ")
                .namespace("  Shop  ")
                .page(3)
                .pageSize(15)
                .build();
        assertNull(normalized.searchText());
        assertEquals("shop", normalized.namespace());
        assertEquals(30L, normalized.offset());

        UserQuery blankNs = UserQuery.builder().namespace("   ").build();
        assertNull(blankNs.namespace());

        assertThrows(IllegalArgumentException.class, () -> UserQuery.builder().page(0).build());
        assertThrows(IllegalArgumentException.class, () -> UserQuery.builder().pageSize(0).build());
        assertThrows(NullPointerException.class, () -> UserQuery.builder().statusFilter(null));
        assertThrows(NullPointerException.class, () -> UserQuery.builder().userTypeFilter(null));
        assertThrows(NullPointerException.class, () -> UserQuery.builder().sort(null));
    }

    @Test
    void defaultUserStoreMethodsFilterSortPaginateAndSearchAddresses() {
        PlayerUser steve = new StubPlayerUser(UUID.randomUUID(), "Steve", Key.key("minecraft", "steve"), UserStatus.ACTIVE);
        PlayerUser alex = new StubPlayerUser(UUID.randomUUID(), "Alex", Key.key("minecraft", "alex"), UserStatus.DISABLED);
        PluginUser shop = new StubPluginUser(UUID.randomUUID(), "Market Bot", Key.key("shop", "market"), "shop", UserStatus.ACTIVE);
        SystemUser system = new StubSystemUser(UUID.randomUUID(), "System", Key.key("mailbox", "system"));

        UserStore store = new InMemoryFallbackUserStore(List.of(steve, alex, shop, system));

        List<MailUser> activePlayers = store.queryUsers(UserQuery.builder()
                .statusFilter(UserQuery.StatusFilter.ACTIVE)
                .userTypeFilter(UserQuery.UserTypeFilter.PLAYER)
                .build()).join();
        assertEquals(List.of(steve), activePlayers);

        long count = store.countUsers(UserQuery.builder()
                .namespace("minecraft")
                .build()).join();
        assertEquals(2L, count);

        List<MailUser> minecraftPrefixed = store.queryUsers(UserQuery.builder()
                .searchText("minecraft:ste")
                .build()).join();
        assertEquals(List.of(steve), minecraftPrefixed);

        List<MailUser> descPage = store.queryUsers(UserQuery.builder()
                .sort(UserQuery.UserSort.NAME_DESC)
                .page(1)
                .pageSize(2)
                .build()).join();
        assertEquals(List.of(system, steve), descPage);

        assertEquals(List.of(Key.key("minecraft", "steve")),
                store.searchUserAddresses("minecraft:st", 10).join());
        assertEquals(List.of(Key.key("shop", "market")),
                store.searchUserAddresses("sh", 10).join());
        assertEquals(2, store.searchUserAddresses("", 2).join().size());
        // Disabled users (alex) must be excluded by default searchUserAddresses even if getAllUserAddresses includes them
        assertTrue(store.searchUserAddresses("al", 10).join().isEmpty());
        assertFalse(store.searchUserAddresses("", 10).join().contains(Key.key("minecraft", "alex")));

        CompletionException ex = assertThrows(CompletionException.class,
                () -> store.searchUserAddresses("a", 0).join());
        assertInstanceOf(IllegalArgumentException.class, ex.getCause());

        // Cursor pagination default method
        List<Key> page1 = store.searchUserAddresses("", 2, null).join();
        assertEquals(2, page1.size());
        assertEquals(page1, store.searchUserAddresses("", 2, "   ").join());
        List<Key> page2 = store.searchUserAddresses("", 2, page1.getLast().asMinimalString()).join();
        assertEquals(1, page2.size());
        assertTrue(store.searchUserAddresses("", 2, page2.getLast().asMinimalString()).join().isEmpty());
        assertEquals(store.searchUserAddresses("", 10).join(),
                List.of(page1.get(0), page1.get(1), page2.get(0)));

        CompletionException cursorLimitEx = assertThrows(CompletionException.class,
                () -> store.searchUserAddresses("", 0, "a").join());
        assertInstanceOf(IllegalArgumentException.class, cursorLimitEx.getCause());
    }

    private record StubPlayerUser(UUID id, String name, Key key, UserStatus status) implements PlayerUser {
        @Override
        public @Nullable URI skinUrl() {
            return null;
        }
    }

    private record StubPluginUser(UUID id, String name, Key key, String pluginId, UserStatus status)
            implements PluginUser {
        @Override
        public String namespace() {
            return key.namespace();
        }

        @Override
        public @Nullable URI skinUrl() {
            return null;
        }
    }

    private record StubSystemUser(UUID id, String name, Key key) implements SystemUser {
        @Override
        public @Nullable URI skinUrl() {
            return null;
        }
    }

    private static final class InMemoryFallbackUserStore implements UserStore {
        private final List<MailUser> users;

        private InMemoryFallbackUserStore(List<MailUser> users) {
            this.users = users;
        }

        @Override
        public CompletableFuture<Boolean> createUser(MailUser user) {
            return CompletableFuture.completedFuture(false);
        }

        @Override
        public CompletableFuture<Boolean> updateUser(MailUser user) {
            return CompletableFuture.completedFuture(false);
        }

        @Override
        public CompletableFuture<Boolean> setUserStatus(UUID uuid, UserStatus status) {
            return CompletableFuture.completedFuture(false);
        }

        @Override
        public CompletableFuture<Boolean> deleteUser(UUID uuid) {
            return CompletableFuture.completedFuture(false);
        }

        @Override
        public <U extends MailUser> CompletableFuture<U> getOrCreateUser(U user) {
            return CompletableFuture.completedFuture(user);
        }

        @Override
        public CompletableFuture<Optional<MailUser>> getUser(@Nullable UUID uuid) {
            return CompletableFuture.completedFuture(Optional.empty());
        }

        @Override
        public CompletableFuture<Optional<MailUser>> getUserByAddress(Key address) {
            return CompletableFuture.completedFuture(Optional.empty());
        }

        @Override
        public CompletableFuture<Boolean> isUserExists(UUID uuid) {
            return CompletableFuture.completedFuture(false);
        }

        @Override
        public CompletableFuture<List<MailUser>> getAllUsers() {
            return CompletableFuture.completedFuture(users);
        }

        @Override
        public CompletableFuture<Map<UUID, MailUser>> getUsersByIds(Collection<UUID> ids) {
            return CompletableFuture.completedFuture(Map.of());
        }

        @Override
        public CompletableFuture<List<Key>> getAllUserAddresses() {
            return CompletableFuture.completedFuture(users.stream()
                    .filter(MailUser::isActive)
                    .map(MailUser::key)
                    .toList());
        }
    }
}
