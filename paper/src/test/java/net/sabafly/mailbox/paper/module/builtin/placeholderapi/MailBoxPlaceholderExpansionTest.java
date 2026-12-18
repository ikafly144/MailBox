package net.sabafly.mailbox.paper.module.builtin.placeholderapi;

import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.api.storage.PlayerMailStats;
import net.sabafly.mailbox.common.service.PlayerMailStatsCache;
import org.bukkit.OfflinePlayer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

class MailBoxPlaceholderExpansionTest {

    private Config config;
    private Messages messages;
    private PlayerMailStatsCache statsCache;
    private MailBoxPlaceholderExpansion expansion;
    private OfflinePlayer player;
    private UUID playerId;

    @BeforeEach
    void setUp() {
        config = new Config();
        messages = new Messages();
        statsCache = Mockito.mock(PlayerMailStatsCache.class);
        playerId = UUID.randomUUID();
        player = Mockito.mock(OfflinePlayer.class);
        when(player.getUniqueId()).thenReturn(playerId);

        expansion = new MailBoxPlaceholderExpansion(
                "ikafly144",
                "1.3.2-beta.0",
                statsCache,
                () -> config,
                () -> messages);
    }

    @Test
    void metadataAndPersistenceConfiguredCorrectly() {
        assertEquals("mailbox", expansion.getIdentifier());
        assertEquals("ikafly144", expansion.getAuthor());
        assertEquals("1.3.2-beta.0", expansion.getVersion());
        assertTrue(expansion.persist());
        assertTrue(expansion.canRegister());
    }

    @Test
    void getPlaceholdersListsAllSupportedKeysAndEachResolvesNonNull() {
        when(statsCache.getOrTriggerRefresh(playerId)).thenReturn(
                new PlayerMailStats(2, 1, 1L, 0, "Hello", "System"));

        List<String> placeholders = expansion.getPlaceholders();
        assertEquals(14, placeholders.size());
        for (String placeholder : placeholders) {
            assertTrue(placeholder.startsWith("%mailbox_") && placeholder.endsWith("%"),
                    "Unexpected placeholder format: " + placeholder);
            String param = placeholder.substring("%mailbox_".length(), placeholder.length() - 1);
            assertNotNull(expansion.onRequest(player, param),
                    "Placeholder did not resolve: " + placeholder);
        }
    }

    @Test
    void resolvesAllPlaceholdersWithPopulatedInbox() {
        config.mail.maxMailCount = 100;
        when(statsCache.getOrTriggerRefresh(playerId)).thenReturn(
                new PlayerMailStats(12, 3, 5L, 1, "<gold>Welcome <bold>Event</bold></gold>", "AdminBot"));

        assertEquals("3", expansion.onRequest(player, "unread"));
        assertEquals("3", expansion.onRequest(player, "UNREAD"));
        assertEquals("12", expansion.onRequest(player, "total"));
        assertEquals("9", expansion.onRequest(player, "read"));
        assertEquals("5", expansion.onRequest(player, "unclaimed_attachments"));
        assertEquals("1", expansion.onRequest(player, "pending_cod"));
        assertEquals("100", expansion.onRequest(player, "max"));
        assertEquals("88", expansion.onRequest(player, "remaining"));
        assertEquals("true", expansion.onRequest(player, "has_unread"));
        assertEquals("true", expansion.onRequest(player, "has_unclaimed_attachments"));
        assertEquals("true", expansion.onRequest(player, "has_pending_cod"));
        assertEquals("false", expansion.onRequest(player, "is_full"));
        assertEquals("Welcome Event", expansion.onRequest(player, "latest_subject"));
        assertEquals("<gold>Welcome <bold>Event</bold></gold>", expansion.onRequest(player, "latest_subject_raw"));
        assertEquals("AdminBot", expansion.onRequest(player, "latest_sender"));
    }

    @Test
    void resolvesEmptyInboxUnlimitedCapacityAndFullInbox() {
        when(statsCache.getOrTriggerRefresh(playerId)).thenReturn(PlayerMailStats.EMPTY);
        config.mail.maxMailCount = 0;
        config.placeholder.unlimitedSymbol = "∞";

        assertEquals("0", expansion.onRequest(player, "unread"));
        assertEquals("0", expansion.onRequest(player, "total"));
        assertEquals("0", expansion.onRequest(player, "read"));
        assertEquals("∞", expansion.onRequest(player, "max"));
        assertEquals("∞", expansion.onRequest(player, "remaining"));
        assertEquals("false", expansion.onRequest(player, "has_unread"));
        assertEquals("false", expansion.onRequest(player, "has_unclaimed_attachments"));
        assertEquals("false", expansion.onRequest(player, "has_pending_cod"));
        assertEquals("false", expansion.onRequest(player, "is_full"));
        assertEquals("", expansion.onRequest(player, "latest_subject"));
        assertEquals("", expansion.onRequest(player, "latest_subject_raw"));
        assertEquals("", expansion.onRequest(player, "latest_sender"));

        // Blank subject falls back to emptySubject plain text, full inbox sets is_full=true & remaining=0
        config.mail.maxMailCount = 5;
        when(statsCache.getOrTriggerRefresh(playerId)).thenReturn(
                new PlayerMailStats(6, 0, 0L, 0, "   ", "System"));
        assertEquals("true", expansion.onRequest(player, "is_full"));
        assertEquals("0", expansion.onRequest(player, "remaining"));
        assertEquals("(No Subject)", expansion.onRequest(player, "latest_subject"));
    }

    @Test
    void returnsNullForNullPlayerOrUnknownPlaceholder() {
        assertNull(expansion.onRequest(null, "unread"));
        assertNull(expansion.onRequest(player, "unknown_key"));
    }
}
