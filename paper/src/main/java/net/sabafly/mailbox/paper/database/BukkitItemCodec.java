package net.sabafly.mailbox.paper.database;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class BukkitItemCodec implements ItemCodec {

    @Override
    public byte[] serialize(ItemStack item) {
        return item.serializeAsBytes();
    }

    @Override
    public ItemStack deserialize(byte[] bytes) {
        return ItemStack.deserializeBytes(bytes);
    }

    @Override
    public byte[] fallbackPreviewBytes() {
        return ItemStack.of(Material.STONE).serializeAsBytes();
    }
}
