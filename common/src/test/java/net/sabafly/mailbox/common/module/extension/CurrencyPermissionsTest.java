package net.sabafly.mailbox.common.module.extension;

import net.kyori.adventure.util.TriState;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import net.sabafly.mailbox.api.extension.EconomyProvider;
import net.sabafly.mailbox.api.extension.ResolvedCurrency;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class CurrencyPermissionsTest {

    private static Function<String, TriState> permissions(Map<String, TriState> values) {
        return node -> values.getOrDefault(node, TriState.NOT_SET);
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
        Function<String, TriState> subject = permissions(Map.of(
                "mailbox.attachment.currency.*", TriState.TRUE,
                "mailbox.attachment.currency.vault2.gold", TriState.FALSE));

        assertFalse(CurrencyPermissions.hasPermission(subject, CurrencyId.parse("vault2:gold")));
        assertTrue(CurrencyPermissions.hasPermission(subject, CurrencyId.parse("vault2:gems")));
        assertTrue(CurrencyPermissions.hasPermission(subject, CurrencyId.parse("vault:default")));
    }

    @Test
    void namespaceWildcardOverridesGlobalWildcardAndSpecificOverridesNamespace() {
        Function<String, TriState> subject = permissions(Map.of(
                "mailbox.attachment.currency.*", TriState.TRUE,
                "mailbox.attachment.currency.vault2.*", TriState.FALSE,
                "mailbox.attachment.currency.vault2.gold", TriState.TRUE));

        assertTrue(CurrencyPermissions.hasPermission(subject, CurrencyId.parse("vault2:gold")));
        assertFalse(CurrencyPermissions.hasPermission(subject, CurrencyId.parse("vault2:gems")));
        assertTrue(CurrencyPermissions.hasPermission(subject, CurrencyId.parse("vault:default")));
    }

    @Test
    void deniesWhenAllPermissionNodesAreUnsetOrFalse() {
        Function<String, TriState> unset = permissions(Map.of());
        assertFalse(CurrencyPermissions.hasPermission(unset, CurrencyId.parse("vault2:gold")));

        Function<String, TriState> deniedAll = permissions(Map.of("mailbox.attachment.currency.*", TriState.FALSE));
        assertFalse(CurrencyPermissions.hasPermission(deniedAll, CurrencyId.parse("vault2:gold")));
    }

    @Test
    void hasAnyCurrencyPermissionChecksAvailableCurrencies() {
        EconomyProvider provider = Mockito.mock(EconomyProvider.class);
        ResolvedCurrency gold = new ResolvedCurrency(provider, CurrencyId.parse("vault2:gold"));
        ResolvedCurrency gems = new ResolvedCurrency(provider, CurrencyId.parse("vault2:gems"));

        Function<String, TriState> onlyGems = permissions(Map.of(
                "mailbox.attachment.currency.*", TriState.FALSE,
                "mailbox.attachment.currency.vault2.gems", TriState.TRUE));
        assertTrue(CurrencyPermissions.hasAnyCurrencyPermission(onlyGems, List.of(gold, gems)));
        assertFalse(CurrencyPermissions.hasAnyCurrencyPermission(onlyGems, List.of(gold)));

        Function<String, TriState> none = permissions(Map.of("mailbox.attachment.currency.*", TriState.FALSE));
        assertFalse(CurrencyPermissions.hasAnyCurrencyPermission(none, List.of(gold, gems)));
    }
}
