package net.sabafly.mailbox.paper.module.builtin.attachments;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import net.sabafly.mailbox.api.module.ModulePhase;
import net.sabafly.mailbox.common.module.extension.ExtensionRegistration;
import net.sabafly.mailbox.common.module.extension.ModuleExtensions;
import net.sabafly.mailbox.paper.database.ItemCodec;
import net.sabafly.mailbox.paper.mail.IAttachment;
import net.sabafly.mailbox.paper.mail.attachments.CommandAttachment;
import net.sabafly.mailbox.paper.mail.attachments.CurrencyAttachment;
import net.sabafly.mailbox.paper.mail.attachments.ItemAttachment;
import net.sabafly.mailbox.paper.mail.attachments.MessageAttachment;
import net.sabafly.mailbox.paper.module.extension.PaperAttachmentHandler;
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
 * Built-in module that registers the four core {@link PaperAttachmentHandler}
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
        Objects.requireNonNull(extensions, "extensions");
        return List.of(
                extensions.registerAttachmentHandler(new ItemHandler()),
                extensions.registerAttachmentHandler(new CurrencyHandler()),
                extensions.registerAttachmentHandler(new CommandHandler()),
                extensions.registerAttachmentHandler(new MessageHandler())
        );
    }

    private static final class ItemHandler implements PaperAttachmentHandler {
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
    }

    private static final class CurrencyHandler implements PaperAttachmentHandler {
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
    }

    private static final class CommandHandler implements PaperAttachmentHandler {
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
    }

    private static final class MessageHandler implements PaperAttachmentHandler {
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
    }
}
