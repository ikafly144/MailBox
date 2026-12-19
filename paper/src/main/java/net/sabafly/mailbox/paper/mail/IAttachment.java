package net.sabafly.mailbox.paper.mail;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.paper.database.ItemCodec;
import net.sabafly.mailbox.paper.mail.attachments.CommandAttachment;
import net.sabafly.mailbox.paper.mail.attachments.CurrencyAttachment;
import net.sabafly.mailbox.paper.mail.attachments.ItemAttachment;
import net.sabafly.mailbox.paper.mail.attachments.MessageAttachment;
import net.sabafly.mailbox.paper.mail.attachments.UnknownAttachment;
import net.sabafly.mailbox.api.extension.AttachmentHandler;
import net.sabafly.mailbox.common.module.extension.ModuleExtensions;
import net.sabafly.mailbox.paper.module.extension.PaperAttachmentHandler;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentContent;
import net.sabafly.mailbox.api.attachment.AttachmentIcon;
import net.sabafly.mailbox.api.attachment.AttachmentNbt;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.CommandContent;
import net.sabafly.mailbox.api.attachment.CurrencyContent;
import net.sabafly.mailbox.api.attachment.ItemContent;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import org.bukkit.Bukkit;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.api.attachment.MessageContent;
import net.sabafly.mailbox.api.attachment.NbtAttachmentContent;
import net.sabafly.mailbox.api.paper.PaperMailItems;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BundleMeta;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

@NullMarked
public interface IAttachment<T extends IAttachment<T, C>, C extends AttachmentContent<?>> extends CommonAttachment<C> {

    UUID getId();

    AttachmentType getType();

    Component getName();

    String getPlainName();

    default ItemStack createPreview(@Nullable Function<IAttachment<T, C>, List<Component>> loreSupplier) {
        ItemStack item = getPreviewItem().clone();
        item.editMeta(meta -> {
            meta.itemName(getName());
            if (loreSupplier != null) {
                meta.lore(loreSupplier.apply(this));
            }
            if (meta instanceof BundleMeta bundleMeta) {
                bundleMeta.setItems(null);
            }
        });
        return item;
    }

    ItemStack getPreviewItem();

    void apply(Player player);

    boolean checkRequirement(Player player);

    boolean consumeRequirement(Player player);

    @Override
    default void apply(UUID playerId) {
        Player player = Bukkit.getPlayer(playerId);
        if (player == null) {
            throw new IllegalStateException("Player is not online: " + playerId);
        }
        apply(player);
    }

    @Override
    default boolean checkRequirement(UUID playerId) {
        Player player = Bukkit.getPlayer(playerId);
        return player != null && checkRequirement(player);
    }

    @Override
    default boolean consumeRequirement(UUID playerId) {
        Player player = Bukkit.getPlayer(playerId);
        return player != null && consumeRequirement(player);
    }

    static IAttachment<?, ?> asPaper(CommonAttachment<?> attachment) {
        if (attachment instanceof IAttachment<?, ?> paper) {
            return paper;
        }
        throw new IllegalArgumentException("Expected Paper IAttachment but got: " + attachment.getClass().getName());
    }

    static List<IAttachment<?, ?>> asPaperList(List<? extends CommonAttachment<?>> attachments) {
        return attachments.stream().<IAttachment<?, ?>>map(IAttachment::asPaper).toList();
    }

    boolean opened();

    default boolean canOpen() {
        return !opened() && !isExpired();
    }

    void setOpened(boolean opened);

    @Nullable
    LocalDateTime getReceivedTime();

    void setReceivedTime(LocalDateTime receivedTime);

    boolean isTemplate();

    boolean isExpired();

    @Override
    @Nullable
    Duration expireDuration();

    void setExpireDuration(@Nullable Duration expireDuration);

    default Optional<LocalDateTime> expireTime() {
        LocalDateTime receivedTime = getReceivedTime();
        Duration expireDuration = expireDuration();
        if (receivedTime == null || expireDuration == null || isTemplate()) {
            return Optional.empty();
        }
        return Optional.of(receivedTime.plus(expireDuration));
    }

