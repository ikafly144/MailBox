package net.sabafly.mailbox.paper.module.extension;

import net.kyori.adventure.util.TriState;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import org.bukkit.permissions.Permissible;
import org.jspecify.annotations.NullMarked;

import java.util.Collection;
import java.util.Objects;

/**
 * Evaluates per-currency attachment permissions using Paper's {@link TriState}
 * precedence:
 * <ol>
 *   <li>{@code mailbox.attachment.currency.<namespace>.<currency>}</li>
 *   <li>{@code mailbox.attachment.currency.<namespace>.*}</li>
 *   <li>{@code mailbox.attachment.currency.*} (registered default {@code true})</li>
 * </ol>
 * An explicit {@link TriState#FALSE} on a more specific node overrides a
 * broader wildcard grant, and an explicit {@link TriState#TRUE} on a more
 * specific node overrides a broader wildcard denial.
 */
@NullMarked
public final class CurrencyPermissions {

    public static final String PREFIX = "mailbox.attachment.currency.";
    public static final String WILDCARD = PREFIX + "*";

    private CurrencyPermissions() {
    }

    /**
     * Returns the permission node for a specific currency, e.g.
     * {@code mailbox.attachment.currency.vault2.gold}.
     */
    public static String permissionNode(CurrencyId currencyId) {
        Objects.requireNonNull(currencyId, "currencyId");
        return PREFIX + currencyId.namespace() + "." + currencyId.currency();
    }

    /**
     * Returns the namespace-level wildcard permission node, e.g.
     * {@code mailbox.attachment.currency.vault2.*}.
     */
    public static String namespaceWildcard(String namespace) {
        Objects.requireNonNull(namespace, "namespace");
        return PREFIX + namespace + ".*";
    }

    /**
     * Checks whether {@code subject} is permitted to attach {@code currencyId}.
     */
    public static boolean hasPermission(Permissible subject, CurrencyId currencyId) {
        Objects.requireNonNull(subject, "subject");
        Objects.requireNonNull(currencyId, "currencyId");

        TriState specific = subject.permissionValue(permissionNode(currencyId));
        if (specific != null && specific != TriState.NOT_SET) {
            return specific == TriState.TRUE;
        }

        TriState namespace = subject.permissionValue(namespaceWildcard(currencyId.namespace()));
        if (namespace != null && namespace != TriState.NOT_SET) {
            return namespace == TriState.TRUE;
        }

        return subject.permissionValue(WILDCARD) == TriState.TRUE;
    }

    /**
     * Returns {@code true} if {@code subject} has permission to attach at least
     * one currency in {@code currencies}.
     */
    public static boolean hasAnyCurrencyPermission(
            Permissible subject,
            Collection<ResolvedCurrency> currencies) {
        Objects.requireNonNull(subject, "subject");
        Objects.requireNonNull(currencies, "currencies");
        for (ResolvedCurrency resolved : currencies) {
            if (hasPermission(subject, resolved.id())) {
                return true;
            }
        }
        return false;
    }
}
