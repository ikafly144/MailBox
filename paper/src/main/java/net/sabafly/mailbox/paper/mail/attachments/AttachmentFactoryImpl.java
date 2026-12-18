package net.sabafly.mailbox.paper.mail.attachments;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentFactory;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.CommandContent;
import net.sabafly.mailbox.api.attachment.CurrencyContent;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import net.sabafly.mailbox.api.attachment.ItemContent;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.api.attachment.MessageContent;
import net.sabafly.mailbox.api.attachment.NbtAttachmentContent;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;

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

    @Override
    public Attachment.Builder<NbtAttachmentContent> nbt(AttachmentType type, CompoundBinaryTag payload) {
        return UnknownAttachment.Builder.of(type, payload);
    }
}