    default byte[] serialize() {
        return AttachmentNbt.toGzipBytes(toNbt());
    }

    default byte[] serialize(ItemCodec codec) {
        return serialize();
    }

    static IAttachment<?, ?> deserialize(
            AttachmentType type,
            UUID uuid,
            String name,
            boolean received,
            byte[] data,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireTime) {
        return deserialize(type, uuid, name, received, data, previewItem, receivedTime, expireTime, ItemCodec.BUKKIT);
    }

    static IAttachment<?, ?> deserialize(
            AttachmentType type,
            UUID uuid,
            String name,
            boolean received,
            byte[] data,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireTime,
            ItemCodec codec) {
        return deserialize(
                type,
                uuid,
                name,
                received,
                data,
                previewItem,
                receivedTime,
                expireTime,
                codec,
                MailBoxPaper.tryExtensions().orElse(null));
    }

    static IAttachment<?, ?> deserialize(
            AttachmentType type,
            UUID uuid,
            String name,
            boolean received,
            byte[] data,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireTime,
            ItemCodec codec,
            @Nullable ModuleExtensions extensions) {
        if (extensions != null) {
            Optional<AttachmentHandler> handler = extensions.attachmentHandler(type);
            if (handler.isEmpty()) {
                return UnknownAttachment.fromRawBytes(
                        uuid, name, type, received, data, previewItem, receivedTime, expireTime);
            }
            try {
                if (AttachmentNbt.looksLikeGzip(data)
                        && !(type.equals(AttachmentType.CURRENCY) && data.length == 8)) {
                    CompoundBinaryTag nbt = null;
                    try {
                        nbt = AttachmentNbt.fromGzipBytes(data);
                    } catch (IllegalArgumentException ignored) {
                        // Fall back to legacy decoding (e.g., legacy GZIP ItemStack exceeding
                        // AttachmentNbt.MAX_UNCOMPRESSED_BYTES).
                    }
                    if (nbt != null) {
                        return decodeWithHandlerNbt(
                                handler.get(), uuid, name, received, nbt, previewItem, receivedTime, expireTime, codec);
                    }
                }
                return decodeWithHandlerLegacy(
                        handler.get(), uuid, name, received, data, previewItem, receivedTime, expireTime, codec);
            } catch (RuntimeException e) {
                MailBoxPaper.logger().warn(
                        "Failed to deserialize attachment {} of type {}; preserving losslessly as UnknownAttachment",
                        uuid, type.asString(), e);
                return UnknownAttachment.fromRawBytes(
                        uuid, name, type, received, data, previewItem, receivedTime, expireTime);
            }
        }

        // Standalone unit-test fallback when MailBoxPaper plugin/ModuleExtensions is not booted
        if (type.equals(AttachmentType.ITEM)) {
            return ItemAttachment.deserialize(uuid, name, received, data, previewItem, receivedTime, expireTime, codec);
        } else if (type.equals(AttachmentType.CURRENCY)) {
            return CurrencyAttachment.deserialize(uuid, name, received, data, previewItem, receivedTime, expireTime);
        } else if (type.equals(AttachmentType.COMMAND)) {
            return CommandAttachment.deserialize(uuid, name, received, data, previewItem, receivedTime, expireTime);
        } else if (type.equals(AttachmentType.MESSAGE)) {
            return MessageAttachment.deserialize(uuid, name, received, data, previewItem, receivedTime, expireTime);
        }
        return UnknownAttachment.fromRawBytes(
                uuid, name, type, received, data, previewItem, receivedTime, expireTime);
    }

    static IAttachment<?, ?> fromApi(Attachment<?> attachment) {
        return convertFromApi(attachment, false, MailBoxPaper.tryExtensions().orElse(null));
    }

    static IAttachment<?, ?> fromApi(Attachment<?> attachment, @Nullable ModuleExtensions extensions) {
        return convertFromApi(attachment, false, extensions);
    }

