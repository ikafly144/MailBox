package net.sabafly.mailbox.paper.commands.arguments;

import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.paper.mail.PlayerMailUser;
import net.sabafly.mailbox.common.storage.h2.H2DataStore;
import net.sabafly.mailbox.api.model.UserStatus;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

            List<Key> storeSuggestions = MailUserArgumentType.resolveSuggestionAddresses(
                    store, "a", key -> key.equals(targetKey));
            assertEquals(List.of(targetKey), storeSuggestions);

            List<Key> onlineSuggestions = MailUserArgumentType.resolveOnlineSuggestionAddresses(
                    onlinePlayers, "a", key -> key.equals(targetKey));
            assertEquals(List.of(targetKey), onlineSuggestions);
        } finally {
            store.closeAsync().join();
        }
    }
}
