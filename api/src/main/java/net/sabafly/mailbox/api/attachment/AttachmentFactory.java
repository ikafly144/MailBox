package net.sabafly.mailbox.api.attachment;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.text.Component;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Factory for creating {@link Attachment.Builder} instances for built-in and
 * generic NBT-backed attachment types.
 */
public interface AttachmentFactory {

    Attachment.Builder<ItemContent> item(MailItem item);

    Attachment.Builder<CommandContent> command(String command);

    Attachment.Builder<MessageContent> message(Component message);

    /**
     * Creates a currency attachment builder targeting a specific namespaced
     * currency, or the default currency when {@code currency} is {@code null}.
     */
    Attachment.Builder<CurrencyContent> currency(BigDecimal amount, @Nullable CurrencyId currency);

    /**
     * Creates a currency attachment builder targeting the default currency.
     */
    default Attachment.Builder<CurrencyContent> currency(BigDecimal amount) {
        return currency(amount, null);
    }

    /**
     * Convenience overload accepting a {@code double} amount for the default currency.
     */
    default Attachment.Builder<CurrencyContent> currency(double amount) {
        return currency(BigDecimal.valueOf(amount), null);
    }

    /**
     * Convenience overload accepting a {@code double} amount for a specific namespaced currency.
     */
    default Attachment.Builder<CurrencyContent> currency(double amount, @Nullable CurrencyId currency) {
        return currency(BigDecimal.valueOf(amount), currency);
    }

    /**
     * Creates a generic NBT-backed attachment builder for {@code type} and
     * {@code payload}. If a module handler is registered for {@code type}, the
     * resulting attachment can be decoded and claimed normally; otherwise it is
     * preserved losslessly as an unknown attachment.
     */
    Attachment.Builder<NbtAttachmentContent> nbt(AttachmentType type, CompoundBinaryTag payload);

    /**
     * Convenience overload decoding GZIP-compressed NBT bytes into a
     * {@link CompoundBinaryTag}.
     */
    default Attachment.Builder<NbtAttachmentContent> nbt(AttachmentType type, byte[] gzipNbtBytes) {
        Objects.requireNonNull(gzipNbtBytes, "gzipNbtBytes");
        return nbt(type, AttachmentNbt.fromGzipBytes(gzipNbtBytes));
    }
}
