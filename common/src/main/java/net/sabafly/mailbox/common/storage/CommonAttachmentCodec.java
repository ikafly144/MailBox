package net.sabafly.mailbox.common.storage;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentIcon;
import net.sabafly.mailbox.api.attachment.AttachmentNbt;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.CommandContent;
import net.sabafly.mailbox.api.attachment.CurrencyContent;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.api.attachment.MessageContent;
import net.sabafly.mailbox.api.extension.AttachmentHandler;
import net.sabafly.mailbox.api.storage.StoredAttachment;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import net.sabafly.mailbox.common.mail.attachments.CommonApiAttachmentAdapter;
import net.sabafly.mailbox.common.mail.attachments.CommonCommandAttachment;
import net.sabafly.mailbox.common.mail.attachments.CommonCurrencyAttachment;
import net.sabafly.mailbox.common.mail.attachments.CommonMessageAttachment;
import net.sabafly.mailbox.common.mail.attachments.CommonUnknownAttachment;
import net.sabafly.mailbox.common.module.extension.ModuleExtensions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Platform-independent {@link AttachmentCodec} backed by {@link ModuleExtensions},
 * {@link AttachmentNbt}, {@link AttachmentIcon}, and the built-in common attachment
 * implementations ({@code message}, {@code command}, {@code currency}, {@code unknown}).
 */
@NullMarked
public final class CommonAttachmentCodec implements AttachmentCodec {

    private final ModuleExtensions extensions;
    private final Supplier<byte[]> fallbackPreviewBytes;

    public CommonAttachmentCodec(ModuleExtensions extensions, Supplier<byte[]> fallbackPreviewBytes) {
        this.extensions = Objects.requireNonNull(extensions, "extensions");
        this.fallbackPreviewBytes = Objects.requireNonNull(fallbackPreviewBytes, "fallbackPreviewBytes");
    }

    @Override
    public StoredAttachment toStoredAttachment(CommonAttachment<?> attachment) {
        Objects.requireNonNull(attachment, "attachment");
        byte[] previewBytes = attachment.serializePreviewBytes();
        if (previewBytes == null) {
            previewBytes = attachment.attachmentIcon() instanceof AttachmentIcon.Default
                    ? new byte[0]
                    : fallbackPreviewBytes.get();
        }
        byte[] dataBytes = attachment.serialize();
        return StoredAttachment.fromRawBytes(
                attachment.getId(),
                attachment.getType(),
                attachment.getPlainName(),
                previewBytes,
                dataBytes,
                attachment.opened(),
                attachment.getReceivedTime(),
                attachment.expireDuration());
    }

    @Override
    public CommonAttachment<?> fromStoredAttachment(StoredAttachment stored) {
        Objects.requireNonNull(stored, "stored");
        AttachmentIcon icon = decodePreviewIcon(stored.previewItemBytes());
        byte[] data = stored.toBlobBytes();
        return deserialize(
                stored.type(),
                stored.id(),
                stored.displayName(),
                stored.received(),
                data,
                icon,
                stored.receiveTime(),
                stored.expireDuration());
    }

    public CommonAttachment<?> deserialize(
            AttachmentType type,
            UUID id,
            String name,
            boolean received,
            byte[] data,
            AttachmentIcon icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        Optional<AttachmentHandler> handlerOpt = extensions.attachmentHandler(type);
        if (handlerOpt.isEmpty()) {
            return CommonUnknownAttachment.fromRawBytes(
                    id, name, type, received, data, icon, receivedTime, expireDuration);
        }
        AttachmentHandler handler = handlerOpt.get();
        try {
            boolean isLegacyEightByteCurrency = type.equals(AttachmentType.CURRENCY)
                    && data.length == CommonCurrencyAttachment.LEGACY_BINARY_LENGTH;
            if (!isLegacyEightByteCurrency && AttachmentNbt.looksLikeGzip(data)) {
                @Nullable CompoundBinaryTag payload = null;
                try {
                    payload = AttachmentNbt.fromGzipBytes(data);
                } catch (IllegalArgumentException ignored) {
                    // Not valid GZIP NBT (e.g., legacy binary colliding with GZIP magic); try legacy path below.
                }
                if (payload != null) {
                    Attachment<?> decoded = handler.deserializeNbt(
                            id, name, received, payload, icon.toMailItem(), receivedTime, expireDuration);
                    return CommonApiAttachmentAdapter.adapt(
                            decoded, handler, id, name, received, payload, icon, receivedTime, expireDuration);
                }
            }
            // Legacy non-GZIP path: delegate to registered handler first
            try {
                @Nullable Attachment<?> legacyDecoded = handler.deserializeLegacy(
                        id, name, received, data, icon.toMailItem(), receivedTime, expireDuration);
                if (legacyDecoded != null) {
                    CompoundBinaryTag payload = resolvePayload(legacyDecoded);
                    return CommonApiAttachmentAdapter.adaptLegacy(
                            legacyDecoded, handler, id, name, received, payload, data, icon, receivedTime, expireDuration);
                }
            } catch (RuntimeException ignored) {
                // Fall through to built-in legacy decoders below if applicable
            }
            // Legacy non-GZIP fallback for built-in types
            if (type.equals(AttachmentType.MESSAGE)) {
                return CommonMessageAttachment.deserialize(
                        id, name, received, data, icon, receivedTime, expireDuration);
            }
            if (type.equals(AttachmentType.COMMAND)) {
                return CommonCommandAttachment.deserialize(
                        id, name, received, data, icon, receivedTime, expireDuration);
            }
            if (type.equals(AttachmentType.CURRENCY)) {
                return CommonCurrencyAttachment.deserialize(
                        id, name, received, data, icon, receivedTime, expireDuration);
            }
        } catch (RuntimeException ignored) {
            // Fall through to lossless UnknownAttachment
        }
        return CommonUnknownAttachment.fromRawBytes(
                id, name, type, received, data, icon, receivedTime, expireDuration);
    }

