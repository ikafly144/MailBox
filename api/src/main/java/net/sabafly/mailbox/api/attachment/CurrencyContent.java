package net.sabafly.mailbox.api.attachment;

import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Currency payload deposited to the claiming player.
 * <p>
 * When {@code currency} is {@code null}, the payload targets the default
 * economy provider's default currency.
 */
public record CurrencyContent(BigDecimal amount, @Nullable CurrencyId currency) implements AttachmentContent<BigDecimal> {

    public CurrencyContent {
        Objects.requireNonNull(amount, "amount");
        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("currency amount must be positive: " + amount);
        }
    }

    public CurrencyContent(BigDecimal amount) {
        this(amount, null);
    }

    public CurrencyContent(double amount) {
        this(toPositiveBigDecimal(amount), null);
    }

    public CurrencyContent(double amount, @Nullable CurrencyId currency) {
        this(toPositiveBigDecimal(amount), currency);
    }

    @Override
    public BigDecimal value() {
        return amount;
    }

    private static BigDecimal toPositiveBigDecimal(double amount) {
        if (!Double.isFinite(amount) || amount <= 0) {
            throw new IllegalArgumentException("currency amount must be positive and finite: " + amount);
        }
        return BigDecimal.valueOf(amount);
    }
}
