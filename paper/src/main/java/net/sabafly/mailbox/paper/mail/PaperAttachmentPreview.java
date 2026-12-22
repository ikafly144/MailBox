package net.sabafly.mailbox.paper.mail;

import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.api.attachment.AttachmentIcon;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.MailAttachment;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.api.paper.PaperMailItems;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import org.bukkit.Material;
import org.bukkit.Registry;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.NullMarked;

import java.util.Objects;

/**
 * Resolves platform-independent {@link AttachmentIcon}, {@link MailAttachment}, and
 * {@link CommonAttachment} instances into Paper {@link ItemStack} previews.
 */
@NullMarked
public final class PaperAttachmentPreview {

    private PaperAttachmentPreview() {
    }

    public static ItemStack resolve(MailAttachment<?> attachment) {
        Objects.requireNonNull(attachment, "attachment");
        if (attachment instanceof CommonAttachment<?> common) {
            return resolve(common);
        }
        return resolve(AttachmentIcon.fromNullable(attachment.icon()), attachment.type());
    }

    public static ItemStack resolve(CommonAttachment<?> attachment) {
        Objects.requireNonNull(attachment, "attachment");
        if (attachment instanceof IAttachment<?, ?> paper) {
            return paper.getPreviewItem();
        }
        return resolve(attachment.attachmentIcon(), attachment.getType());
    }

    public static ItemStack resolve(AttachmentIcon icon, AttachmentType type) {
        Objects.requireNonNull(icon, "icon");
        Objects.requireNonNull(type, "type");
        return switch (icon) {
            case AttachmentIcon.Default ignored -> defaultItemFor(type);
            case AttachmentIcon.ItemId(Key itemId) -> resolveItemId(itemId, type);
            case AttachmentIcon.Custom(MailItem item) -> {
                try {
                    yield PaperMailItems.toItemStack(item);
                } catch (RuntimeException ignored) {
                    yield item.itemId()
                            .map(key -> resolveItemId(key, type))
                            .orElseGet(() -> defaultItemFor(type));
                }
            }
        };
    }

    private static ItemStack resolveItemId(Key itemId, AttachmentType fallbackType) {
        Material material = Registry.MATERIAL.get(itemId);
        if (material != null && material.isItem() && !material.isAir()) {
            return ItemStack.of(material);
        }
        return defaultItemFor(fallbackType);
    }

    public static ItemStack defaultItemFor(AttachmentType type) {
        if (type.equals(AttachmentType.CURRENCY)) {
            return ItemStack.of(Material.EMERALD);
        }
        if (type.equals(AttachmentType.MESSAGE)) {
            return ItemStack.of(Material.PAPER);
        }
        if (type.equals(AttachmentType.COMMAND)) {
            return ItemStack.of(Material.COMMAND_BLOCK);
        }
        if (type.equals(AttachmentType.ITEM)) {
            return ItemStack.of(Material.CHEST);
        }
        return ItemStack.of(Material.BARRIER);
    }
}
