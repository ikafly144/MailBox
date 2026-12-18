package net.sabafly.mailbox.paper.module.extension;

import net.kyori.adventure.util.TriState;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import org.bukkit.permissions.Permissible;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

class CurrencyPermissionsTest {

    private static Permissible mockPermissible(Map<String, TriState> values) {
        Permissible subject = Mockito.mock(Permissible.class);
        when(subject.permissionValue(anyString()))
                .thenAnswer(inv -> values.getOrDefault(inv.getArgument(0, String.class), TriState.NOT_SET));
        return subject;
    }

    @Test
    void formatsPermissionNodesWithDotSeparator() {
        CurrencyId gold = CurrencyId.parse("vault2:gold");
        assertEquals("mailbox.attachment.currency.vault2.gold", CurrencyPermissions.permissionNode(gold));
        assertEquals("mailbox.attachment.currency.vault2.*", CurrencyPermissions.namespaceWildcard("vault2"));
        assertEquals("mailbox.attachment.currency.*", CurrencyPermissions.WILDCARD);
    }

    @Test
    void wildcardTrueAllowsAnyCurrencyAndSpecificFalseOverridesIt() {
        Permissible subject = mockPermissible(Map.of(
                "mailbox.attachment.currency.*", TriState.TRUE,
                "mailbox.attachment.currency.vault2.gold", TriState.FALSE));

        assertFalse(CurrencyPermissions.hasPermission(subject, CurrencyId.parse("vault2:gold")));
        assertTrue(CurrencyPermissions.hasPermission(subject, CurrencyId.parse("vault2:gems")));
        assertTrue(CurrencyPermissions.hasPermission(subject, CurrencyId.parse("vault:default")));
    }

    @Test
    void namespaceWildcardOverridesGlobalWildcardAndSpecificOverridesNamespace() {
        Permissible subject = mockPermissible(Map.of(
                "mailbox.attachment.currency.*", TriState.TRUE,
                "mailbox.attachment.currency.vault2.*", TriState.FALSE,
                "mailbox.attachment.currency.vault2.gold", TriState.TRUE));

        assertTrue(CurrencyPermissions.hasPermission(subject, CurrencyId.parse("vault2:gold")));
        assertFalse(CurrencyPermissions.hasPermission(subject, CurrencyId.parse("vault2:gems")));
        assertTrue(CurrencyPermissions.hasPermission(subject, CurrencyId.parse("vault:default")));
    }

    @Test
    void deniesWhenAllPermissionNodesAreUnsetOrFalse() {
        Permissible unset = mockPermissible(Map.of());
        assertFalse(CurrencyPermissions.hasPermission(unset, CurrencyId.parse("vault2:gold")));

        Permissible deniedAll = mockPermissible(Map.of("mailbox.attachment.currency.*", TriState.FALSE));
        assertFalse(CurrencyPermissions.hasPermission(deniedAll, CurrencyId.parse("vault2:gold")));
    }

    @Test
    void hasAnyCurrencyPermissionChecksAvailableCurrencies() {
        EconomyProvider provider = Mockito.mock(EconomyProvider.class);
        ResolvedCurrency gold = new ResolvedCurrency(provider, CurrencyId.parse("vault2:gold"));
        ResolvedCurrency gems = new ResolvedCurrency(provider, CurrencyId.parse("vault2:gems"));

        Permissible onlyGems = mockPermissible(Map.of(
                "mailbox.attachment.currency.*", TriState.FALSE,
                "mailbox.attachment.currency.vault2.gems", TriState.TRUE));
        assertTrue(CurrencyPermissions.hasAnyCurrencyPermission(onlyGems, List.of(gold, gems)));
        assertFalse(CurrencyPermissions.hasAnyCurrencyPermission(onlyGems, List.of(gold)));

        Permissible none = mockPermissible(Map.of("mailbox.attachment.currency.*", TriState.FALSE));
        assertFalse(CurrencyPermissions.hasAnyCurrencyPermission(none, List.of(gold, gems)));
    }
}
