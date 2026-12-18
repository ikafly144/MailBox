package net.sabafly.mailbox.paper.mail.attachments;

import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.paper.mail.IAttachment;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentContent;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.api.paper.PaperMailItems;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;

@NullMarked
public abstract class BaseAttachment<T extends BaseAttachment<T, C>, C extends AttachmentContent<?>>
        implements IAttachment<T, C> {

    private final UUID id;
    private final String name;
    private final AttachmentType type;
    private final ItemStack previewItem;
    private boolean opened;
    private @Nullable LocalDateTime receivedTime;
    private @Nullable Duration expireDuration;

    protected BaseAttachment(
            String name,
            AttachmentType type,
            boolean opened,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        this(UUID.randomUUID(), name, type, opened, previewItem, receivedTime, expireDuration);
    }

    protected BaseAttachment(
            UUID id,
            String name,
            AttachmentType type,
            boolean opened,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        this.id = Objects.requireNonNull(id, "id");
        this.name = Objects.requireNonNull(name, "name");
        this.type = Objects.requireNonNull(type, "type");
        this.previewItem = Objects.requireNonNull(previewItem, "previewItem");
        this.opened = opened;
        this.receivedTime = receivedTime;
        this.expireDuration = expireDuration;
    }

    protected static @Nullable Duration defaultExpiration(@Nullable Duration explicit) {
        if (explicit != null) {
            return explicit;
        }
        return MailBoxPaper.tryConfig().map(c -> c.mail.getExpirationDuration()).orElse(null);
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public Component getName() {
        return miniMessage().deserialize(name);
    }

    @Override
    public String getPlainName() {
        return name;
    }

    @Override
    public AttachmentType getType() {
        return type;
    }

    @Override
    public boolean opened() {
        return opened;
    }

    @Override
    public void setOpened(boolean opened) {
        this.opened = opened;
    }

    @Override
    public @Nullable LocalDateTime getReceivedTime() {
        return receivedTime;
    }

    @Override
    public void setReceivedTime(LocalDateTime receivedTime) {
        if (this.receivedTime != null) {
            return;
        }
        this.receivedTime = Objects.requireNonNull(receivedTime, "receivedTime");
    }

    @Override
    public boolean isTemplate() {
        return receivedTime == null;
    }

    @Override
    public boolean isExpired() {
        return expireTime().map(t -> t.isBefore(LocalDateTime.now())).orElse(false);
    }

    @Override
    public @Nullable Duration expireDuration() {
        return expireDuration;
    }

    @Override
    public void setExpireDuration(@Nullable Duration expireDuration) {
        this.expireDuration = expireDuration;
    }

    @Override
    public ItemStack getPreviewItem() {
        return previewItem;
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + "{id=" + id + ", name='" + name + "', type=" + type + '}';
    }

    @Override
    public boolean equals(@Nullable Object obj) {
        if (this == obj)
            return true;
        if (obj instanceof BaseAttachment<?, ?> that) {
            return id.equals(that.id);
        }
        return false;
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }

    protected abstract static class BaseBuilder<C extends AttachmentContent<?>> implements Attachment.Builder<C> {

        protected String name;
        protected ItemStack icon;
        protected @Nullable Duration expireDuration;

        protected BaseBuilder(String name, ItemStack icon, @Nullable Duration expireDuration) {
            this.name = Objects.requireNonNull(name, "name");
            this.icon = Objects.requireNonNull(icon, "icon");
            this.expireDuration = expireDuration;
        }

        @Override
        public Attachment.Builder<C> name(String name) {
            this.name = Objects.requireNonNull(name, "name");
            return this;
        }

        @Override
        public Attachment.Builder<C> icon(MailItem icon) {
            this.icon = PaperMailItems.toItemStack(Objects.requireNonNull(icon, "icon"));
            return this;
        }

        public Attachment.Builder<C> icon(ItemStack icon) {
            this.icon = Objects.requireNonNull(icon, "icon").clone();
            return this;
        }

        @Override
        public Attachment.Builder<C> expireDuration(@Nullable Duration expireDuration) {
            this.expireDuration = expireDuration;
            return this;
        }
    }
}