    static IAttachment<?, ?> templateFromApi(Attachment<?> attachment) {
        return convertFromApi(attachment, true, MailBoxPaper.tryExtensions().orElse(null));
    }

    static IAttachment<?, ?> templateFromApi(Attachment<?> attachment, @Nullable ModuleExtensions extensions) {
        return convertFromApi(attachment, true, extensions);
    }

    private static IAttachment<?, ?> convertFromApi(
            Attachment<?> attachment, boolean template, @Nullable ModuleExtensions extensions) {
        LocalDateTime receivedTime = template ? null : LocalDateTime.now();
        if (attachment instanceof UnknownAttachment unknown) {
            Optional<AttachmentHandler> handler = Optional.ofNullable(extensions)
                    .flatMap(ext -> ext.attachmentHandler(unknown.type()));
            if (handler.isPresent()) {
                if (unknown.isNbtBacked()) {
                    try {
                        return decodeWithHandlerNbt(
                                handler.get(),
                                UUID.randomUUID(),
                                unknown.getPlainName(),
                                false,
                                unknown.toNbt(),
                                unknown.getPreviewItem().clone(),
                                receivedTime,
                                unknown.expireDuration(),
                                ItemCodec.BUKKIT);
                    } catch (RuntimeException ignored) {
                        // Preserve original UnknownAttachment losslessly if handler cannot decode.
                    }
                } else {
                    IAttachment<?, ?> resolved = deserialize(
                            unknown.getType(),
                            UUID.randomUUID(),
                            unknown.getPlainName(),
                            false,
                            unknown.serialize(),
                            unknown.getPreviewItem().clone(),
                            receivedTime,
                            unknown.expireDuration(),
                            ItemCodec.BUKKIT,
                            extensions);
                    if (!(resolved instanceof UnknownAttachment)) {
                        return resolved;
                    }
                }
            }
            return template ? unknown.createTemplateCopy() : unknown.create();
        }
        if (attachment instanceof IAttachment<?, ?> internal) {
            return template ? internal.createTemplateCopy() : internal.create();
        }
        ItemStack iconStack = attachment instanceof CommonAttachment<?> common
                ? PaperAttachmentPreview.resolve(common)
                : PaperAttachmentPreview.resolve(
                        AttachmentIcon.fromNullable(attachment.icon()), attachment.type());
        AttachmentType type = attachment.type();
        AttachmentContent<?> content = attachment.content();
        if (type.equals(AttachmentType.ITEM) && content instanceof ItemContent itemContent) {
            return new ItemAttachment(
                    UUID.randomUUID(),
                    attachment.name(),
                    false,
                    iconStack,
                    receivedTime,
                    attachment.expireDuration(),
                    PaperMailItems.toItemStack(itemContent.value()));
        }
        if (type.equals(AttachmentType.COMMAND) && content instanceof CommandContent commandContent) {
            return new CommandAttachment(
                    attachment.name(),
                    false,
                    iconStack,
                    receivedTime,
                    attachment.expireDuration(),
                    commandContent.value());
        }
        if (type.equals(AttachmentType.MESSAGE) && content instanceof MessageContent messageContent) {
            return new MessageAttachment(
                    attachment.name(),
                    false,
                    iconStack,
                    receivedTime,
                    attachment.expireDuration(),
                    messageContent.value());
        }
        if (type.equals(AttachmentType.CURRENCY) && content instanceof CurrencyContent vaultContent) {
            return new CurrencyAttachment(
                    attachment.name(),
                    false,
                    iconStack,
                    receivedTime,
                    attachment.expireDuration(),
                    vaultContent.amount(),
                    vaultContent.currency());
        }

        CompoundBinaryTag nbt = extractApiNbt(attachment);
        Optional<AttachmentHandler> handler = Optional.ofNullable(extensions)
                .flatMap(ext -> ext.attachmentHandler(type));
        if (handler.isPresent()) {
            try {
                return decodeWithHandlerNbt(
                        handler.get(),
                        UUID.randomUUID(),
                        attachment.name(),
                        false,
                        nbt,
                        iconStack,
                        receivedTime,
                        attachment.expireDuration(),
                        ItemCodec.BUKKIT);
            } catch (RuntimeException ignored) {
                // Fall through to UnknownAttachment preservation below.
            }
        }
        return UnknownAttachment.fromNbt(
                UUID.randomUUID(),
                attachment.name(),
                type,
                false,
                nbt,
                iconStack,
                receivedTime,
                attachment.expireDuration());
    }

