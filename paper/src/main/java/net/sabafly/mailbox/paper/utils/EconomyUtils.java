package net.sabafly.mailbox.paper.utils;

import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.paper.module.extension.EconomyProvider;
import net.sabafly.mailbox.paper.module.extension.ModuleExtensions;
import net.sabafly.mailbox.paper.module.extension.ResolvedCurrency;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.util.Optional;

/**
 * Safe façade over {@link ModuleExtensions}'s registered {@link EconomyProvider}s.
 */
@NullMarked
public final class EconomyUtils {

    private EconomyUtils() {
    }

    public static boolean isAvailable() {
        return MailBoxPaper.tryExtensions().map(ModuleExtensions::hasAvailableEconomy).orElse(false);
    }

    public static EconomyProvider primary() {
        return MailBoxPaper.tryExtensions().map(ModuleExtensions::primaryEconomy).orElse(EconomyProvider.NO_OP);
    }

    public static Optional<ResolvedCurrency> resolve(@Nullable CurrencyId currencyId) {
        return MailBoxPaper.tryExtensions().flatMap(ext -> ext.resolveCurrency(currencyId));
    }

    public static String currencyNamePlural() {
        return currencyNamePlural(null);
    }

    public static String currencyNamePlural(@Nullable CurrencyId currencyId) {
        return resolve(currencyId)
                .map(ResolvedCurrency::currencyNamePlural)
                .orElse("");
    }

    public static String formatSafe(double amount) {
        return formatSafe(BigDecimal.valueOf(amount), null);
    }

    public static String formatSafe(BigDecimal amount) {
        return formatSafe(amount, null);
    }

    public static String formatSafe(double amount, @Nullable CurrencyId currencyId) {
        return formatSafe(BigDecimal.valueOf(amount), currencyId);
    }

    public static String formatSafe(BigDecimal amount, @Nullable CurrencyId currencyId) {
        Optional<ResolvedCurrency> resolved = resolve(currencyId);
        if (resolved.isPresent()) {
            try {
                return resolved.get().format(amount);
            } catch (Exception ignored) {
            }
        }
        String fallback = new DecimalFormat("#.##").format(amount);
        return currencyId != null ? fallback + " (" + currencyId.asString() + ")" : fallback;
    }
}
