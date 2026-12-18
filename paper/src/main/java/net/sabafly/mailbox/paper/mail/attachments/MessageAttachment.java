package net.sabafly.mailbox.paper.mail.attachments;

import net.kyori.adventure.nbt.BinaryTag;
import net.kyori.adventure.nbt.ByteArrayBinaryTag;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.nbt.StringBinaryTag;
import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.api.attachment.AttachmentNbt;
import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.MessageContent;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;

@NullMarked
public class MessageAttachment extends BaseAttachment<MessageAttachment, MessageContent> {

    private final MessageContent message;
    private final @Nullable byte[] legacyFallbackBytes;

    public MessageAttachment(
            String name,
            boolean received,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            Component message) {
        super(name, AttachmentType.MESSAGE, received, previewItem, receivedTime, expireDuration);
        this.message = new MessageContent(message);
        this.legacyFallbackBytes = null;
    }

    public MessageAttachment(
            UUID id,
            String name,
            boolean received,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            Component message) {
        this(id, name, received, previewItem, receivedTime, expireDuration, message, null);
    }

    private MessageAttachment(
            UUID id,
            String name,
            boolean received,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            Component message,
            @Nullable byte[] legacyFallbackBytes) {
        super(id, name, AttachmentType.MESSAGE, received, previewItem, receivedTime, expireDuration);
        this.message = new MessageContent(message);
        this.legacyFallbackBytes = legacyFallbackBytes == null ? null : legacyFallbackBytes.clone();
    }

    @Override
    public void apply(Player player) {
        ThreadUtils.runSync(player, () -> MailBoxPaper.uiManager().openNotice(player, getName(), message.value()));
    }

    @Override
    public boolean checkRequirement(Player player) {
        return true;
    }

    @Override
    public boolean consumeRequirement(Player player) {
        return true;
    }

    private static final int MAX_NBT_MODIFIED_UTF8_BYTES = 65_535;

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

    public static CompoundBinaryTag encodeNbt(Component value) {
        String serialized = miniMessage().serialize(value);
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

    public static MessageAttachment deserializeNbt(
            UUID id,
            String name,
            boolean received,
            CompoundBinaryTag payload,
            ItemStack previewItem,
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
        return new MessageAttachment(
                id,
                name,
                received,
                previewItem,
                receivedTime,
                expireDuration,
                miniMessage().deserialize(serialized));
    }

    public static MessageAttachment deserialize(
            UUID id,
            String name,
            boolean received,
            byte[] data,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        if (AttachmentNbt.looksLikeGzip(data)) {
            return deserializeNbt(id, name, received, AttachmentNbt.fromGzipBytes(data),
                    previewItem, receivedTime, expireDuration);
        }
        return new MessageAttachment(
                id,
                name,
                received,
                previewItem,
                receivedTime,
                expireDuration,
                miniMessage().deserialize(new String(data, StandardCharsets.UTF_8)),
                data);
    }

    @Override
    public MessageAttachment create(boolean opened) {
        return new MessageAttachment(
                UUID.randomUUID(),
                getPlainName(),
                opened,
                getPreviewItem().clone(),
                LocalDateTime.now(),
                defaultExpiration(expireDuration()),
                content().value(),
                legacyFallbackBytes);
    }

    @Override
    public MessageAttachment createTemplateCopy() {
        return new MessageAttachment(
                UUID.randomUUID(),
                getPlainName(),
                false,
                getPreviewItem().clone(),
                null,
                expireDuration(),
                content().value(),
                legacyFallbackBytes);
    }

    @Override
    public Component format() {
        return format(content())
                .append(Component.text(": "))
                .append(getName());
    }

    private static Component format(MessageContent content) {
        return Component.text("MESSAGE[")
                .append(content.value())
                .append(Component.text("]"));
    }

    @Override
    public MessageContent content() {
        return message;
    }

    @Override
    public boolean canOpen() {
        return !isExpired();
    }

    @SuppressWarnings("UnstableApiUsage")
    public static final class Builder extends BaseBuilder<MessageContent> {

        private final MessageContent content;

        public static Builder of(Component message) {
            return new Builder("MESSAGE", ItemType.BOOK.createItemStack(), null, new MessageContent(message));
        }

        private Builder(String name, ItemStack icon, @Nullable Duration expireDuration, MessageContent content) {
            super(name, icon, expireDuration);
            this.content = content;
        }

        @Override
        public Attachment<MessageContent> build() {
            return new MessageAttachment(name, false, icon.clone(), null, expireDuration, content.value());
        }
    }
}
