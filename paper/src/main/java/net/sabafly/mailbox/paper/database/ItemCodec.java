package net.sabafly.mailbox.paper.database;

import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.NullMarked;

@NullMarked
public interface ItemCodec {

    ItemCodec BUKKIT = new BukkitItemCodec();

    byte[] serialize(ItemStack item);

    ItemStack deserialize(byte[] bytes);

    byte[] fallbackPreviewBytes();
}
