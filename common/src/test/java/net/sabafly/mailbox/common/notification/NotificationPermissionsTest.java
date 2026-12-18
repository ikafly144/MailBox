package net.sabafly.mailbox.common.notification;

import net.kyori.adventure.util.TriState;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class NotificationPermissionsTest {

    private static Function<String, TriState> permissions(Map<String, TriState> values) {
        return node -> values.getOrDefault(node, TriState.NOT_SET);
    }

    @Test
    void normalizesChannelIdInPermissionNode() {
        assertEquals("mailbox.notification.channel.toast", NotificationPermissions.permissionNode("  Toast  "));
        assertEquals("mailbox.notification.channel.*", NotificationPermissions.WILDCARD);
    }

    @Test
    void rejectsBlankAndWildcardChannelIds() {
        Function<String, TriState> subject = permissions(Map.of("mailbox.notification.channel.*", TriState.TRUE));
        assertThrows(IllegalArgumentException.class, () -> NotificationPermissions.permissionNode("*"));
        assertThrows(IllegalArgumentException.class, () -> NotificationPermissions.permissionNode(" * "));
        assertThrows(IllegalArgumentException.class, () -> NotificationPermissions.permissionNode("   "));
        assertThrows(IllegalArgumentException.class, () -> NotificationPermissions.hasPermission(subject, "*"));
    }

    @Test
    void wildcardTrueAllowsAnyChannelAndSpecificFalseOverridesIt() {
        Function<String, TriState> subject = permissions(Map.of(
                "mailbox.notification.channel.*", TriState.TRUE,
                "mailbox.notification.channel.toast", TriState.FALSE));

        assertFalse(NotificationPermissions.hasPermission(subject, "toast"));
        assertFalse(NotificationPermissions.hasPermission(subject, "  Toast  "));
        assertTrue(NotificationPermissions.hasPermission(subject, "chat"));
    }

    @Test
    void specificTrueOverridesWildcardFalse() {
        Function<String, TriState> subject = permissions(Map.of(
                "mailbox.notification.channel.*", TriState.FALSE,
                "mailbox.notification.channel.chat", TriState.TRUE));

        assertTrue(NotificationPermissions.hasPermission(subject, "chat"));
        assertFalse(NotificationPermissions.hasPermission(subject, "toast"));
    }

    @Test
    void deniesWhenAllPermissionNodesAreUnsetOrFalse() {
        Function<String, TriState> unset = permissions(Map.of());
        assertFalse(NotificationPermissions.hasPermission(unset, "chat"));

        Function<String, TriState> deniedAll = permissions(Map.of("mailbox.notification.channel.*", TriState.FALSE));
        assertFalse(NotificationPermissions.hasPermission(deniedAll, "chat"));
    }
}
