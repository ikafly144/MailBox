package net.sabafly.mailbox.common.module.builtin.attachments;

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
import net.sabafly.mailbox.common.mail.attachments.CommonCommandAttachment;
import net.sabafly.mailbox.common.mail.attachments.CommonCurrencyAttachment;
import net.sabafly.mailbox.common.mail.attachments.CommonMessageAttachment;
import net.sabafly.mailbox.common.module.extension.ExtensionRegistration;
import net.sabafly.mailbox.common.module.extension.ModuleExtensions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Platform-independent built-in module that registers the three core non-item
 * {@link AttachmentHandler} implementations ({@code mailbox:currency},
 * {@code mailbox:command}, {@code mailbox:message}) into {@link ModuleExtensions}.
 */
@NullMarked
public final class CommonBuiltinAttachmentsModule implements MailBoxModule {

    public static final String ID = "common-builtin-attachments";

    private final ModuleExtensions extensions;
    private final List<ExtensionRegistration> registrations = new ArrayList<>();

    public CommonBuiltinAttachmentsModule(ModuleExtensions extensions) {
        this.extensions = Objects.requireNonNull(extensions, "extensions");
    }

    public static ModuleDescriptor descriptor(String version, List<String> authors) {
        return ModuleDescriptor.builder(ID, "Common Built-in Attachments", version)
                .description("Registers platform-independent currency, command, and message attachment handlers")
                .authors(authors)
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
                extensions.registerAttachmentHandler(new CurrencyHandler()),
                extensions.registerAttachmentHandler(new CommandHandler()),
                extensions.registerAttachmentHandler(new MessageHandler())
        );
    }

    private static final class CurrencyHandler implements AttachmentHandler {
        @Override
        public AttachmentType type() {
            return AttachmentType.CURRENCY;
        }

        @Override
        public Attachment<?> deserializeNbt(
                UUID id, String name, boolean received, CompoundBinaryTag payload,
                @Nullable MailItem previewIcon, @Nullable LocalDateTime receivedTime,
                @Nullable Duration expireDuration) {
            AttachmentIcon icon = AttachmentIcon.fromNullable(previewIcon);
            return CommonCurrencyAttachment.deserializeNbt(id, name, received, payload, icon, receivedTime, expireDuration);
        }

        @Override
        public Attachment<?> deserializeLegacy(
                UUID id, String name, boolean received, byte[] legacyData,
                @Nullable MailItem previewIcon, @Nullable LocalDateTime receivedTime,
                @Nullable Duration expireDuration) {
            return CommonCurrencyAttachment.deserialize(
                    id, name, received, legacyData, AttachmentIcon.fromNullable(previewIcon), receivedTime, expireDuration);
        }

        @Override
        public boolean claim(UUID playerId, Attachment<?> attachment) {
            if (attachment instanceof CommonCurrencyAttachment currency) {
                currency.apply(playerId);
                return true;
            }
            return false;
        }
    }

    private static final class CommandHandler implements AttachmentHandler {
        @Override
        public AttachmentType type() {
            return AttachmentType.COMMAND;
        }

        @Override
        public Attachment<?> deserializeNbt(
                UUID id, String name, boolean received, CompoundBinaryTag payload,
                @Nullable MailItem previewIcon, @Nullable LocalDateTime receivedTime,
                @Nullable Duration expireDuration) {
            AttachmentIcon icon = AttachmentIcon.fromNullable(previewIcon);
            return CommonCommandAttachment.deserializeNbt(id, name, received, payload, icon, receivedTime, expireDuration);
        }

        @Override
        public Attachment<?> deserializeLegacy(
                UUID id, String name, boolean received, byte[] legacyData,
                @Nullable MailItem previewIcon, @Nullable LocalDateTime receivedTime,
                @Nullable Duration expireDuration) {
            return CommonCommandAttachment.deserialize(
                    id, name, received, legacyData, AttachmentIcon.fromNullable(previewIcon), receivedTime, expireDuration);
        }

        @Override
        public boolean claim(UUID playerId, Attachment<?> attachment) {
            if (attachment instanceof CommonCommandAttachment command) {
                command.apply(playerId);
                return true;
            }
            return false;
        }
    }

    private static final class MessageHandler implements AttachmentHandler {
        @Override
        public AttachmentType type() {
            return AttachmentType.MESSAGE;
        }

        @Override
        public Attachment<?> deserializeNbt(
                UUID id, String name, boolean received, CompoundBinaryTag payload,
                @Nullable MailItem previewIcon, @Nullable LocalDateTime receivedTime,
                @Nullable Duration expireDuration) {
            AttachmentIcon icon = AttachmentIcon.fromNullable(previewIcon);
            return CommonMessageAttachment.deserializeNbt(id, name, received, payload, icon, receivedTime, expireDuration);
        }

        @Override
        public Attachment<?> deserializeLegacy(
                UUID id, String name, boolean received, byte[] legacyData,
                @Nullable MailItem previewIcon, @Nullable LocalDateTime receivedTime,
                @Nullable Duration expireDuration) {
            return CommonMessageAttachment.deserialize(
                    id, name, received, legacyData, AttachmentIcon.fromNullable(previewIcon), receivedTime, expireDuration);
        }

        @Override
        public boolean claim(UUID playerId, Attachment<?> attachment) {
            if (attachment instanceof CommonMessageAttachment message) {
                message.apply(playerId);
                return true;
            }
            return false;
        }
    }
}
