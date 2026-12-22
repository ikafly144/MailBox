package net.sabafly.mailbox.common.mail.attachments;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentContent;
import net.sabafly.mailbox.api.attachment.AttachmentIcon;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.CurrencyContent;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.api.extension.AttachmentHandler;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

/**
 * Platform-independent {@link CommonAttachment} adapter for third-party
 * {@link Attachment} instances decoded by an {@link AttachmentHandler}.
 */
@NullMarked
public final class CommonApiAttachmentAdapter<C extends AttachmentContent<?>>
        implements CommonAttachment<C> {

    private final Attachment<C> delegate;
    private final AttachmentHandler handler;
    private final UUID id;
    private final String plainName;
    private final CompoundBinaryTag payload;
    private final byte @Nullable [] legacyFallbackBytes;
    private final AttachmentIcon icon;
    private boolean opened;
    private @Nullable LocalDateTime receivedTime;
    private @Nullable Duration expireDuration;

    public CommonApiAttachmentAdapter(
            Attachment<?> delegate,
            AttachmentHandler handler,
            UUID id,
            String plainName,
            boolean opened,
            CompoundBinaryTag payload,
            AttachmentIcon icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        this(delegate, handler, id, plainName, opened, payload, null, icon, receivedTime, expireDuration);
    }

    @SuppressWarnings("unchecked")
    public CommonApiAttachmentAdapter(
            Attachment<?> delegate,
            AttachmentHandler handler,
            UUID id,
            String plainName,
            boolean opened,
            CompoundBinaryTag payload,
            byte @Nullable [] legacyFallbackBytes,
            AttachmentIcon icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        this.delegate = (Attachment<C>) Objects.requireNonNull(delegate, "delegate");
        this.handler = Objects.requireNonNull(handler, "handler");
        this.id = Objects.requireNonNull(id, "id");
        this.plainName = Objects.requireNonNull(plainName, "plainName");
        this.opened = opened;
        this.payload = Objects.requireNonNull(payload, "payload");
        this.legacyFallbackBytes = legacyFallbackBytes == null ? null : legacyFallbackBytes.clone();
        this.icon = Objects.requireNonNull(icon, "icon");
        this.receivedTime = receivedTime;
        this.expireDuration = expireDuration;
    }

    public static CommonAttachment<?> adapt(
            Attachment<?> decoded,
            AttachmentHandler handler,
            UUID id,
            String name,
            boolean received,
            CompoundBinaryTag payload,
            AttachmentIcon icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        return adaptLegacy(decoded, handler, id, name, received, payload, null, icon, receivedTime, expireDuration);
    }

    public static CommonAttachment<?> adaptLegacy(
            Attachment<?> decoded,
            AttachmentHandler handler,
            UUID id,
            String name,
            boolean received,
            CompoundBinaryTag payload,
            byte @Nullable [] legacyFallbackBytes,
            AttachmentIcon icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        if (decoded instanceof CommonAttachment<?> common) {
            return common;
        }
        return new CommonApiAttachmentAdapter<>(
                decoded, handler, id, name, received, payload, legacyFallbackBytes, icon, receivedTime, expireDuration);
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
    public AttachmentIcon attachmentIcon() {
        return icon;
    }

    @Override
    public @Nullable MailItem icon() {
        return icon.toMailItem();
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
    public byte[] serialize() {
        CompoundBinaryTag tag = toNbt();
        if (tag.keySet().isEmpty() && legacyFallbackBytes != null) {
            return legacyFallbackBytes.clone();
        }
        return CommonAttachment.super.serialize();
    }

    @Override
    public boolean checkRequirement(UUID playerId) {
        return true;
    }

    @Override
    public boolean consumeRequirement(UUID playerId) {
        return true;
    }

    @Override
    public void apply(UUID playerId) {
        if (!handler.claim(playerId, delegate)) {
            throw new IllegalStateException(
                    "Attachment handler declined claim for attachment '" + id
                            + "' of type '" + delegate.type() + "'");
        }
    }

    @Override
    public CommonApiAttachmentAdapter<C> create(boolean opened) {
        return new CommonApiAttachmentAdapter<>(
                delegate, handler, UUID.randomUUID(), plainName, opened, payload, legacyFallbackBytes,
                icon, LocalDateTime.now(), expireDuration);
    }

    @Override
    public CommonApiAttachmentAdapter<C> createTemplateCopy() {
        return new CommonApiAttachmentAdapter<>(
                delegate, handler, UUID.randomUUID(), plainName, false, payload, legacyFallbackBytes,
                icon, null, expireDuration);
    }

    @Override
    public CommonApiAttachmentAdapter<C> withCurrency(CurrencyId currencyId) {
        Objects.requireNonNull(currencyId, "currencyId");
        if (delegate.content() instanceof CurrencyContent currencyContent
                && !currencyId.equals(currencyContent.currency())) {
            CurrencyContent pinnedContent = new CurrencyContent(currencyContent.amount(), currencyId);
            CompoundBinaryTag existingNbt = toNbt();
            CompoundBinaryTag.Builder nbtBuilder = CompoundBinaryTag.builder().put(existingNbt);
            if (!existingNbt.keySet().contains(CommonCurrencyAttachment.NBT_KEY_AMOUNT)) {
                nbtBuilder.putString(CommonCurrencyAttachment.NBT_KEY_AMOUNT, currencyContent.amount().toPlainString());
            }
            CompoundBinaryTag pinnedPayload = nbtBuilder
                    .putString(CommonCurrencyAttachment.NBT_KEY_CURRENCY, currencyId.asString())
                    .build();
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
            return new CommonApiAttachmentAdapter<>(
                    pinnedDelegate, handler, id, plainName, opened, pinnedPayload, legacyFallbackBytes,
                    icon, receivedTime, expireDuration);
        }
        return this;
    }
}
