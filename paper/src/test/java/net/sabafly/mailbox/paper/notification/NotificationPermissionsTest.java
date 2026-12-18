package net.sabafly.mailbox.paper.notification;

import net.kyori.adventure.util.TriState;
import org.bukkit.permissions.Permissible;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

class NotificationPermissionsTest {

    private static Permissible mockPermissible(Map<String, TriState> values) {
        Permissible subject = Mockito.mock(Permissible.class);
        when(subject.permissionValue(anyString()))
                .thenAnswer(inv -> values.getOrDefault(inv.getArgument(0, String.class), TriState.NOT_SET));
        return subject;
    }

    @Test
    void normalizesChannelIdInPermissionNode() {
        assertEquals("mailbox.notification.channel.toast", NotificationPermissions.permissionNode("  Toast  "));
        assertEquals("mailbox.notification.channel.*", NotificationPermissions.WILDCARD);
    }

    @Test
    void rejectsBlankAndWildcardChannelIds() {
        Permissible subject = mockPermissible(Map.of("mailbox.notification.channel.*", TriState.TRUE));
        assertThrows(IllegalArgumentException.class, () -> NotificationPermissions.permissionNode("*"));
        assertThrows(IllegalArgumentException.class, () -> NotificationPermissions.permissionNode(" * "));
        assertThrows(IllegalArgumentException.class, () -> NotificationPermissions.permissionNode("   "));
        assertThrows(IllegalArgumentException.class, () -> NotificationPermissions.hasPermission(subject, "*"));
    }

    @Test
    void wildcardTrueAllowsAnyChannelAndSpecificFalseOverridesIt() {
        Permissible subject = mockPermissible(Map.of(
                "mailbox.notification.channel.*", TriState.TRUE,
                "mailbox.notification.channel.toast", TriState.FALSE));

        assertFalse(NotificationPermissions.hasPermission(subject, "toast"));
        assertFalse(NotificationPermissions.hasPermission(subject, "  Toast  "));
        assertTrue(NotificationPermissions.hasPermission(subject, "chat"));
    }

    @Test
    void specificTrueOverridesWildcardFalse() {
        Permissible subject = mockPermissible(Map.of(
                "mailbox.notification.channel.*", TriState.FALSE,
                "mailbox.notification.channel.chat", TriState.TRUE));

        assertTrue(NotificationPermissions.hasPermission(subject, "chat"));
        assertFalse(NotificationPermissions.hasPermission(subject, "toast"));
    }

    @Test
    void deniesWhenAllPermissionNodesAreUnsetOrFalse() {
        Permissible unset = mockPermissible(Map.of());
        assertFalse(NotificationPermissions.hasPermission(unset, "chat"));

        Permissible deniedAll = mockPermissible(Map.of("mailbox.notification.channel.*", TriState.FALSE));
        assertFalse(NotificationPermissions.hasPermission(deniedAll, "chat"));
    }
}
