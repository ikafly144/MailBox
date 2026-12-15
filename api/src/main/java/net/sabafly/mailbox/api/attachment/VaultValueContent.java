package net.sabafly.mailbox.api.attachment;

import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * Currency payload deposited to the claiming player.
 * <p>
 * When {@code currency} is {@code null}, the payload targets the default
 * economy provider's default currency (preserving backward compatibility with
 * legacy Vault-only attachments).
 */
public record VaultValueContent(Double value, @Nullable CurrencyId currency) implements AttachmentContent<Double> {

    public VaultValueContent {
        Objects.requireNonNull(value, "value");
        if (!Double.isFinite(value) || value <= 0) {
            throw new IllegalArgumentException("vault value must be positive and finite: " + value);
        }
    }

    public VaultValueContent(Double value) {
        this(value, null);
    }

    public VaultValueContent(double value) {
        this(Double.valueOf(value), null);
    }

    public VaultValueContent(double value, @Nullable CurrencyId currency) {
        this(Double.valueOf(value), currency);
    }

    public double amount() {
        return value;
    }
}
