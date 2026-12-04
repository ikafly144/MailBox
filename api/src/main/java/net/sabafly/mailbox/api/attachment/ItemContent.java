package net.sabafly.mailbox.api.attachment;

import org.bukkit.inventory.ItemStack;

import java.util.Objects;

/**
 * Item payload with defensive cloning on construction and read.
 */
public record ItemContent(ItemStack value) implements AttachmentContent<ItemStack> {

    public ItemContent {
        Objects.requireNonNull(value, "value");
        value = value.clone();
    }

    @Override
    public ItemStack value() {
        return value.clone();
    }
}
