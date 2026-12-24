package net.sabafly.mailbox.paper.database;

import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.paper.mail.PlayerMailUser;
import net.sabafly.mailbox.paper.mail.PluginMailUser;
import net.sabafly.mailbox.common.model.SystemMailUser;
import net.sabafly.mailbox.common.storage.h2.H2DataStore;
import net.sabafly.mailbox.common.concurrent.AsyncExecutor;
import net.sabafly.mailbox.common.event.EventBusImpl;
import net.sabafly.mailbox.common.service.UserServiceImpl;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.UserStatus;
import net.sabafly.mailbox.api.query.Page;
import net.sabafly.mailbox.api.query.UserQuery;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.api.storage.DataStoreCapabilities;
import net.sabafly.mailbox.api.storage.UserStore;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.lang.reflect.Field;
import java.sql.Statement;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UserSearchTest {

    private H2DataStore database;
    private Server previousServer;
    private Map<UUID, OfflinePlayer> offlinePlayers;
    private PlayerMailUser steve;
    private PlayerMailUser alex;
    private PlayerMailUser specialPlayer;
    private PluginMailUser shopMarket;
    private PluginMailUser shopSupport;
    private SystemMailUser systemUser;

    @BeforeEach
    void setUp() throws Exception {
        offlinePlayers = new ConcurrentHashMap<>();
        Server server = mock(Server.class);
        when(server.getPluginManager()).thenReturn(mock(PluginManager.class));
        when(server.getOfflinePlayer(Mockito.any(UUID.class))).thenAnswer(inv -> {
            UUID id = inv.getArgument(0);
            return offlinePlayers.computeIfAbsent(id, key -> {
                OfflinePlayer stub = mock(OfflinePlayer.class);
                when(stub.getUniqueId()).thenReturn(key);
                return stub;
            });
        });
        Field serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        previousServer = (Server) serverField.get(null);
        serverField.set(null, server);

        String jdbcUrl = "jdbc:h2:mem:user_search_test_" + UUID.randomUUID() + ";mode=MySQL;DB_CLOSE_DELAY=-1";
        database = new H2DataStore(jdbcUrl, Runnable::run);
        database.initialize().join();

        steve = playerUser(UUID.fromString("00000000-0000-0000-0000-000000000001"), "Steve", UserStatus.ACTIVE);
        alex = playerUser(UUID.fromString("00000000-0000-0000-0000-000000000002"), "Alex", UserStatus.DISABLED);
        specialPlayer = playerUser(UUID.fromString("00000000-0000-0000-0000-000000000003"), "Hero_100%", UserStatus.ACTIVE);
        shopMarket = PluginMailUser.createPlugin(
                UUID.fromString("00000000-0000-0000-0000-000000000004"), "Market Bot", "shop", null, null);
        shopSupport = PluginMailUser.createPlugin(
                UUID.fromString("00000000-0000-0000-0000-000000000005"), "Support Desk", "shop", null, null);
        assertTrue(database.users().createUser(steve).join());
        assertTrue(database.users().createUser(alex).join());
        assertTrue(database.users().createUser(specialPlayer).join());
        assertTrue(database.users().createUser(shopMarket).join());
        assertTrue(database.users().createUser(shopSupport).join());
        systemUser = (SystemMailUser) database.users().getUser(SystemMailUser.SYSTEM_UUID).join().orElseThrow();
    }

    @AfterEach
    void tearDown() throws Exception {
        try {
            database.closeAsync().join();
        } finally {
            Field serverField = Bukkit.class.getDeclaredField("server");
            serverField.setAccessible(true);
            serverField.set(null, previousServer);
        }
    }

    private PlayerMailUser playerUser(UUID id, String name, UserStatus status) {
        OfflinePlayer offlinePlayer = mock(OfflinePlayer.class);
        when(offlinePlayer.getUniqueId()).thenReturn(id);
        when(offlinePlayer.getName()).thenReturn(name);
        offlinePlayers.put(id, offlinePlayer);
        return new PlayerMailUser(offlinePlayer, Key.key("minecraft", MailUser.sanitizeName(name)), status, name);
    }

    @Test
    void queryUsersSupportsStatusTypeNamespaceAndSearchFilters() {
        UserStore users = database.users();

        // Status filter
        List<MailUser> disabled = users.queryUsers(UserQuery.builder()
                .statusFilter(UserQuery.StatusFilter.DISABLED)
                .build()).join();
        assertEquals(List.of(alex.id()), disabled.stream().map(MailUser::id).toList());
        assertEquals(1L, users.countUsers(UserQuery.builder()
                .statusFilter(UserQuery.StatusFilter.DISABLED)
                .build()).join());

        // Type filter
        List<MailUser> plugins = users.queryUsers(UserQuery.builder()
                .userTypeFilter(UserQuery.UserTypeFilter.PLUGIN)
                .sort(UserQuery.UserSort.NAME_ASC)
                .build()).join();
        assertEquals(List.of(shopMarket.id(), shopSupport.id()), plugins.stream().map(MailUser::id).toList());

        List<MailUser> systems = users.queryUsers(UserQuery.builder()
                .userTypeFilter(UserQuery.UserTypeFilter.SYSTEM)
                .build()).join();
        assertEquals(List.of(systemUser.id()), systems.stream().map(MailUser::id).toList());

        // Namespace filter (minecraft vs plugin)
        assertEquals(3L, users.countUsers(UserQuery.builder().namespace("minecraft").build()).join());
        assertEquals(2L, users.countUsers(UserQuery.builder().namespace("shop").build()).join());
        assertEquals(1L, users.countUsers(UserQuery.builder().namespace("mailbox").build()).join());

        // Search by display name, minimal address, and full minecraft: address
        List<MailUser> byDisplayName = users.queryUsers(UserQuery.builder()
                .searchText("desk")
                .build()).join();
        assertEquals(List.of(shopSupport.id()), byDisplayName.stream().map(MailUser::id).toList());

        List<MailUser> byFullMinecraftAddress = users.queryUsers(UserQuery.builder()
                .searchText("minecraft:ste")
                .build()).join();
        assertEquals(List.of(steve.id()), byFullMinecraftAddress.stream().map(MailUser::id).toList());
    }

    @Test
    void queryUsersEscapesLikeWildcards() {
        List<MailUser> byPercent = database.users().queryUsers(UserQuery.builder()
                .searchText("100%")
                .build()).join();
        assertEquals(List.of(specialPlayer.id()), byPercent.stream().map(MailUser::id).toList());

        List<MailUser> byUnderscore = database.users().queryUsers(UserQuery.builder()
                .searchText("hero_1")
                .build()).join();
        assertEquals(List.of(specialPlayer.id()), byUnderscore.stream().map(MailUser::id).toList());
    }

    @Test
    void queryUsersSupportsSortingAndPagination() {
        UserQuery page1Query = UserQuery.builder()
                .statusFilter(UserQuery.StatusFilter.ACTIVE)
                .sort(UserQuery.UserSort.ADDRESS_ASC)
                .page(1)
                .pageSize(2)
                .build();
        UserQuery page2Query = UserQuery.builder()
                .statusFilter(UserQuery.StatusFilter.ACTIVE)
                .sort(UserQuery.UserSort.ADDRESS_ASC)
                .page(2)
                .pageSize(2)
                .build();
        UserQuery outOfRangeQuery = UserQuery.builder()
                .statusFilter(UserQuery.StatusFilter.ACTIVE)
                .sort(UserQuery.UserSort.ADDRESS_ASC)
                .page(10)
                .pageSize(2)
                .build();

        assertEquals(5L, database.users().countUsers(page1Query).join());
        List<MailUser> p1 = database.users().queryUsers(page1Query).join();
        List<MailUser> p2 = database.users().queryUsers(page2Query).join();
        List<MailUser> p10 = database.users().queryUsers(outOfRangeQuery).join();

        assertEquals(2, p1.size());
        assertEquals(2, p2.size());
        assertTrue(p10.isEmpty());
        assertNotEquals(p1.get(0).id(), p2.get(0).id());
    }

    @Test
    void searchUserAddressesFiltersActiveUsersByPrefixAndLimit() {
        // Excludes DISABLED user (alex)
        List<Key> allActive = database.users().searchUserAddresses("", 20).join();
        assertFalse(allActive.contains(alex.key()));
        assertEquals(5, allActive.size());

        // Prefix without namespace matches minimal address
        assertEquals(List.of(steve.key()), database.users().searchUserAddresses("st", 10).join());

        // Prefix with minecraft: matches minecraft namespace only
        assertEquals(List.of(steve.key()), database.users().searchUserAddresses("minecraft:st", 10).join());
        assertEquals(2, database.users().searchUserAddresses("minecraft:", 10).join().size());

        // Plugin namespace prefix
        assertEquals(List.of(shopMarket.key(), shopSupport.key()),
                database.users().searchUserAddresses("shop:", 10).join());

        // Limit cap
        assertEquals(1, database.users().searchUserAddresses("shop:", 1).join().size());

        // Invalid limit
        CompletionException ex = assertThrows(CompletionException.class,
                () -> database.users().searchUserAddresses("s", 0).join());
        assertInstanceOf(IllegalArgumentException.class, ex.getCause());
    }

    @Test
    void searchUserAddressesSupportsCursorPagination() {
        List<Key> expectedAll = database.users().searchUserAddresses("", 20).join();
        assertEquals(5, expectedAll.size());

        // Null and blank cursors match first page
        List<Key> page1 = database.users().searchUserAddresses("", 2, null).join();
        assertEquals(expectedAll.subList(0, 2), page1);
        assertEquals(page1, database.users().searchUserAddresses("", 2, "   ").join());

        // Cursor advancement across pages and empty tail page
        List<Key> page2 = database.users().searchUserAddresses("", 2, page1.getLast().asMinimalString()).join();
        assertEquals(expectedAll.subList(2, 4), page2);

        List<Key> page3 = database.users().searchUserAddresses("", 2, page2.getLast().asMinimalString()).join();
        assertEquals(expectedAll.subList(4, 5), page3);

        List<Key> emptyTail = database.users().searchUserAddresses("", 2, page3.getLast().asMinimalString()).join();
        assertTrue(emptyTail.isEmpty());

        // minecraft: prefix paging
        List<Key> expectedMc = database.users().searchUserAddresses("minecraft:", 10).join();
        assertEquals(2, expectedMc.size());
        List<Key> mcPage1 = database.users().searchUserAddresses("minecraft:", 1, null).join();
        assertEquals(List.of(expectedMc.get(0)), mcPage1);
        List<Key> mcPage2 = database.users().searchUserAddresses(
                "minecraft:", 1, mcPage1.getLast().asMinimalString()).join();
        assertEquals(List.of(expectedMc.get(1)), mcPage2);
        assertTrue(database.users().searchUserAddresses(
                "minecraft:", 1, mcPage2.getLast().asMinimalString()).join().isEmpty());

        // Invalid limit with cursor
        CompletionException ex = assertThrows(CompletionException.class,
                () -> database.users().searchUserAddresses("", 0, "a").join());
        assertInstanceOf(IllegalArgumentException.class, ex.getCause());
    }

    @Test
    void updateUserSynchronizesDisplayNameForSubsequentSearch() {
        PlayerMailUser renamed = playerUser(steve.id(), "SteveRenamed", UserStatus.ACTIVE);
        assertTrue(database.users().updateUser(renamed).join());

        List<MailUser> found = database.users().queryUsers(UserQuery.builder()
                .searchText("steverenamed")
                .build()).join();
        assertEquals(List.of(steve.id()), found.stream().map(MailUser::id).toList());
    }

    @Test
    void legacySchemaBackfillsUserTypeAndDisplayNameOnInitialize() throws Exception {
        String jdbcUrl = "jdbc:h2:mem:user_search_legacy_" + UUID.randomUUID() + ";mode=MySQL;DB_CLOSE_DELAY=-1";
        PluginMailUser legacyPlugin = PluginMailUser.createPlugin(
                UUID.randomUUID(), "Legacy Shop", "legacy", null, null);

        try (Connection conn = DriverManager.getConnection(jdbcUrl);
                Statement st = conn.createStatement()) {
            st.execute("""
                    CREATE TABLE mailbox_users (
                        uuid VARCHAR(36) PRIMARY KEY,
                        user_data LONGBLOB DEFAULT NULL,
                        address TEXT DEFAULT NULL UNIQUE,
                        status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE'
                    )
                    """);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO mailbox_users (uuid, user_data, address, status) VALUES (?, ?, ?, ?)")) {
                ps.setString(1, legacyPlugin.id().toString());
                ps.setBytes(2, UserConverter.toJson(legacyPlugin));
                ps.setString(3, legacyPlugin.key().asMinimalString());
                ps.setString(4, UserStatus.ACTIVE.name());
                ps.executeUpdate();
            }
        }

        H2DataStore migrated = new H2DataStore(jdbcUrl, Runnable::run);
        try {
            migrated.initialize().join();
            List<MailUser> found = migrated.users().queryUsers(UserQuery.builder()
                    .userTypeFilter(UserQuery.UserTypeFilter.PLUGIN)
                    .searchText("Legacy Shop")
                    .build()).join();
            assertEquals(List.of(legacyPlugin.id()), found.stream().map(MailUser::id).toList());
        } finally {
            migrated.closeAsync().join();
        }
    }

    @Test
    void userServiceSearchAndCapabilityEnforcement() {
        AsyncExecutor executor = new AsyncExecutor("user-search-test-", 1);
        try {
            UserServiceImpl service = new UserServiceImpl(
                    database,
                    executor,
                    new EventBusImpl(),
                    _ -> {},
                    (_, _) -> CompletableFuture.completedFuture(null));

            Page<MailUser> page = service.search(UserQuery.builder()
                    .namespace("shop")
                    .sort(UserQuery.UserSort.NAME_ASC)
                    .page(1)
                    .pageSize(1)
                    .build()).join();
            assertEquals(1, page.items().size());
            assertEquals(2L, page.totalItems());
            assertEquals(2, page.totalPages());
            assertTrue(page.hasNext());
            assertEquals(shopMarket.id(), page.items().get(0).id());

            List<Key> addresses = service.searchAddresses("shop:", 5).join();
            assertEquals(List.of(shopMarket.key(), shopSupport.key()), addresses);

            // Restricted DataStore with supportsGlobalUserEnumeration = false
            DataStore restrictedStore = Mockito.mock(DataStore.class);
            when(restrictedStore.id()).thenReturn("restricted-slave");
            when(restrictedStore.capabilities()).thenReturn(DataStoreCapabilities.minimalProxy());
            UserServiceImpl restrictedService = new UserServiceImpl(
                    restrictedStore,
                    executor,
                    new EventBusImpl(),
                    _ -> {},
                    (_, _) -> CompletableFuture.completedFuture(null));

            CompletionException searchEx = assertThrows(CompletionException.class,
                    () -> restrictedService.search(UserQuery.defaultQuery()).join());
            MailException searchMailEx = assertInstanceOf(MailException.class, searchEx.getCause());
            assertEquals(MailException.ErrorCode.UNSUPPORTED_OPERATION, searchMailEx.errorCode());

            CompletionException addrEx = assertThrows(CompletionException.class,
                    () -> restrictedService.searchAddresses("st", 10).join());
            MailException addrMailEx = assertInstanceOf(MailException.class, addrEx.getCause());
            assertEquals(MailException.ErrorCode.UNSUPPORTED_OPERATION, addrMailEx.errorCode());
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void backfillIsolatesCorruptedRowsAndPreservesFullLongDisplayNamesAcrossVarcharMigration() throws Exception {
        String jdbcUrl = "jdbc:h2:mem:user_search_long_" + UUID.randomUUID() + ";mode=MySQL;DB_CLOSE_DELAY=-1";
        String longPrefix = "A".repeat(260);
        String tailA = longPrefix + "_alpha_tail";
        String tailB = longPrefix + "_beta_tail";
        PluginMailUser longUserA = PluginMailUser.createPlugin(UUID.randomUUID(), tailA, "longa", null, null);
        PluginMailUser longUserB = PluginMailUser.createPlugin(UUID.randomUUID(), tailB, "longb", null, null);
        UUID corruptedId = UUID.randomUUID();

        try (Connection conn = DriverManager.getConnection(jdbcUrl);
                Statement st = conn.createStatement()) {
            st.execute("""
                    CREATE TABLE mailbox_users (
                        uuid VARCHAR(36) PRIMARY KEY,
                        user_data LONGBLOB DEFAULT NULL,
                        address TEXT DEFAULT NULL UNIQUE,
                        status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
                        user_type VARCHAR(16) DEFAULT NULL,
                        display_name VARCHAR(255) DEFAULT NULL
                    )
                    """);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO mailbox_users (uuid, user_data, address, status, user_type, display_name) VALUES (?, ?, ?, ?, ?, ?)")) {
                // Previously truncated at 255 chars under old VARCHAR(255) schema
                ps.setString(1, longUserA.id().toString());
                ps.setBytes(2, UserConverter.toJson(longUserA));
                ps.setString(3, longUserA.key().asMinimalString());
                ps.setString(4, UserStatus.ACTIVE.name());
                ps.setString(5, "PLUGIN");
                ps.setString(6, tailA.substring(0, 255));
                ps.executeUpdate();

                // Corrupted JSON row with NULL search columns must not fail startup
                ps.setString(1, corruptedId.toString());
                ps.setBytes(2, "{not-valid-json".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                ps.setString(3, "broken:row");
                ps.setString(4, UserStatus.ACTIVE.name());
                ps.setString(5, null);
                ps.setString(6, null);
                ps.executeUpdate();
            }
        }

        H2DataStore migrated = new H2DataStore(jdbcUrl, Runnable::run);
        try {
            assertDoesNotThrow(() -> migrated.initialize().join());
            assertTrue(migrated.users().createUser(longUserB).join());

            // Tail beyond 255 chars is searchable for both migrated and newly created users
            List<MailUser> foundAlpha = migrated.users().queryUsers(UserQuery.builder()
                    .searchText("alpha_tail")
                    .build()).join();
            assertEquals(List.of(longUserA.id()), foundAlpha.stream().map(MailUser::id).toList());

            List<MailUser> foundBeta = migrated.users().queryUsers(UserQuery.builder()
                    .searchText("beta_tail")
                    .build()).join();
            assertEquals(List.of(longUserB.id()), foundBeta.stream().map(MailUser::id).toList());

            // Sorting compares beyond 255 chars
            List<MailUser> sortedDesc = migrated.users().queryUsers(UserQuery.builder()
                    .userTypeFilter(UserQuery.UserTypeFilter.PLUGIN)
                    .sort(UserQuery.UserSort.NAME_DESC)
                    .build()).join();
            assertEquals(List.of(longUserB.id(), longUserA.id()), sortedDesc.stream().map(MailUser::id).toList());
        } finally {
            migrated.closeAsync().join();
        }
    }
}
