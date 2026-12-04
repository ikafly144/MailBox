package net.sabafly.mailBox.mail.attachments;

import net.kyori.adventure.text.Component;
import net.sabafly.mailBox.database.ItemCodec;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.ItemContent;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;

@NullMarked
public class ItemAttachment extends BaseAttachment<ItemAttachment, ItemContent> {

    private final ItemContent itemContent;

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
                item.clone(),
                receivedTime,
                expireDuration,
                item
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
                item.clone(),
                receivedTime,
                expireDuration,
                item
        );
    }

    public ItemAttachment(
            UUID id,
            String name,
            boolean received,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            ItemStack item
    ) {
        super(id, name, AttachmentType.ITEM, received, previewItem, receivedTime, expireDuration);
        this.itemContent = new ItemContent(item);
    }

    private static Component getEffectiveName(ItemStack itemStack) {
        return itemStack.effectiveName()
                .append(itemStack.getAmount() > 1 ? Component.text(" ×" + itemStack.getAmount()) : Component.empty());
    }

    @Override
    public Component format() {
        return format(content())
                .append(Component.text(": "))
                .append(getName());
    }

    private static Component format(ItemContent content) {
        return Component.text("ITEM[")
                .append(content.value().effectiveName())
                .append(Component.text("]"));
    }

    @Override
    public ItemContent content() {
        return itemContent;
    }

    @Override
    public void apply(Player player) {
        player.give(content().value());
    }

    @Override
    public boolean checkRequirement(Player player) {
        ItemStack required = content().value();
        return player.getInventory()
                .all(required.getType())
                .values()
                .stream()
                .filter(required::isSimilar)
                .mapToInt(ItemStack::getAmount)
                .sum() >= required.getAmount();
    }

    @Override
    public boolean consumeRequirement(Player player) {
        if (!checkRequirement(player)) {
            return false;
        }
        player.getInventory().removeItem(content().value());
        return true;
    }

    @Override
    public byte[] serialize() {
        return serialize(ItemCodec.BUKKIT);
    }

    @Override
    public byte[] serialize(ItemCodec codec) {
        return codec.serialize(content().value());
    }

    public static ItemAttachment deserialize(
            UUID id,
            String name,
            boolean received,
            byte[] data,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            ItemCodec codec
    ) {
        ItemStack item = codec.deserialize(data);
        return new ItemAttachment(id, name, received, previewItem, receivedTime, expireDuration, item);
    }

    @Override
    public ItemAttachment create(boolean opened) {
        return new ItemAttachment(
                UUID.randomUUID(),
                getPlainName(),
                opened,
                getPreviewItem().clone(),
                LocalDateTime.now(),
                defaultExpiration(expireDuration()),
                content().value()
        );
    }

    @Override
    public ItemAttachment createTemplateCopy() {
        return new ItemAttachment(
                UUID.randomUUID(),
                getPlainName(),
                false,
                getPreviewItem().clone(),
                null,
                expireDuration(),
                content().value()
        );
    }

    public static final class Builder extends BaseBuilder<ItemContent> {

        public static Builder of(ItemStack item) {
            return new Builder(
                    miniMessage().serialize(getEffectiveName(item)),
                    item.clone(),
                    null,
                    new ItemContent(item)
            );
        }

        private Builder(String name, ItemStack icon, @Nullable Duration expireDuration, ItemContent content) {
            super(name, icon, expireDuration, content);
        }

        @Override
        public Attachment<ItemContent> build() {
            return new ItemAttachment(
                    UUID.randomUUID(),
                    name,
                    false,
                    icon.clone(),
                    null,
                    expireDuration,
                    content.value()
            );
        }
    }
}
