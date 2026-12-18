package net.sabafly.mailbox.paper.mail;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentContent;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.CurrencyContent;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.paper.mail.attachments.CurrencyAttachment;
import net.sabafly.mailbox.api.extension.AttachmentHandler;
import net.sabafly.mailbox.api.paper.PaperMailItems;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * {@link IAttachment} adapter for platform-independent {@link Attachment}
 * instances decoded by third-party {@link AttachmentHandler} implementations.
 */
@NullMarked
public final class ApiAttachmentAdapter<C extends AttachmentContent<?>>
        implements IAttachment<ApiAttachmentAdapter<C>, C> {

    private final Attachment<C> delegate;
    private final AttachmentHandler handler;
    private final UUID id;
    private final String plainName;
    private final CompoundBinaryTag payload;
    private final ItemStack previewItem;
    private boolean opened;
    private @Nullable LocalDateTime receivedTime;
    private @Nullable Duration expireDuration;

    @SuppressWarnings("unchecked")
    public ApiAttachmentAdapter(
            Attachment<?> delegate,
            AttachmentHandler handler,
            UUID id,
            String plainName,
            boolean opened,
            CompoundBinaryTag payload,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        this.delegate = (Attachment<C>) delegate;
        this.handler = handler;
        this.id = id;
        this.plainName = plainName;
        this.opened = opened;
        this.payload = payload;
        this.previewItem = previewItem;
        this.receivedTime = receivedTime;
        this.expireDuration = expireDuration;
    }

    public static @Nullable MailItem safeToMailItem(@Nullable ItemStack previewItem) {
        if (previewItem == null) {
            return null;
        }
        try {
            return PaperMailItems.fromItemStack(previewItem);
        } catch (RuntimeException e) {
            return null;
        }
    }

    public static IAttachment<?, ?> adapt(
            Attachment<?> decoded,
            AttachmentHandler handler,
            UUID id,
            String name,
            boolean received,
            CompoundBinaryTag payload,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        if (decoded instanceof IAttachment<?, ?> internal) {
            return internal;
        }
        return new ApiAttachmentAdapter<>(
                decoded, handler, id, name, received, payload, previewItem, receivedTime, expireDuration);
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public AttachmentType getType() {
        return delegate.type();
    }

    @Override
    public Component getName() {
        return delegate.displayName();
    }

    @Override
    public String getPlainName() {
        return plainName;
    }

    @Override
    public ItemStack getPreviewItem() {
        return previewItem;
    }

    @Override
    public void apply(Player player) {
        if (!handler.claim(player.getUniqueId(), delegate)) {
            throw new IllegalStateException(
                    "Attachment handler declined claim for attachment '" + id
                            + "' of type '" + delegate.type() + "'");
        }
    }

    @Override
    public boolean checkRequirement(Player player) {
        return true;
    }

    @Override
    public boolean consumeRequirement(Player player) {
        return true;
    }

    @Override
    public boolean opened() {
        return opened;
    }

    @Override
    public void setOpened(boolean opened) {
        this.opened = opened;
    }

    @Override
    public @Nullable LocalDateTime getReceivedTime() {
        return receivedTime;
    }

    @Override
    public void setReceivedTime(LocalDateTime receivedTime) {
        this.receivedTime = receivedTime;
    }

    @Override
    public boolean isTemplate() {
        return receivedTime == null;
    }

    @Override
    public boolean isExpired() {
        return expireTime().map(t -> LocalDateTime.now().isAfter(t)).orElse(false);
    }

    @Override
    public @Nullable Duration expireDuration() {
        return expireDuration;
    }

    @Override
    public void setExpireDuration(@Nullable Duration expireDuration) {
        this.expireDuration = expireDuration;
    }

    @Override
    public C content() {
        return delegate.content();
    }

    @Override
    public Component format() {
        return delegate.format();
    }

    @Override
    public CompoundBinaryTag toNbt() {
        CompoundBinaryTag explicit = delegate.toNbt();
        return explicit.keySet().isEmpty() ? payload : explicit;
    }

    @Override
    public ApiAttachmentAdapter<C> create(boolean opened) {
        return new ApiAttachmentAdapter<>(
                delegate, handler, UUID.randomUUID(), plainName, opened, payload,
                previewItem.clone(), LocalDateTime.now(), expireDuration);
    }

    @Override
    public ApiAttachmentAdapter<C> createTemplateCopy() {
        return new ApiAttachmentAdapter<>(
                delegate, handler, UUID.randomUUID(), plainName, false, payload,
                previewItem.clone(), null, expireDuration);
    }

    @Override
    public ApiAttachmentAdapter<C> withCurrency(CurrencyId currencyId) {
        if (delegate.content() instanceof CurrencyContent currencyContent
                && !currencyId.equals(currencyContent.currency())) {
            CurrencyContent pinnedContent = new CurrencyContent(currencyContent.amount(), currencyId);
            CompoundBinaryTag pinnedPayload = CurrencyAttachment.encodeNbt(currencyContent.amount(), currencyId);
            Attachment<CurrencyContent> pinnedDelegate = new Attachment<>() {
                @Override
                public AttachmentType type() {
                    return delegate.type();
                }

                @Override
                public String name() {
                    return delegate.name();
                }

                @Override
                public Component displayName() {
                    return delegate.displayName();
                }

                @Override
                public CurrencyContent content() {
                    return pinnedContent;
                }

                @Override
                public @Nullable MailItem icon() {
                    return delegate.icon();
                }

                @Override
                public Component format() {
                    return delegate.format();
                }

                @Override
                public @Nullable Duration expireDuration() {
                    return delegate.expireDuration();
                }

                @Override
                public CompoundBinaryTag toNbt() {
                    return pinnedPayload;
                }
            };
            return new ApiAttachmentAdapter<>(
                    pinnedDelegate, handler, id, plainName, opened, pinnedPayload,
                    previewItem.clone(), receivedTime, expireDuration);
        }
        return this;
    }
}
