package net.sabafly.mailBox.mail.attachments;

import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentFactory;
import net.sabafly.mailbox.api.attachment.CommandContent;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import net.sabafly.mailbox.api.attachment.ItemContent;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.api.attachment.MessageContent;
import net.sabafly.mailbox.api.attachment.VaultValueContent;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public class AttachmentFactoryImpl implements AttachmentFactory {

    @Override
    public Attachment.Builder<ItemContent> item(MailItem item) {
        return ItemAttachment.Builder.of(item);
    }

    @Override
    public Attachment.Builder<CommandContent> command(String command) {
        return CommandAttachment.Builder.of(command);
    }

    @Override
    public Attachment.Builder<MessageContent> message(Component message) {
        return MessageAttachment.Builder.of(message);
    }

    @Override
    public Attachment.Builder<VaultValueContent> vaultValue(double value) {
        return VaultValueAttachment.Builder.of(value);
    }

    @Override
    public Attachment.Builder<VaultValueContent> vaultValue(double value, @Nullable CurrencyId currency) {
        return VaultValueAttachment.Builder.of(value, currency);
    }
}
