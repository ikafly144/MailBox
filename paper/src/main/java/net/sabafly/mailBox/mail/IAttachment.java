package net.sabafly.mailBox.mail;

import net.kyori.adventure.text.Component;
import net.sabafly.mailBox.database.ItemCodec;
import net.sabafly.mailBox.mail.attachments.CommandAttachment;
import net.sabafly.mailBox.mail.attachments.ItemAttachment;
import net.sabafly.mailBox.mail.attachments.MessageAttachment;
import net.sabafly.mailBox.mail.attachments.VaultValueAttachment;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentContent;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.CommandContent;
import net.sabafly.mailbox.api.attachment.ItemContent;
import net.sabafly.mailbox.api.attachment.MailAttachment;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.api.attachment.MessageContent;
import net.sabafly.mailbox.api.attachment.VaultValueContent;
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
public interface IAttachment<T extends IAttachment<T, C>, C extends AttachmentContent<?>> extends MailAttachment<C> {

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

    byte[] serialize();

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
        return switch (type) {
            case ITEM ->
                ItemAttachment.deserialize(uuid, name, received, data, previewItem, receivedTime, expireTime, codec);
            case VAULT_VALUE ->
                VaultValueAttachment.deserialize(uuid, name, received, data, previewItem, receivedTime, expireTime);
            case COMMAND ->
                CommandAttachment.deserialize(uuid, name, received, data, previewItem, receivedTime, expireTime);
            case MESSAGE ->
                MessageAttachment.deserialize(uuid, name, received, data, previewItem, receivedTime, expireTime);
        };
    }

    static IAttachment<?, ?> fromApi(Attachment<?> attachment) {
        if (attachment instanceof IAttachment<?, ?> internal) {
            return internal.create();
        }
        ItemStack iconStack = PaperMailItems.toItemStack(attachment.icon());
        return switch (attachment.content()) {
            case ItemContent itemContent -> new ItemAttachment(
                    UUID.randomUUID(),
                    attachment.name(),
                    false,
                    iconStack,
                    LocalDateTime.now(),
                    attachment.expireDuration(),
                    PaperMailItems.toItemStack(itemContent.value()));
            case CommandContent commandContent -> new CommandAttachment(
                    attachment.name(),
                    false,
                    iconStack,
                    LocalDateTime.now(),
                    attachment.expireDuration(),
                    commandContent.value());
            case MessageContent messageContent -> new MessageAttachment(
                    attachment.name(),
                    false,
                    iconStack,
                    LocalDateTime.now(),
                    attachment.expireDuration(),
                    messageContent.value());
            case VaultValueContent vaultContent -> new VaultValueAttachment(
                    attachment.name(),
                    false,
                    iconStack,
                    LocalDateTime.now(),
                    attachment.expireDuration(),
                    vaultContent.amount(),
                    vaultContent.currency());
        };
    }

    static IAttachment<?, ?> templateFromApi(Attachment<?> attachment) {
        if (attachment instanceof IAttachment<?, ?> internal) {
            return internal.createTemplateCopy();
        }
        ItemStack iconStack = PaperMailItems.toItemStack(attachment.icon());
        return switch (attachment.content()) {
            case ItemContent itemContent -> new ItemAttachment(
                    UUID.randomUUID(),
                    attachment.name(),
                    false,
                    iconStack,
                    null,
                    attachment.expireDuration(),
                    PaperMailItems.toItemStack(itemContent.value()));
            case CommandContent commandContent -> new CommandAttachment(
                    attachment.name(),
                    false,
                    iconStack,
                    null,
                    attachment.expireDuration(),
                    commandContent.value());
            case MessageContent messageContent -> new MessageAttachment(
                    attachment.name(),
                    false,
                    iconStack,
                    null,
                    attachment.expireDuration(),
                    messageContent.value());
            case VaultValueContent vaultContent -> new VaultValueAttachment(
                    attachment.name(),
                    false,
                    iconStack,
                    null,
                    attachment.expireDuration(),
                    vaultContent.amount(),
                    vaultContent.currency());
        };
    }

    T create(boolean opened);

    default T create() {
        return create(false);
    }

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