    private static IAttachment<?, ?> decodeWithHandlerNbt(
            AttachmentHandler handler,
            UUID id,
            String name,
            boolean received,
            CompoundBinaryTag payload,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            ItemCodec codec) {
        if (handler instanceof PaperAttachmentHandler paperHandler) {
            return paperHandler.deserializeNbt(id, name, received, payload, previewItem, receivedTime, expireDuration, codec);
        }
        Attachment<?> decoded = handler.deserializeNbt(
                id, name, received, payload, ApiAttachmentAdapter.safeToMailItem(previewItem), receivedTime, expireDuration);
        return ApiAttachmentAdapter.adapt(decoded, handler, id, name, received, payload, previewItem, receivedTime, expireDuration);
    }

    private static IAttachment<?, ?> decodeWithHandlerLegacy(
            AttachmentHandler handler,
            UUID id,
            String name,
            boolean received,
            byte[] legacyData,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            ItemCodec codec) {
        if (handler instanceof PaperAttachmentHandler paperHandler) {
            return paperHandler.deserializeLegacy(id, name, received, legacyData, previewItem, receivedTime, expireDuration, codec);
        }
        Attachment<?> decoded = handler.deserializeLegacy(
                id, name, received, legacyData, ApiAttachmentAdapter.safeToMailItem(previewItem), receivedTime, expireDuration);
        return ApiAttachmentAdapter.adapt(decoded, handler, id, name, received, decoded.toNbt(), previewItem, receivedTime, expireDuration);
    }

    private static CompoundBinaryTag extractApiNbt(Attachment<?> attachment) {
        CompoundBinaryTag explicit = attachment.toNbt();
        if (!explicit.keySet().isEmpty()) {
            return explicit;
        }
        return switch (attachment.content()) {
            case NbtAttachmentContent nbtContent -> nbtContent.value();
            case ItemContent itemContent -> CompoundBinaryTag.builder()
                    .putByteArray("item", itemContent.value().toGzipBytes())
                    .build();
            case CommandContent commandContent -> CommandAttachment.encodeNbt(commandContent.value());
            case MessageContent messageContent -> MessageAttachment.encodeNbt(messageContent.value());
            case CurrencyContent currencyContent ->
                    CurrencyAttachment.encodeNbt(currencyContent.amount(), currencyContent.currency());
            default -> explicit;
        };
    }

    @Override
    T create(boolean opened);

    @Override
    default T create() {
        return create(false);
    }

    @Override
    T createTemplateCopy();

    @Override
    default UUID id() {
        return getId();
    }

    @Override
    default AttachmentType type() {
        return getType();
    }

    @Override
    default String name() {
        return getPlainName();
    }

    @Override
    default Component displayName() {
        return getName();
    }

    @Override
    default MailItem icon() {
        return PaperMailItems.fromItemStack(getPreviewItem());
    }

    @Override
    default boolean claimed() {
        return opened();
    }

    @Override
    default boolean expired() {
        return isExpired();
    }

    @Override
    default boolean canClaim() {
        return canOpen();
    }

    @Override
    default @Nullable Instant receivedAt() {
        LocalDateTime time = getReceivedTime();
        return time == null ? null : time.atZone(ZoneId.systemDefault()).toInstant();
    }

    @Override
    default @Nullable Instant expiresAt() {
        return expireTime().map(t -> t.atZone(ZoneId.systemDefault()).toInstant()).orElse(null);
    }
}
