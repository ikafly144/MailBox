package net.sabafly.mailbox.api.paper;

import net.sabafly.mailbox.api.attachment.MailItem;
import org.bukkit.inventory.ItemStack;

import java.util.Objects;

/**
 * Bidirectional converter between Paper's {@link ItemStack} and MailBox's
 * platform-independent {@link MailItem} backed by Adventure NBT.
 */
public final class PaperMailItems {

    private PaperMailItems() {
    }

    /**
     * Converts a Paper {@link ItemStack} to a platform-independent
     * {@link MailItem} using Paper's DataVersion-tagged GZIP NBT serialization.
     */
    public static MailItem fromItemStack(ItemStack item) {
        Objects.requireNonNull(item, "item");
        return MailItem.fromGzipBytes(item.serializeAsBytes());
    }

    /**
     * Converts a platform-independent {@link MailItem} back into a Paper
     * {@link ItemStack}, applying Minecraft's DataFixer migrations if needed.
     */
    public static ItemStack toItemStack(MailItem item) {
        Objects.requireNonNull(item, "item");
        return ItemStack.deserializeBytes(item.toGzipBytes());
    }
}
