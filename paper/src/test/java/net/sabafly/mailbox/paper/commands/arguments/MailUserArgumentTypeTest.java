package net.sabafly.mailbox.paper.commands.arguments;

import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.api.model.UserStatus;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.api.storage.DataStoreCapabilities;
import net.sabafly.mailbox.api.storage.UserStore;
import net.sabafly.mailbox.common.storage.h2.H2DataStore;
import net.sabafly.mailbox.paper.mail.PlayerMailUser;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MailUserArgumentTypeTest {

    @Test
    void storeAndOnlineSuggestionsApplyLimitAfterPermissionFilter() {
        String jdbcUrl = "jdbc:h2:mem:arg_suggest_" + UUID.randomUUID() + ";mode=MySQL;DB_CLOSE_DELAY=-1";
        H2DataStore store = new H2DataStore(jdbcUrl, Runnable::run);
        store.initialize().join();
        try {
            List<Player> onlinePlayers = new ArrayList<>();
            Key targetKey = Key.key("minecraft", "a100");
            for (int i = 0; i <= 100; i++) {
                String name = String.format("a%03d", i);
                UUID id = UUID.randomUUID();
                Player p = Mockito.mock(Player.class);
                when(p.getUniqueId()).thenReturn(id);
                when(p.getName()).thenReturn(name);
                store.users().createUser(new PlayerMailUser(p, Key.key("minecraft", name), UserStatus.ACTIVE)).join();
                onlinePlayers.add(p);
            }

            List<Integer> observedLimits = new ArrayList<>();
            UserStore delegateUsers = store.users();
            UserStore recordingUsers = (UserStore) Proxy.newProxyInstance(
                    UserStore.class.getClassLoader(),
                    new Class<?>[] { UserStore.class },
                    (proxy, method, args) -> {
                        if ("searchUserAddresses".equals(method.getName()) && args != null && args.length >= 2) {
                            observedLimits.add((Integer) args[1]);
                        }
                        return method.invoke(delegateUsers, args);
                    });
            DataStore recordingStore = (DataStore) Proxy.newProxyInstance(
                    DataStore.class.getClassLoader(),
                    new Class<?>[] { DataStore.class },
                    (proxy, method, args) -> "users".equals(method.getName())
                            ? recordingUsers
                            : method.invoke(store, args));

            List<Key> storeSuggestions = MailUserArgumentType.resolveSuggestionAddresses(
                    recordingStore, "a", key -> key.equals(targetKey));
            assertEquals(List.of(targetKey), storeSuggestions);
            assertFalse(observedLimits.isEmpty());
            assertTrue(observedLimits.stream().allMatch(limit -> limit <= MailUserArgumentType.SUGGESTION_LIMIT),
                    "Expected all searchUserAddresses limits <= " + MailUserArgumentType.SUGGESTION_LIMIT
                            + ", observed: " + observedLimits);

            List<Key> onlineSuggestions = MailUserArgumentType.resolveOnlineSuggestionAddresses(
                    onlinePlayers, "a", key -> key.equals(targetKey));
            assertEquals(List.of(targetKey), onlineSuggestions);
        } finally {
            store.closeAsync().join();
        }
    }

    @Test
    void resolveSuggestionAddressesStopsWhenCursorDoesNotAdvance() {
        List<Key> repeatedPage = new ArrayList<>(MailUserArgumentType.SUGGESTION_LIMIT);
        for (int i = 0; i < MailUserArgumentType.SUGGESTION_LIMIT; i++) {
            repeatedPage.add(Key.key("minecraft", String.format("a%03d", i)));
        }

        AtomicInteger calls = new AtomicInteger();
        UserStore staleCursorStore = mock(UserStore.class);
        when(staleCursorStore.searchUserAddresses(anyString(), anyInt())).thenAnswer(_ -> {
            calls.incrementAndGet();
            return CompletableFuture.completedFuture(repeatedPage);
        });
        when(staleCursorStore.searchUserAddresses(anyString(), anyInt(), anyString())).thenAnswer(_ -> {
            calls.incrementAndGet();
            return CompletableFuture.completedFuture(repeatedPage);
        });

        DataStore store = mock(DataStore.class);
        when(store.capabilities()).thenReturn(DataStoreCapabilities.fullLocal());
        when(store.users()).thenReturn(staleCursorStore);

        Key allowed = Key.key("minecraft", "a000");
        List<Key> suggestions = MailUserArgumentType.resolveSuggestionAddresses(store, "a", allowed::equals);
        assertEquals(List.of(allowed), suggestions);
        assertEquals(2, calls.get());
    }
}
