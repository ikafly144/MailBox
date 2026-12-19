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
import net.sabafly.mailbox.api.attachment.CommandContent;
import net.sabafly.mailbox.common.MailBox;
import net.sabafly.mailbox.common.service.PlayerRuntime;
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
import java.util.regex.Matcher;

/**
 * Platform-independent command attachment executing a console command in the
 * claiming player's context via {@link PlayerRuntime#dispatchConsoleCommand(String)}.
 */
@NullMarked
public class CommonCommandAttachment extends BaseCommonAttachment<CommonCommandAttachment, CommandContent> {

    public static final AttachmentIcon DEFAULT_ICON = AttachmentIcon.of(Key.key("minecraft:command_block"));
    private static final int MAX_NBT_MODIFIED_UTF8_BYTES = 65_535;

    private final CommandContent command;
    private final @Nullable byte[] legacyFallbackBytes;

    public CommonCommandAttachment(
            String name,
            boolean received,
            AttachmentIcon icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            String command) {
        this(UUID.randomUUID(), name, received, icon, receivedTime, expireDuration, command, null);
    }

    public CommonCommandAttachment(
            UUID id,
            String name,
            boolean received,
            AttachmentIcon icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            String command) {
        this(id, name, received, icon, receivedTime, expireDuration, command, null);
    }

    private CommonCommandAttachment(
            UUID id,
            String name,
            boolean received,
            AttachmentIcon icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            String command,
            @Nullable byte[] legacyFallbackBytes) {
        super(id, name, AttachmentType.COMMAND, received, icon, receivedTime, expireDuration);
        this.command = new CommandContent(Objects.requireNonNull(command, "command"));
        this.legacyFallbackBytes = legacyFallbackBytes == null ? null : legacyFallbackBytes.clone();
    }

    @Override
    public void apply(UUID playerId) {
        PlayerRuntime runtime = MailBox.getInstance().playerRuntime();
        String playerName = runtime.playerName(playerId);
        String cmd = content().value();
        Matcher matcher = CommandContent.PLAYER_PLACEHOLDER_PATTERN.matcher(cmd);
        if (matcher.find()) {
            cmd = matcher.replaceAll(Matcher.quoteReplacement(playerName));
        }
        String dispatchedCommand = "execute as " + playerName + " run " + cmd;
        if (!runtime.dispatchConsoleCommand(dispatchedCommand)) {
            throw new IllegalStateException(
                    "Console command was not accepted by PlayerRuntime for attachment '"
                            + getId() + "': " + dispatchedCommand);
        }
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

    public static CommonCommandAttachment deserializeNbt(
            UUID id,
            String name,
            boolean received,
            CompoundBinaryTag payload,
            AttachmentIcon icon,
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
        return new CommonCommandAttachment(id, name, received, icon, receivedTime, expireDuration, cmd);
    }

    public static CommonCommandAttachment deserialize(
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
        return new CommonCommandAttachment(id, name, received, icon, receivedTime, expireDuration,
                new String(data, StandardCharsets.UTF_8), data);
    }

    @Override
    public CommonCommandAttachment create(boolean opened) {
        return new CommonCommandAttachment(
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
    public CommonCommandAttachment createTemplateCopy() {
        return new CommonCommandAttachment(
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
    public CommandContent content() {
        return command;
    }

    @Override
    public Component format() {
        return getName();
    }

    public static final class Builder extends BaseBuilder<CommandContent> {

        private final String command;

        private Builder(String command) {
            super(
                    "COMMAND",
                    DEFAULT_ICON,
                    defaultExpiration(null));
            this.command = Objects.requireNonNull(command, "command");
        }

        public static Builder of(String command) {
            return new Builder(command);
        }

        @Override
        public Attachment<CommandContent> build() {
            return new CommonCommandAttachment(name, false, icon, null, expireDuration, command);
        }
    }
}
