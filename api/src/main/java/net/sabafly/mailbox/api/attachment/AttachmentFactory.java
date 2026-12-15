package net.sabafly.mailbox.api.attachment;

import net.kyori.adventure.text.Component;
import org.jspecify.annotations.Nullable;

/**
 * Factory for creating {@link Attachment.Builder} instances for built-in
 * attachment types.
 */
public interface AttachmentFactory {

    Attachment.Builder<ItemContent> item(MailItem item);

    Attachment.Builder<CommandContent> command(String command);

    Attachment.Builder<MessageContent> message(Component message);

    Attachment.Builder<VaultValueContent> vaultValue(double value);

    /**
     * Creates a currency attachment builder targeting a specific namespaced
     * currency, or the default currency when {@code currency} is {@code null}.
     */
    default Attachment.Builder<VaultValueContent> vaultValue(double value, @Nullable CurrencyId currency) {
        return vaultValue(value);
    }
}
