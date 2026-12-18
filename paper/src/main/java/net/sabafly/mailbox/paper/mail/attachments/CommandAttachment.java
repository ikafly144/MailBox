package net.sabafly.mailbox.paper.mail.attachments;

import net.kyori.adventure.nbt.BinaryTag;
import net.kyori.adventure.nbt.ByteArrayBinaryTag;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.nbt.StringBinaryTag;
import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.api.attachment.AttachmentNbt;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.CommandContent;
import org.bukkit.Bukkit;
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
import java.util.regex.Matcher;

@NullMarked
public class CommandAttachment extends BaseAttachment<CommandAttachment, CommandContent> {

    private final CommandContent command;
    private final @Nullable byte[] legacyFallbackBytes;

    public CommandAttachment(
            String name,
            boolean opened,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            String command) {
        super(name, AttachmentType.COMMAND, opened, previewItem, receivedTime, expireDuration);
        this.command = new CommandContent(command);
        this.legacyFallbackBytes = null;
    }

    public CommandAttachment(
            UUID id,
            String name,
            boolean received,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            String command) {
        this(id, name, received, previewItem, receivedTime, expireDuration, command, null);
    }

    private CommandAttachment(
            UUID id,
            String name,
            boolean received,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            String command,
            @Nullable byte[] legacyFallbackBytes) {
        super(id, name, AttachmentType.COMMAND, received, previewItem, receivedTime, expireDuration);
        this.command = new CommandContent(command);
        this.legacyFallbackBytes = legacyFallbackBytes == null ? null : legacyFallbackBytes.clone();
    }

    @Override
    public void apply(Player player) {
        ThreadUtils.runSync(() -> executeCommand(player));
    }

    private void executeCommand(Player player) {
        String command = content().value();
        Matcher matcher = CommandContent.PLAYER_PLACEHOLDER_PATTERN.matcher(command);
        if (matcher.find()) {
            command = matcher.replaceAll(player.getName());
        }
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "execute as " + player.getName() + " run " + command);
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
            throw new IllegalArgumentException("Invalid UTF-8 bytes in CommandAttachment NBT", e);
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

    public static CompoundBinaryTag encodeNbt(String cmd) {
        CompoundBinaryTag.Builder builder = CompoundBinaryTag.builder();
        if (modifiedUtf8Length(cmd) <= MAX_NBT_MODIFIED_UTF8_BYTES) {
            builder.putString("command", cmd);
        } else {
            builder.putByteArray("command", cmd.getBytes(StandardCharsets.UTF_8));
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

    public static CommandAttachment deserializeNbt(
            UUID id,
            String name,
            boolean received,
            CompoundBinaryTag payload,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        BinaryTag tag = payload.get("command");
        String cmd;
        if (tag instanceof StringBinaryTag str) {
            cmd = str.value();
        } else if (tag instanceof ByteArrayBinaryTag bytes) {
            cmd = decodeStrictUtf8(bytes.value());
        } else {
            throw new IllegalArgumentException(
                    "Missing or unsupported 'command' tag in CommandAttachment NBT: " + tag);
        }
        return new CommandAttachment(id, name, received, previewItem, receivedTime, expireDuration, cmd);
    }

    public static CommandAttachment deserialize(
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
        return new CommandAttachment(id, name, received, previewItem, receivedTime, expireDuration,
                new String(data, StandardCharsets.UTF_8), data);
    }

    @Override
    public CommandAttachment create(boolean opened) {
        return new CommandAttachment(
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
    public CommandAttachment createTemplateCopy() {
        return new CommandAttachment(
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

    private static Component format(CommandContent content) {
        return Component.text("COMMAND[")
                .append(Component.text(content.value()))
                .append(Component.text("]"));
    }

    @Override
    public CommandContent content() {
        return command;
    }

    @SuppressWarnings("UnstableApiUsage")
    public static final class Builder extends BaseBuilder<CommandContent> {

        private final CommandContent content;

        public static Builder of(String command) {
            return new Builder("COMMAND", ItemType.COMMAND_BLOCK.createItemStack(), null, new CommandContent(command));
        }

        private Builder(String name, ItemStack icon, @Nullable Duration expireDuration, CommandContent content) {
            super(name, icon, expireDuration);
            this.content = content;
        }

        @Override
        public Attachment<CommandContent> build() {
            return new CommandAttachment(name, false, icon.clone(), null, expireDuration, content.value());
        }
    }
}
