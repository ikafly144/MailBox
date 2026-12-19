package net.sabafly.mailbox.api.attachment;

import net.kyori.adventure.key.Key;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * Platform-independent representation of an attachment's display icon.
 *
 * <p>Platforms resolve each variant to their native item/icon representation:</p>
 * <ul>
 *   <li>{@link Default} — use the default icon for the attachment's {@link AttachmentType}</li>
 *   <li>{@link ItemId} — resolve a namespaced Minecraft item identifier (e.g. {@code minecraft:emerald})</li>
 *   <li>{@link Custom} — use a full NBT-backed {@link MailItem} snapshot</li>
 * </ul>
 */
@NullMarked
public sealed interface AttachmentIcon permits AttachmentIcon.Default, AttachmentIcon.ItemId, AttachmentIcon.Custom {

    Default DEFAULT = new Default();

    /**
     * Uses the platform/type default icon for the attachment.
     */
    record Default() implements AttachmentIcon {
    }

    /**
     * Identifies an icon solely by its namespaced Minecraft item key (e.g. {@code minecraft:paper}).
     */
    record ItemId(Key itemId) implements AttachmentIcon {
        public ItemId {
            Objects.requireNonNull(itemId, "itemId");
        }
    }

    /**
     * Wraps a full custom {@link MailItem} snapshot (including custom components/NBT).
     */
    record Custom(MailItem item) implements AttachmentIcon {
        public Custom {
            Objects.requireNonNull(item, "item");
        }
    }

    static AttachmentIcon defaultIcon() {
        return DEFAULT;
    }

    static AttachmentIcon of(Key itemId) {
        return new ItemId(itemId);
    }

    static AttachmentIcon of(MailItem item) {
        return new Custom(item);
    }

    static AttachmentIcon fromNullable(@Nullable MailItem item) {
        return item == null ? DEFAULT : new Custom(item);
    }

    /**
     * Converts this icon to a {@link MailItem} representation if it carries an explicit
     * item identifier or custom item snapshot, or {@code null} for {@link Default}.
     */
    default @Nullable MailItem toMailItem() {
        return switch (this) {
            case Default ignored -> null;
            case ItemId(Key itemId) -> MailItem.of(itemId);
            case Custom(MailItem item) -> item;
        };
    }
}
