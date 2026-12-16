package net.sabafly.mailBox.module.builtin.attachments;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.sabafly.mailBox.database.ItemCodec;
import net.sabafly.mailBox.mail.IAttachment;
import net.sabafly.mailBox.mail.attachments.CommandAttachment;
import net.sabafly.mailBox.mail.attachments.CurrencyAttachment;
import net.sabafly.mailBox.mail.attachments.ItemAttachment;
import net.sabafly.mailBox.mail.attachments.MessageAttachment;
import net.sabafly.mailBox.module.extension.AttachmentHandler;
import net.sabafly.mailBox.module.extension.ExtensionRegistration;
import net.sabafly.mailBox.module.extension.ModuleExtensions;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.NbtAttachmentContent;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import net.sabafly.mailbox.api.paper.PaperMailItems;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Built-in module that registers the four core {@link AttachmentHandler}
 * implementations ({@code mailbox:item}, {@code mailbox:currency},
 * {@code mailbox:command}, {@code mailbox:message}) into
 * {@link ModuleExtensions}.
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
                .description("Registers built-in item, currency, command, and message attachment handlers")
                .authors(authors)
                .platforms(List.of("paper"))
                .build();
    }

    @Override
    public synchronized void onEnable(ModuleContext context) {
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
        Objects.requireNonNull(extensions, "extensions");
        return List.of(
                extensions.registerAttachmentHandler(new ItemHandler()),
                extensions.registerAttachmentHandler(new CurrencyHandler()),
                extensions.registerAttachmentHandler(new CommandHandler()),
                extensions.registerAttachmentHandler(new MessageHandler())
        );
    }

    private static final class ItemHandler implements AttachmentHandler {
        @Override
        public AttachmentType type() {
            return AttachmentType.ITEM;
        }

        @Override
        public IAttachment<?, ?> deserializeNbt(
                UUID id, String name, boolean received, CompoundBinaryTag payload,
                ItemStack previewItem, @Nullable LocalDateTime receivedTime,
                @Nullable Duration expireDuration, ItemCodec codec) {
            return ItemAttachment.deserializeNbt(
                    id, name, received, payload, previewItem, receivedTime, expireDuration, codec);
        }

        @Override
        public IAttachment<?, ?> deserializeLegacy(
                UUID id, String name, boolean received, byte[] legacyData,
                ItemStack previewItem, @Nullable LocalDateTime receivedTime,
                @Nullable Duration expireDuration, ItemCodec codec) {
            return ItemAttachment.deserialize(
                    id, name, received, legacyData, previewItem, receivedTime, expireDuration, codec);
        }

        @Override
        public CompoundBinaryTag serializeNbt(IAttachment<?, ?> attachment, ItemCodec codec) {
            if (attachment instanceof ItemAttachment item) {
                return item.toNbt(codec);
            }
            return attachment.toNbt();
        }

        @Override
        public @Nullable IAttachment<?, ?> fromApi(Attachment<?> attachment, boolean template) {
            if (attachment.content() instanceof NbtAttachmentContent nbt) {
                ItemStack preview = PaperMailItems.toItemStack(attachment.icon());
                return ItemAttachment.deserializeNbt(
                        UUID.randomUUID(),
                        attachment.name(),
                        false,
                        nbt.value(),
                        preview,
                        template ? null : LocalDateTime.now(),
                        attachment.expireDuration(),
                        ItemCodec.BUKKIT);
            }
            return null;
        }
    }

    private static final class CurrencyHandler implements AttachmentHandler {
        @Override
        public AttachmentType type() {
            return AttachmentType.CURRENCY;
        }

        @Override
        public IAttachment<?, ?> deserializeNbt(
                UUID id, String name, boolean received, CompoundBinaryTag payload,
                ItemStack previewItem, @Nullable LocalDateTime receivedTime,
                @Nullable Duration expireDuration, ItemCodec codec) {
            return CurrencyAttachment.deserializeNbt(
                    id, name, received, payload, previewItem, receivedTime, expireDuration);
        }

        @Override
        public IAttachment<?, ?> deserializeLegacy(
                UUID id, String name, boolean received, byte[] legacyData,
                ItemStack previewItem, @Nullable LocalDateTime receivedTime,
                @Nullable Duration expireDuration, ItemCodec codec) {
            return CurrencyAttachment.deserialize(
                    id, name, received, legacyData, previewItem, receivedTime, expireDuration);
        }

        @Override
        public CompoundBinaryTag serializeNbt(IAttachment<?, ?> attachment, ItemCodec codec) {
            return attachment.toNbt();
        }

        @Override
        public @Nullable IAttachment<?, ?> fromApi(Attachment<?> attachment, boolean template) {
            if (attachment.content() instanceof NbtAttachmentContent nbt) {
                ItemStack preview = PaperMailItems.toItemStack(attachment.icon());
                return CurrencyAttachment.deserializeNbt(
                        UUID.randomUUID(),
                        attachment.name(),
                        false,
                        nbt.value(),
                        preview,
                        template ? null : LocalDateTime.now(),
                        attachment.expireDuration());
            }
            return null;
        }
    }

    private static final class CommandHandler implements AttachmentHandler {
        @Override
        public AttachmentType type() {
            return AttachmentType.COMMAND;
        }

        @Override
        public IAttachment<?, ?> deserializeNbt(
                UUID id, String name, boolean received, CompoundBinaryTag payload,
                ItemStack previewItem, @Nullable LocalDateTime receivedTime,
                @Nullable Duration expireDuration, ItemCodec codec) {
            return CommandAttachment.deserializeNbt(
                    id, name, received, payload, previewItem, receivedTime, expireDuration);
        }

        @Override
        public IAttachment<?, ?> deserializeLegacy(
                UUID id, String name, boolean received, byte[] legacyData,
                ItemStack previewItem, @Nullable LocalDateTime receivedTime,
                @Nullable Duration expireDuration, ItemCodec codec) {
            return CommandAttachment.deserialize(
                    id, name, received, legacyData, previewItem, receivedTime, expireDuration);
        }

        @Override
        public CompoundBinaryTag serializeNbt(IAttachment<?, ?> attachment, ItemCodec codec) {
            return attachment.toNbt();
        }

        @Override
        public @Nullable IAttachment<?, ?> fromApi(Attachment<?> attachment, boolean template) {
            if (attachment.content() instanceof NbtAttachmentContent nbt) {
                ItemStack preview = PaperMailItems.toItemStack(attachment.icon());
                return CommandAttachment.deserializeNbt(
                        UUID.randomUUID(),
                        attachment.name(),
                        false,
                        nbt.value(),
                        preview,
                        template ? null : LocalDateTime.now(),
                        attachment.expireDuration());
            }
            return null;
        }
    }

    private static final class MessageHandler implements AttachmentHandler {
        @Override
        public AttachmentType type() {
            return AttachmentType.MESSAGE;
        }

        @Override
        public IAttachment<?, ?> deserializeNbt(
                UUID id, String name, boolean received, CompoundBinaryTag payload,
                ItemStack previewItem, @Nullable LocalDateTime receivedTime,
                @Nullable Duration expireDuration, ItemCodec codec) {
            return MessageAttachment.deserializeNbt(
                    id, name, received, payload, previewItem, receivedTime, expireDuration);
        }

        @Override
        public IAttachment<?, ?> deserializeLegacy(
                UUID id, String name, boolean received, byte[] legacyData,
                ItemStack previewItem, @Nullable LocalDateTime receivedTime,
                @Nullable Duration expireDuration, ItemCodec codec) {
            return MessageAttachment.deserialize(
                    id, name, received, legacyData, previewItem, receivedTime, expireDuration);
        }

        @Override
        public CompoundBinaryTag serializeNbt(IAttachment<?, ?> attachment, ItemCodec codec) {
            return attachment.toNbt();
        }

        @Override
        public @Nullable IAttachment<?, ?> fromApi(Attachment<?> attachment, boolean template) {
            if (attachment.content() instanceof NbtAttachmentContent nbt) {
                ItemStack preview = PaperMailItems.toItemStack(attachment.icon());
                return MessageAttachment.deserializeNbt(
                        UUID.randomUUID(),
                        attachment.name(),
                        false,
                        nbt.value(),
                        preview,
                        template ? null : LocalDateTime.now(),
                        attachment.expireDuration());
            }
            return null;
        }
    }
}
