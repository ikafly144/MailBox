package net.sabafly.mailbox.paper.module.builtin.attachments;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentIcon;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.api.extension.AttachmentHandler;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import net.sabafly.mailbox.api.module.ModulePhase;
import net.sabafly.mailbox.common.module.extension.ExtensionRegistration;
import net.sabafly.mailbox.common.module.extension.ModuleExtensions;
import net.sabafly.mailbox.paper.database.ItemCodec;
import net.sabafly.mailbox.paper.mail.attachments.ItemAttachment;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Paper built-in module that registers the Paper-specific {@code mailbox:item}
 * {@link AttachmentHandler} into {@link ModuleExtensions}.
 *
 * <p>Currency, command, and message handlers are registered by
 * {@code CommonBuiltinAttachmentsModule} in {@code mailbox-common}.</p>
 */
@NullMarked
public final class BuiltinAttachmentsModule implements MailBoxModule {

    public static final String ID = "builtin-attachments";

    private final ModuleExtensions extensions;
    private final List<ExtensionRegistration> registrations = new ArrayList<>();

    public BuiltinAttachmentsModule(ModuleExtensions extensions) {
        this.extensions = Objects.requireNonNull(extensions, "extensions");
    }

    public static ModuleDescriptor descriptor(String version, List<String> authors) {
        return ModuleDescriptor.builder(ID, "Built-in Attachments", version)
                .description("Registers Paper built-in item attachment handler")
                .authors(authors)
                .platforms(List.of("paper"))
                .build();
    }

    @Override
    public synchronized void onEnable(ModuleContext<ModulePhase.Runtime> context) {
        unregisterAll();
        registrations.addAll(registerDefaultHandlers(extensions));
    }

    @Override
    public synchronized void onDisable() {
        unregisterAll();
    }

    private void unregisterAll() {
        for (ExtensionRegistration reg : registrations) {
            reg.unregister();
        }
        registrations.clear();
    }

    public static List<ExtensionRegistration> registerDefaultHandlers(ModuleExtensions extensions) {
        return registerDefaultHandlers(extensions, ItemCodec.BUKKIT);
    }

    public static List<ExtensionRegistration> registerDefaultHandlers(
            ModuleExtensions extensions,
            ItemCodec itemCodec) {
        Objects.requireNonNull(extensions, "extensions");
        Objects.requireNonNull(itemCodec, "itemCodec");
        return List.of(extensions.registerAttachmentHandler(new ItemHandler(itemCodec)));
    }

    private static final class ItemHandler implements AttachmentHandler {

        private final ItemCodec itemCodec;

        private ItemHandler(ItemCodec itemCodec) {
            this.itemCodec = Objects.requireNonNull(itemCodec, "itemCodec");
        }

        @Override
        public AttachmentType type() {
            return AttachmentType.ITEM;
        }

        @Override
        public Attachment<?> deserializeNbt(
                UUID id, String name, boolean received, CompoundBinaryTag payload,
                @Nullable MailItem previewIcon, @Nullable LocalDateTime receivedTime,
                @Nullable Duration expireDuration) {
            return ItemAttachment.deserializeNbt(
                    id, name, received, payload, AttachmentIcon.fromNullable(previewIcon),
                    receivedTime, expireDuration, itemCodec);
        }

        @Override
        public Attachment<?> deserializeLegacy(
                UUID id, String name, boolean received, byte[] legacyData,
                @Nullable MailItem previewIcon, @Nullable LocalDateTime receivedTime,
                @Nullable Duration expireDuration) {
            return ItemAttachment.deserialize(
                    id, name, received, legacyData, AttachmentIcon.fromNullable(previewIcon),
                    receivedTime, expireDuration, itemCodec);
        }

        @Override
        public boolean claim(UUID playerId, Attachment<?> attachment) {
            if (attachment instanceof ItemAttachment item) {
                item.apply(playerId);
                return true;
            }
            return false;
        }
    }
}
