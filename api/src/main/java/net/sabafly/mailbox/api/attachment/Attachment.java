package net.sabafly.mailbox.api.attachment;

import net.kyori.adventure.text.Component;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;

import java.time.Duration;

/**
 * Represents a template or draft attachment before delivery.
 *
 * @param <C> content payload type
 */
public interface Attachment<C extends AttachmentContent<?>> {

    AttachmentType type();

    /**
     * @return raw MiniMessage name string
     */
    String name();

    /**
     * @return deserialized display name component
     */
    Component displayName();

    /**
     * @return human-readable formatted description
     */
    Component format();

    /**
     * @return preview icon item
     */
    ItemStack icon();

    /**
     * @return duration after delivery before expiration, or {@code null} for no
     *         expiration
     */
    @Nullable
    Duration expireDuration();

    C content();

    /**
     * Standalone builder for configuring an {@link Attachment}.
     */
    interface Builder<C extends AttachmentContent<?>> {

        Builder<C> name(String name);

        Builder<C> icon(ItemStack icon);

        Builder<C> expireDuration(@Nullable Duration expireDuration);

        Attachment<C> build();
    }
}
