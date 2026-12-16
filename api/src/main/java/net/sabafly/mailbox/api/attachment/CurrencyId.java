package net.sabafly.mailbox.api.attachment;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Namespaced currency identifier in {@code namespace:currency} format
 * (for example {@code vault:default} or {@code coinsengine:gems}).
 * <p>
 * A single economy provider owns a {@code namespace} and may expose one or
 * more currencies within that namespace.
 */
public record CurrencyId(String namespace, String currency) {

    public static final Pattern NAMESPACE_PATTERN = Pattern.compile("[a-z0-9][a-z0-9_-]{0,63}");
    public static final Pattern CURRENCY_PATTERN = Pattern.compile("[a-z0-9][a-z0-9_./-]{0,63}");

    public CurrencyId {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(currency, "currency");
        namespace = namespace.trim().toLowerCase(Locale.ROOT);
        currency = currency.trim().toLowerCase(Locale.ROOT);
        if (!NAMESPACE_PATTERN.matcher(namespace).matches()) {
            throw new IllegalArgumentException(
                    "Invalid currency namespace '" + namespace + "': must match " + NAMESPACE_PATTERN.pattern());
        }
        if (!CURRENCY_PATTERN.matcher(currency).matches()) {
            throw new IllegalArgumentException(
                    "Invalid currency key '" + currency + "': must match " + CURRENCY_PATTERN.pattern());
        }
    }

    /**
     * Parses a {@code namespace:currency} string into a {@link CurrencyId}.
     *
     * @param raw raw identifier in {@code namespace:currency} format
     * @return parsed and normalized {@link CurrencyId}
     * @throws IllegalArgumentException if {@code raw} is not in valid
     *                                  {@code namespace:currency} format
     */
    public static CurrencyId parse(String raw) {
        Objects.requireNonNull(raw, "raw");
        String trimmed = raw.trim();
        int sep = trimmed.indexOf(':');
        if (sep <= 0 || sep != trimmed.lastIndexOf(':') || sep == trimmed.length() - 1) {
            throw new IllegalArgumentException(
                    "Invalid currency id '" + raw + "': expected 'namespace:currency'");
        }
        return new CurrencyId(trimmed.substring(0, sep), trimmed.substring(sep + 1));
    }

    /**
     * @return canonical {@code namespace:currency} string representation
     */
    public String asString() {
        return namespace + ":" + currency;
    }

    @Override
    public String toString() {
        return asString();
    }
}
