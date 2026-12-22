package net.sabafly.mailbox.paper.mail.attachments;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentIcon;
import net.sabafly.mailbox.api.attachment.AttachmentNbt;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.ItemContent;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.api.paper.PaperMailItems;
import net.sabafly.mailbox.common.mail.attachments.BaseCommonAttachment;
import net.sabafly.mailbox.paper.database.ItemCodec;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;

@NullMarked
public class ItemAttachment extends BaseCommonAttachment<ItemAttachment, ItemContent> {

    private final ItemStack itemStack;
    private final ItemCodec itemCodec;
    private final byte @Nullable [] legacyFallbackBytes;
    private @Nullable ItemContent itemContent;

    public ItemAttachment(
            ItemStack item,
            boolean received,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration
    ) {
        this(
                UUID.randomUUID(),
                miniMessage().serialize(getEffectiveName(item)),
                received,
                safeIconFromItemStack(item),
                receivedTime,
                expireDuration,
                item,
                ItemCodec.BUKKIT,
                null
        );
    }

    public ItemAttachment(
            UUID id,
            ItemStack item,
            boolean received,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration
    ) {
        this(
                id,
                miniMessage().serialize(getEffectiveName(item)),
                received,
                safeIconFromItemStack(item),
                receivedTime,
                expireDuration,
                item,
                ItemCodec.BUKKIT,
                null
        );
    }

    public ItemAttachment(
            UUID id,
            String name,
            boolean received,
            AttachmentIcon icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            ItemStack item
    ) {
        this(id, name, received, icon, receivedTime, expireDuration, item, ItemCodec.BUKKIT, null);
    }

    public ItemAttachment(
            UUID id,
            String name,
            boolean received,
            AttachmentIcon icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            ItemStack item,
            ItemCodec itemCodec
    ) {
        this(id, name, received, icon, receivedTime, expireDuration, item, itemCodec, null);
    }

    private ItemAttachment(
            UUID id,
            String name,
            boolean received,
            AttachmentIcon icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            ItemStack item,
            ItemCodec itemCodec,
            byte @Nullable [] legacyFallbackBytes
    ) {
        super(id, name, AttachmentType.ITEM, received, icon, receivedTime, expireDuration);
        Objects.requireNonNull(item, "item");
        ItemStack cloned = item.clone();
        this.itemStack = cloned != null ? cloned : item;
        this.itemCodec = Objects.requireNonNull(itemCodec, "itemCodec");
        this.legacyFallbackBytes = legacyFallbackBytes == null ? null : legacyFallbackBytes.clone();
    }

    private static AttachmentIcon safeIconFromItemStack(@Nullable ItemStack item) {
        if (item == null) {
            return AttachmentIcon.defaultIcon();
        }
        try {
            return AttachmentIcon.of(PaperMailItems.fromItemStack(item));
        } catch (RuntimeException ignored) {
            return AttachmentIcon.defaultIcon();
        }
    }

    private static Component getEffectiveName(ItemStack itemStack) {
        return itemStack.effectiveName()
                .append(itemStack.getAmount() > 1 ? Component.text(" ×" + itemStack.getAmount()) : Component.empty());
    }

    public ItemStack itemStack() {
        ItemStack cloned = itemStack.clone();
        return cloned != null ? cloned : itemStack;
    }

    @Override
    public Component format() {
        return Component.text("ITEM[")
                .append(itemStack.effectiveName())
                .append(Component.text("]: "))
                .append(getName());
    }

    @Override
    public ItemContent content() {
        if (itemContent == null) {
            itemContent = new ItemContent(PaperMailItems.fromItemStack(itemStack));
        }
        return itemContent;
    }

    @Override
    public boolean checkRequirement(UUID playerId) {
        Player player = Bukkit.getPlayer(Objects.requireNonNull(playerId, "playerId"));
        return player != null && checkRequirement(player);
    }

    public boolean checkRequirement(Player player) {
        return player.getInventory()
                .all(itemStack.getType())
                .values()
                .stream()
                .filter(itemStack::isSimilar)
                .mapToInt(ItemStack::getAmount)
                .sum() >= itemStack.getAmount();
    }

    @Override
    public boolean consumeRequirement(UUID playerId) {
        Player player = Bukkit.getPlayer(Objects.requireNonNull(playerId, "playerId"));
        return player != null && consumeRequirement(player);
    }

