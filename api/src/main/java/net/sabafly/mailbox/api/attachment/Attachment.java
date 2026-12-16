package net.sabafly.mailbox.api.attachment;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.text.Component;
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
     * @return preview icon item represented as platform-independent NBT
     */
    MailItem icon();

    /**
     * @return duration after delivery before expiration, or {@code null} for no
     *         expiration
     */
    @Nullable
    Duration expireDuration();

    C content();

    /**
     * Returns this attachment's payload encoded as a platform-independent
     * {@link CompoundBinaryTag}.
     */
    default CompoundBinaryTag toNbt() {
        if (content() instanceof NbtAttachmentContent nbt) {
            return nbt.value();
        }
        return CompoundBinaryTag.empty();
    }

    /**
     * Standalone builder for configuring an {@link Attachment}.
     */
    interface Builder<C extends AttachmentContent<?>> {

        Builder<C> name(String name);

        Builder<C> icon(MailItem icon);

        Builder<C> expireDuration(@Nullable Duration expireDuration);

        Attachment<C> build();
    }
}
