package net.sabafly.mailBox.ui.inbox;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.sabafly.mailBox.configuration.Config;
import net.sabafly.mailBox.configuration.Messages;
import net.sabafly.mailBox.service.MailServiceImpl;
import net.sabafly.mailBox.ui.core.ScreenNavigator;
import net.sabafly.mailBox.ui.core.UiComponents;
import net.sabafly.mailBox.ui.core.UiManager;
import net.sabafly.mailBox.ui.dialog.ConfirmDialogScreen;
import net.sabafly.mailBox.ui.dialog.DialogBuilderHelper;
import net.sabafly.mailBox.ui.dialog.DialogScreen;
import net.sabafly.mailbox.api.attachment.MailAttachment;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailUser;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.sabafly.mailBox.MailBox.config;
import static net.sabafly.mailBox.MailBox.messages;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public class AdminAttachmentManageDialogScreen extends DialogScreen {

    private static final int BUTTON_WIDTH = DialogBuilderHelper.DEFAULT_TWO_COL_WIDTH;

    private final MailUser owner;
    private final UUID mailId;
    private final MailServiceImpl mailService;
    private @Nullable Component statusBanner;

    public AdminAttachmentManageDialogScreen(
            Player viewer,
            ScreenNavigator navigator,
            MailUser owner,
            UUID mailId,
            MailServiceImpl mailService) {
        super(viewer, navigator);
        this.owner = Objects.requireNonNull(owner, "owner");
        this.mailId = Objects.requireNonNull(mailId, "mailId");
        this.mailService = Objects.requireNonNull(mailService, "mailService");
    }

    @Override
    protected CompletableFuture<Dialog> buildDialog() {
        return mailService.findById(mailId)
                .thenApply(opt -> opt.orElseThrow(() -> MailException.mailNotFound(mailId)))
                .thenApply(this::createDialog);
    }

    private Dialog createDialog(Mail mail) {
        Messages msg = messages();
        Config cfg = config();

        List<DialogBody> body = new ArrayList<>();
        if (statusBanner != null) {
            body.add(DialogBody.plainMessage(statusBanner, 320));
        }

        if (mail.isCodPending()) {
            body.add(DialogBody.plainMessage(UiComponents.codBanner(mail, cfg, msg), 320));
        }

        for (MailAttachment<?> attachment : mail.attachments()) {
            Component desc = UiComponents.attachmentDescription(attachment, cfg, msg, mail.codStatus())
                    .append(Component.newline())
                    .append(Component.text("ID: ", NamedTextColor.GRAY))
                    .append(UiComponents.copyableId(attachment.id(), msg));
            body.add(DialogBody.item(attachment.icon())
                    .description(DialogBody.plainMessage(desc, 260))
                    .showDecorations(true)
                    .showTooltip(true)
                    .build());
        }

        List<ActionButton> actions = new ArrayList<>();
        if (!mail.attachments().isEmpty()) {
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.adminResetAllAttachmentsButton),
                    BUTTON_WIDTH,
                    (_, _) -> mailService.adminResetAllAttachments(MailServiceImpl.actorLabel(viewer), mail.id())
                            .whenComplete((_, err) -> {
                                if (err != null) {
                                    this.statusBanner = Component.text(UiManager.describeError(err),
                                            NamedTextColor.RED);
                                } else {
                                    this.statusBanner = miniMessage().deserialize(msg.adminResetAllAttachmentsSuccess);
                                }
                                refresh();
                            })));

            if (mail.canClaimAttachments() && mail.hasUnclaimedAttachments()) {
                actions.add(DialogBuilderHelper.button(
                        miniMessage().deserialize(msg.adminClaimAllAttachmentsButton),
                        BUTTON_WIDTH,
                        (_, _) -> navigator.push(new ConfirmDialogScreen(
                                viewer,
                                navigator,
                                miniMessage().deserialize(msg.adminClaimAllAttachmentsConfirmTitle),
                                miniMessage().deserialize(msg.adminClaimAllAttachmentsConfirmContent),
                                () -> mailService.adminClaimAllAttachments(viewer, owner, List.of(mail.id()))
                                        .whenComplete((result, err) -> {
                                            if (err != null) {
                                                this.statusBanner = Component.text(UiManager.describeError(err),
                                                        NamedTextColor.RED);
                                            } else {
                                                this.statusBanner = miniMessage().deserialize(
                                                        msg.inboxBulkClaimResult,
                                                        Placeholder.parsed("claimed",
                                                                String.valueOf(result.attachmentsClaimed())),
                                                        Placeholder.parsed("mails",
                                                                String.valueOf(result.mailsAffected())),
                                                        Placeholder.parsed("skipped",
                                                                String.valueOf(result.attachmentsSkipped())));
                                            }
                                            navigator.pop();
                                        })))));
            }
        }

        for (MailAttachment<?> attachment : mail.attachments()) {
            if (mail.canClaimAttachments() && attachment.canClaim()) {
                actions.add(DialogBuilderHelper.button(
                        miniMessage().deserialize(
                                msg.adminClaimAttachmentButton,
                                Placeholder.component("attachment", attachment.displayName())),
                        BUTTON_WIDTH,
                        (_, _) -> mailService.adminClaimAttachment(viewer, mail.id(), attachment.id())
                                .whenComplete((_, err) -> {
                                    if (err != null) {
                                        this.statusBanner = Component.text(UiManager.describeError(err),
                                                NamedTextColor.RED);
                                    } else {
                                        this.statusBanner = null;
                                    }
                                    if (navigator.current().orElse(null) == this) {
                                        refresh();
                                    }
                                })));
            }

            if (attachment.claimed() || attachment.expired()) {
                actions.add(DialogBuilderHelper.button(
                        miniMessage().deserialize(
                                msg.adminResetAttachmentButton,
                                Placeholder.component("attachment", attachment.displayName())),
                        BUTTON_WIDTH,
                        (_, _) -> mailService.adminResetAttachment(
                                MailServiceImpl.actorLabel(viewer), mail.id(), attachment.id(), null)
                                .whenComplete((_, err) -> {
                                    if (err != null) {
                                        this.statusBanner = Component.text(UiManager.describeError(err),
                                                NamedTextColor.RED);
                                    } else {
                                        this.statusBanner = miniMessage().deserialize(
                                                msg.adminResetAttachmentSuccess,
                                                Placeholder.component("attachment", attachment.displayName()));
                                    }
                                    refresh();
                                })));
            }

            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(
                            msg.adminRemoveAttachmentButton,
                            Placeholder.component("attachment", attachment.displayName())),
                    BUTTON_WIDTH,
                    (_, _) -> navigator.push(new ConfirmDialogScreen(
                            viewer,
                            navigator,
                            miniMessage().deserialize(msg.adminRemoveAttachmentConfirmTitle),
                            miniMessage().deserialize(
                                    msg.adminRemoveAttachmentConfirmContent,
                                    Placeholder.component("attachment", attachment.displayName())),
                            () -> mailService.adminRemoveAttachment(
                                    MailServiceImpl.actorLabel(viewer), mail.id(), attachment.id())
                                    .whenComplete((_, err) -> {
                                        if (err != null) {
                                            this.statusBanner = Component.text(UiManager.describeError(err),
                                                    NamedTextColor.RED);
                                        } else {
                                            this.statusBanner = miniMessage().deserialize(
                                                    msg.adminRemoveAttachmentSuccess,
                                                    Placeholder.component("attachment", attachment.displayName()));
                                        }
                                        navigator.pop();
                                    })))));
        }

        return Dialog.create(factory -> factory.empty()
                .base(DialogBase.builder(miniMessage().deserialize(msg.adminManageAttachmentsTitle))
                        .canCloseWithEscape(true)
                        .body(body)
                        .build())
                .type(DialogType.multiAction(actions)
                        .columns(2)
                        .exitAction(DialogBuilderHelper.button(
                                miniMessage().deserialize(msg.backButton),
                                (_, _) -> navigator.pop()))
                        .build()));
    }
}