    public boolean consumeRequirement(Player player) {
        if (!checkRequirement(player)) {
            return false;
        }
        player.getInventory().removeItem(itemStack.clone());
        return true;
    }

    @Override
    public void apply(UUID playerId) {
        Player player = Bukkit.getPlayer(Objects.requireNonNull(playerId, "playerId"));
        if (player == null) {
            throw new IllegalStateException("Player is not online: " + playerId);
        }
        apply(player);
    }

    public void apply(Player player) {
        player.give(itemStack.clone());
    }

    @Override
    public CompoundBinaryTag toNbt() {
        return toNbt(itemCodec);
    }

    public CompoundBinaryTag toNbt(ItemCodec codec) {
        return CompoundBinaryTag.builder()
                .putByteArray("item", codec.serialize(itemStack))
                .build();
    }

    @Override
    public byte[] serialize() {
        return serialize(itemCodec);
    }

    public byte[] serialize(ItemCodec codec) {
        try {
            return AttachmentNbt.toGzipBytes(toNbt(codec));
        } catch (IllegalArgumentException e) {
            if (legacyFallbackBytes != null) {
                return legacyFallbackBytes.clone();
            }
            throw e;
        }
    }

    public static ItemAttachment deserializeNbt(
            UUID id,
            String name,
            boolean received,
            CompoundBinaryTag payload,
            AttachmentIcon icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            ItemCodec codec
    ) {
        byte[] itemBytes = payload.keySet().contains("item")
                ? payload.getByteArray("item")
                : AttachmentNbt.toGzipBytes(payload);
        if (itemBytes.length == 0) {
            throw new IllegalArgumentException("Missing 'item' payload in ItemAttachment NBT");
        }
        ItemStack item = codec.deserialize(itemBytes);
        return new ItemAttachment(id, name, received, icon, receivedTime, expireDuration, item, codec, null);
    }

    public static ItemAttachment deserialize(
            UUID id,
            String name,
            boolean received,
            byte[] data,
            AttachmentIcon icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            ItemCodec codec
    ) {
        if (AttachmentNbt.looksLikeGzip(data)) {
            try {
                CompoundBinaryTag tag = AttachmentNbt.fromGzipBytes(data);
                if (tag.keySet().contains("item")) {
                    return deserializeNbt(id, name, received, tag, icon, receivedTime, expireDuration, codec);
                }
            } catch (IllegalArgumentException ignored) {
                // Legacy GZIP ItemStack payloads may exceed AttachmentNbt.MAX_UNCOMPRESSED_BYTES;
                // fall back to direct ItemCodec decoding.
            }
        }
        ItemStack item = codec.deserialize(data);
        return new ItemAttachment(id, name, received, icon, receivedTime, expireDuration, item, codec, data);
    }

    @Override
    public ItemAttachment create(boolean opened) {
        return new ItemAttachment(
                UUID.randomUUID(),
                getPlainName(),
                opened,
                attachmentIcon(),
                LocalDateTime.now(),
                defaultExpiration(expireDuration()),
                itemStack.clone(),
                itemCodec,
                legacyFallbackBytes
        );
    }

    @Override
    public ItemAttachment createTemplateCopy() {
        return new ItemAttachment(
                UUID.randomUUID(),
                getPlainName(),
                false,
                attachmentIcon(),
                null,
                expireDuration(),
                itemStack.clone(),
                itemCodec,
                legacyFallbackBytes
        );
    }

    public static final class Builder extends BaseCommonAttachment.BaseBuilder<ItemContent> {

        private final ItemStack item;

        public static Builder of(MailItem item) {
            Objects.requireNonNull(item, "item");
            ItemStack stack = PaperMailItems.toItemStack(item);
            return new Builder(
                    miniMessage().serialize(getEffectiveName(stack)),
                    AttachmentIcon.of(item),
                    null,
                    stack
            );
        }

        public static Builder of(ItemStack item) {
            Objects.requireNonNull(item, "item");
            return new Builder(
                    miniMessage().serialize(getEffectiveName(item)),
                    safeIconFromItemStack(item),
                    null,
                    item.clone()
            );
        }

        private Builder(String name, AttachmentIcon icon, @Nullable Duration expireDuration, ItemStack item) {
            super(name, icon, expireDuration);
            this.item = item;
        }

        @Override
        public Attachment<ItemContent> build() {
            return new ItemAttachment(
                    UUID.randomUUID(),
                    name,
                    false,
                    icon,
                    null,
                    expireDuration,
                    item.clone()
            );
        }
    }
}