    @Override
    public CommonAttachment<?> fromApi(Attachment<?> attachment) {
        return convertApi(attachment, false);
    }

    @Override
    public CommonAttachment<?> templateFromApi(Attachment<?> attachment) {
        return convertApi(attachment, true);
    }

    private CommonAttachment<?> convertApi(Attachment<?> attachment, boolean template) {
        Objects.requireNonNull(attachment, "attachment");
        if (attachment instanceof CommonUnknownAttachment unknown) {
            Optional<AttachmentHandler> handlerOpt = extensions.attachmentHandler(unknown.getType());
            if (handlerOpt.isPresent() && unknown.isNbtBacked()) {
                AttachmentHandler handler = handlerOpt.get();
                try {
                    LocalDateTime receivedTime = template ? null : LocalDateTime.now();
                    UUID attachmentId = UUID.randomUUID();
                    Attachment<?> decoded = handler.deserializeNbt(
                            attachmentId,
                            unknown.getPlainName(),
                            false,
                            unknown.toNbt(),
                            unknown.icon(),
                            receivedTime,
                            unknown.expireDuration());
                    return CommonApiAttachmentAdapter.adapt(
                            decoded, handler, attachmentId, unknown.getPlainName(), false,
                            unknown.toNbt(), unknown.attachmentIcon(), receivedTime, unknown.expireDuration());
                } catch (RuntimeException ignored) {
                    // Keep as CommonUnknownAttachment
                }
            }
            return template ? unknown.createTemplateCopy() : unknown.create();
        }
        if (attachment instanceof CommonAttachment<?> common) {
            return template ? common.createTemplateCopy() : common.create();
        }

        AttachmentIcon icon = AttachmentIcon.fromNullable(attachment.icon());
        LocalDateTime receivedTime = template ? null : LocalDateTime.now();
        CompoundBinaryTag payload = resolvePayload(attachment);
        Optional<AttachmentHandler> handlerOpt = extensions.attachmentHandler(attachment.type());
        if (handlerOpt.isPresent()) {
            AttachmentHandler handler = handlerOpt.get();
            try {
                UUID attachmentId = UUID.randomUUID();
                Attachment<?> decoded = handler.deserializeNbt(
                        attachmentId,
                        attachment.name(),
                        false,
                        payload,
                        icon.toMailItem(),
                        receivedTime,
                        attachment.expireDuration());
                return CommonApiAttachmentAdapter.adapt(
                        decoded, handler, attachmentId, attachment.name(), false,
                        payload, icon, receivedTime, attachment.expireDuration());
            } catch (RuntimeException ignored) {
                // Fall through to CommonUnknownAttachment
            }
        }
        return CommonUnknownAttachment.fromNbt(
                UUID.randomUUID(),
                attachment.name(),
                attachment.type(),
                false,
                payload,
                icon,
                receivedTime,
                attachment.expireDuration());
    }

    private static CompoundBinaryTag resolvePayload(Attachment<?> attachment) {
        CompoundBinaryTag explicit = attachment.toNbt();
        if (!explicit.keySet().isEmpty()) {
            return explicit;
        }
        return switch (attachment.content()) {
            case MessageContent msg -> CommonMessageAttachment.encodeNbt(msg.value());
            case CommandContent cmd -> CommonCommandAttachment.encodeNbt(cmd.value());
            case CurrencyContent cur -> CommonCurrencyAttachment.encodeNbt(cur.amount(), cur.currency());
            default -> explicit;
        };
    }

    private static AttachmentIcon decodePreviewIcon(@Nullable byte[] previewBytes) {
        if (previewBytes == null || previewBytes.length == 0) {
            return AttachmentIcon.defaultIcon();
        }
        try {
            return AttachmentIcon.of(MailItem.fromGzipBytes(previewBytes));
        } catch (IllegalArgumentException ignored) {
            return AttachmentIcon.defaultIcon();
        }
    }
}
