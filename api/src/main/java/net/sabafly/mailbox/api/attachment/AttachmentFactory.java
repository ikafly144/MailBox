package net.sabafly.mailbox.api.attachment;

import net.kyori.adventure.text.Component;

/**
 * Factory for creating {@link Attachment.Builder} instances for built-in
 * attachment types.
 */
public interface AttachmentFactory {

    Attachment.Builder<ItemContent> item(MailItem item);

    Attachment.Builder<CommandContent> command(String command);

    Attachment.Builder<MessageContent> message(Component message);

    Attachment.Builder<VaultValueContent> vaultValue(double value);
}
