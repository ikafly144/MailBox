package net.sabafly.mailbox.common.mail.attachments;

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
import java.util.Objects;
import java.util.function.Function;

/**
 * Platform-independent {@link AttachmentFactory} implementation supporting
 * {@code command}, {@code message}, {@code currency}, and arbitrary {@code nbt}
 * attachments natively in {@code mailbox-common}, with a pluggable builder for
 * platform-specific {@code item} attachments.
 */
@NullMarked
public class CommonAttachmentFactory implements AttachmentFactory {

    private final Function<MailItem, Attachment.Builder<ItemContent>> itemBuilderFactory;

    public CommonAttachmentFactory() {
        this(item -> {
            throw new UnsupportedOperationException(
                    "Item attachments require a platform-specific item builder (item=" + item.itemId().orElse(null) + ")");
        });
    }

    public CommonAttachmentFactory(Function<MailItem, Attachment.Builder<ItemContent>> itemBuilderFactory) {
        this.itemBuilderFactory = Objects.requireNonNull(itemBuilderFactory, "itemBuilderFactory");
    }

    @Override
    public Attachment.Builder<ItemContent> item(MailItem item) {
        return itemBuilderFactory.apply(Objects.requireNonNull(item, "item"));
    }

    @Override
    public Attachment.Builder<CommandContent> command(String command) {
        return CommonCommandAttachment.Builder.of(command);
    }

    @Override
    public Attachment.Builder<MessageContent> message(Component message) {
        return CommonMessageAttachment.Builder.of(message);
    }

    @Override
    public Attachment.Builder<CurrencyContent> currency(BigDecimal amount, @Nullable CurrencyId currency) {
        return CommonCurrencyAttachment.Builder.of(amount, currency);
    }

    @Override
    public Attachment.Builder<NbtAttachmentContent> nbt(AttachmentType type, CompoundBinaryTag payload) {
        return CommonUnknownAttachment.Builder.of(type, payload);
    }
}
