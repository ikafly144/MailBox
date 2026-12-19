package net.sabafly.mailbox.api.paper;

import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.api.attachment.MailItem;
import org.bukkit.Material;
import org.bukkit.Registry;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;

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
     * Minimal {@code id}/{@code count}-only {@link MailItem} instances created
     * without a {@code DataVersion} tag (e.g. via {@link MailItem#of(Key, int)})
     * are resolved directly through {@link Registry#MATERIAL}.
     */
    public static ItemStack toItemStack(MailItem item) {
        Objects.requireNonNull(item, "item");
        if (isMinimalIdCountOnly(item)) {
            ItemStack resolved = tryResolveMaterial(item);
            if (resolved != null) {
                return resolved;
            }
        }
        try {
            return ItemStack.deserializeBytes(item.toGzipBytes());
        } catch (RuntimeException e) {
            if (item.dataVersion().isEmpty()) {
                ItemStack resolved = tryResolveMaterial(item);
                if (resolved != null) {
                    return resolved;
                }
            }
            throw e;
        }
    }

    private static boolean isMinimalIdCountOnly(MailItem item) {
        if (item.dataVersion().isPresent()) {
            return false;
        }
        Set<String> keys = item.nbt().keySet();
        if (keys.isEmpty() || !keys.contains(MailItem.KEY_ID)) {
            return false;
        }
        for (String key : keys) {
            if (!MailItem.KEY_ID.equals(key) && !MailItem.KEY_COUNT.equals(key)) {
                return false;
            }
        }
        return true;
    }

    private static @Nullable ItemStack tryResolveMaterial(MailItem item) {
        Optional<Key> itemId = item.itemId();
        if (itemId.isEmpty()) {
            return null;
        }
        Key key = itemId.get();
        Material material = Material.matchMaterial(key.asString());
        if (material == null) {
            material = Registry.MATERIAL.get(key);
        }
        if (material != null && material.isItem() && !material.isAir()) {
            return ItemStack.of(material, item.count());
        }
        return null;
    }
}
