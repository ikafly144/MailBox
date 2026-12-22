package net.sabafly.mailbox.common.mail.attachments;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.BinaryTag;
import net.kyori.adventure.nbt.ByteArrayBinaryTag;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.nbt.StringBinaryTag;
import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentIcon;
import net.sabafly.mailbox.api.attachment.AttachmentNbt;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.MessageContent;
import net.sabafly.mailbox.common.MailBox;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;

/**
 * Platform-independent message attachment delivering a formatted notice to a player via
 * {@link net.sabafly.mailbox.common.service.PlayerRuntime#showNotice(UUID, Component, Component)}.
 */
@NullMarked
public class CommonMessageAttachment extends BaseCommonAttachment<CommonMessageAttachment, MessageContent> {

    public static final AttachmentIcon DEFAULT_ICON = AttachmentIcon.of(Key.key("minecraft:book"));
    private static final int MAX_NBT_MODIFIED_UTF8_BYTES = 65_535;

    private final MessageContent message;
    private final @Nullable byte[] legacyFallbackBytes;

    public CommonMessageAttachment(
            String name,
            boolean received,
            AttachmentIcon icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            Component message) {
        this(UUID.randomUUID(), name, received, icon, receivedTime, expireDuration, message, null);
    }

    public CommonMessageAttachment(
            UUID id,
            String name,
            boolean received,
            AttachmentIcon icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            Component message) {
        this(id, name, received, icon, receivedTime, expireDuration, message, null);
    }

    private CommonMessageAttachment(
            UUID id,
            String name,
            boolean received,
            AttachmentIcon icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            Component message,
            @Nullable byte[] legacyFallbackBytes) {
        super(id, name, AttachmentType.MESSAGE, received, icon, receivedTime, expireDuration);
        this.message = new MessageContent(Objects.requireNonNull(message, "message"));
        this.legacyFallbackBytes = legacyFallbackBytes == null ? null : legacyFallbackBytes.clone();
    }

    @Override
    public void apply(UUID playerId) {
        MailBox core = MailBox.tryInstance()
                .orElseThrow(() -> new IllegalStateException("MailBox core is not initialized"));
        if (!core.playerRuntime().showNotice(playerId, getName(), message.value())) {
            throw new IllegalStateException(
                    "Unable to display message attachment '" + getId() + "' to player " + playerId);
        }
    }

    @Override
    public boolean canOpen() {
        return !isExpired();
    }

    @Override
    public boolean checkRequirement(UUID playerId) {
        return true;
    }

    @Override
    public boolean consumeRequirement(UUID playerId) {
        return true;
    }

    private static String decodeStrictUtf8(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new IllegalArgumentException("Invalid UTF-8 bytes in MessageAttachment NBT", e);
        }
    }

    private static int modifiedUtf8Length(String value) {
        int len = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= 0x0001 && c <= 0x007F) {
                len += 1;
            } else if (c <= 0x07FF) {
                len += 2;
            } else {
                len += 3;
            }
        }
        return len;
    }

    public static CompoundBinaryTag encodeNbt(Component component) {
        String serialized = miniMessage().serialize(component);
        CompoundBinaryTag.Builder builder = CompoundBinaryTag.builder();
        if (modifiedUtf8Length(serialized) <= MAX_NBT_MODIFIED_UTF8_BYTES) {
            builder.putString("message", serialized);
        } else {
            builder.putByteArray("message", serialized.getBytes(StandardCharsets.UTF_8));
        }
        return builder.build();
    }

    @Override
    public CompoundBinaryTag toNbt() {
        return encodeNbt(content().value());
    }

    @Override
    public byte[] serialize() {
        try {
            return AttachmentNbt.toGzipBytes(toNbt());
        } catch (IllegalArgumentException e) {
            if (legacyFallbackBytes != null) {
                return legacyFallbackBytes.clone();
            }
            throw e;
        }
    }

    public static CommonMessageAttachment deserializeNbt(
            UUID id,
            String name,
            boolean received,
            CompoundBinaryTag payload,
            AttachmentIcon icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        BinaryTag tag = payload.get("message");
        String serialized;
        if (tag instanceof StringBinaryTag str) {
            serialized = str.value();
        } else if (tag instanceof ByteArrayBinaryTag bytes) {
            serialized = decodeStrictUtf8(bytes.value());
        } else {
            throw new IllegalArgumentException(
                    "Missing or unsupported 'message' tag in MessageAttachment NBT: " + tag);
        }
        return new CommonMessageAttachment(
                id, name, received, icon, receivedTime, expireDuration, miniMessage().deserialize(serialized));
    }

    public static CommonMessageAttachment deserialize(
            UUID id,
            String name,
            boolean received,
            byte[] data,
            AttachmentIcon icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        if (AttachmentNbt.looksLikeGzip(data)) {
            return deserializeNbt(id, name, received, AttachmentNbt.fromGzipBytes(data),
                    icon, receivedTime, expireDuration);
        }
        return new CommonMessageAttachment(
                id, name, received, icon, receivedTime, expireDuration,
                miniMessage().deserialize(new String(data, StandardCharsets.UTF_8)), data);
    }

    @Override
    public CommonMessageAttachment create(boolean opened) {
        return new CommonMessageAttachment(
                UUID.randomUUID(),
                getPlainName(),
                opened,
                attachmentIcon(),
                LocalDateTime.now(),
                expireDuration(),
                content().value(),
                legacyFallbackBytes);
    }

    @Override
    public CommonMessageAttachment createTemplateCopy() {
        return new CommonMessageAttachment(
                UUID.randomUUID(),
                getPlainName(),
                false,
                attachmentIcon(),
                null,
                expireDuration(),
                content().value(),
                legacyFallbackBytes);
    }

    @Override
    public MessageContent content() {
        return message;
    }

    @Override
    public Component format() {
        return getName();
    }

    public static final class Builder extends BaseBuilder<MessageContent> {

        private final Component message;

        private Builder(Component message) {
            super(
                    "MESSAGE",
                    DEFAULT_ICON,
                    defaultExpiration(null));
            this.message = Objects.requireNonNull(message, "message");
        }

        public static Builder of(Component message) {
            return new Builder(message);
        }

        @Override
        public Attachment<MessageContent> build() {
            return new CommonMessageAttachment(name, false, icon, null, expireDuration, message);
        }
    }
}
