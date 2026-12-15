package net.sabafly.mailbox.api.attachment;


import java.util.Objects;

/**
 * Vault currency payload deposited to the claiming player.
 */
public record VaultValueContent(Double value) implements AttachmentContent<Double> {

    public VaultValueContent {
        Objects.requireNonNull(value, "value");
        if (!Double.isFinite(value) || value <= 0) {
            throw new IllegalArgumentException("vault value must be positive and finite: " + value);
        }
    }

    public VaultValueContent(double value) {
        this(Double.valueOf(value));
    }

    public double amount() {
        return value;
    }
}
