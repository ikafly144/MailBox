package net.sabafly.mailBox.mail.attachments;

import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentFactory;
import net.sabafly.mailbox.api.attachment.CommandContent;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import net.sabafly.mailbox.api.attachment.ItemContent;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.api.attachment.MessageContent;
import java.math.BigDecimal;
import net.sabafly.mailbox.api.attachment.CurrencyContent;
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
    public Attachment.Builder<CurrencyContent> currency(BigDecimal amount, @Nullable CurrencyId currency) {
        return CurrencyAttachment.Builder.of(amount, currency);
    }
}
