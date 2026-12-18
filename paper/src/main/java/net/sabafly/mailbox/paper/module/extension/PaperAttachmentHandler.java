package net.sabafly.mailbox.paper.module.extension;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.api.extension.AttachmentHandler;
import net.sabafly.mailbox.api.paper.PaperMailItems;
import net.sabafly.mailbox.paper.database.ItemCodec;
import net.sabafly.mailbox.paper.mail.IAttachment;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Paper-specific specialization of {@link AttachmentHandler} that supports
 * Bukkit {@link ItemStack} previews and injectable {@link ItemCodec}s while
 * registering directly in {@link net.sabafly.mailbox.common.module.extension.ModuleExtensions}.
 */
@NullMarked
public interface PaperAttachmentHandler extends AttachmentHandler {

    IAttachment<?, ?> deserializeNbt(
            UUID id,
            String name,
            boolean received,
            CompoundBinaryTag payload,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            ItemCodec codec);

    default IAttachment<?, ?> deserializeLegacy(
            UUID id,
            String name,
            boolean received,
            byte[] legacyData,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            ItemCodec codec) {
        throw new IllegalArgumentException(
                "Legacy binary payload is not supported for attachment type: " + type());
    }

    @Override
    default Attachment<?> deserializeNbt(
            UUID id,
            String name,
            boolean received,
            CompoundBinaryTag payload,
            @Nullable MailItem icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        return deserializeNbt(
                id,
                name,
                received,
                payload,
                toPreviewItem(icon),
                receivedTime,
                expireDuration,
                ItemCodec.BUKKIT);
    }

    @Override
    default Attachment<?> deserializeLegacy(
            UUID id,
            String name,
            boolean received,
            byte[] legacyData,
            @Nullable MailItem icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        return deserializeLegacy(
                id,
                name,
                received,
                legacyData,
                toPreviewItem(icon),
                receivedTime,
                expireDuration,
                ItemCodec.BUKKIT);
    }

    @Override
    default boolean claim(UUID playerId, Attachment<?> attachment) {
        if (!(attachment instanceof IAttachment<?, ?> internal)) {
            return false;
        }
        Player player = Bukkit.getPlayer(playerId);
        if (player == null) {
            return false;
        }
        internal.apply(player);
        return true;
    }

    private static ItemStack toPreviewItem(@Nullable MailItem icon) {
        if (icon == null) {
            return ItemStack.of(Material.PAPER);
        }
        return PaperMailItems.toItemStack(icon);
    }
}
