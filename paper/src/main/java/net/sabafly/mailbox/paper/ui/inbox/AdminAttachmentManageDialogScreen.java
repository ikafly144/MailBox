package net.sabafly.mailbox.paper.ui.inbox;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.common.service.MailServiceImpl;
import net.sabafly.mailbox.paper.service.PaperPlayerRuntime;
import net.sabafly.mailbox.paper.ui.core.DialogClickScope;
import net.sabafly.mailbox.paper.ui.core.ScreenNavigator;
import net.sabafly.mailbox.paper.ui.core.UiComponents;
import net.sabafly.mailbox.paper.ui.core.UiManager;
import net.sabafly.mailbox.paper.ui.dialog.ConfirmDialogScreen;
import net.sabafly.mailbox.paper.ui.dialog.DialogBuilderHelper;
import net.sabafly.mailbox.paper.ui.dialog.DialogScreen;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import net.sabafly.mailbox.paper.mail.IAttachment;
import net.sabafly.mailbox.api.attachment.MailAttachment;
import net.sabafly.mailbox.api.paper.PaperMailItems;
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
import static net.sabafly.mailbox.paper.MailBoxPaper.config;
import static net.sabafly.mailbox.paper.MailBoxPaper.messages;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public class AdminAttachmentManageDialogScreen extends DialogScreen {

    private static final int BUTTON_WIDTH = DialogBuilderHelper.DEFAULT_TWO_COL_WIDTH;
    private static final int BODY_WIDTH = DialogBuilderHelper.DEFAULT_BODY_WIDTH;
    private static final int ITEM_DESC_WIDTH = DialogBuilderHelper.DEFAULT_ITEM_DESC_WIDTH;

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
    protected CompletableFuture<Dialog> buildDialog(DialogClickScope clicks) {
        return mailService.findById(mailId)
                .thenApply(opt -> opt.orElseThrow(() -> MailException.mailNotFound(mailId)))
                .thenApply(mail -> createDialog(mail, clicks));
    }

    private Dialog createDialog(Mail mail, DialogClickScope clicks) {
        Messages msg = messages();
        Config cfg = config();

        List<DialogBody> body = new ArrayList<>();
        if (statusBanner != null) {
            body.add(DialogBody.plainMessage(statusBanner, BODY_WIDTH));
        }

        if (mail.isCodPending()) {
            body.add(DialogBody.plainMessage(UiComponents.codBanner(mail, cfg, msg), BODY_WIDTH));
        }

        for (MailAttachment<?> attachment : mail.attachments()) {
            List<Component> inlineBadges = new ArrayList<>();
            if (mail.canClaimAttachments() && attachment.canClaim()) {
                inlineBadges.add(clicks.actionBadge(
                        miniMessage().deserialize(msg.inlineConfiscateAction),
                        NamedTextColor.GOLD,
                        miniMessage().deserialize(
                                msg.adminClaimAttachmentButton,
                                Placeholder.component("attachment", attachment.displayName())),
                        () -> confiscateAttachment(mail, attachment)));
            }
            if (attachment.claimed() || attachment.expired()) {
                inlineBadges.add(clicks.actionBadge(
                        miniMessage().deserialize(msg.inlineResetAction),
                        NamedTextColor.AQUA,
                        miniMessage().deserialize(
                                msg.adminResetAttachmentButton,
                                Placeholder.component("attachment", attachment.displayName())),
                        () -> resetAttachment(mail, attachment, msg)));
            }
            inlineBadges.add(clicks.actionBadge(
                    miniMessage().deserialize(msg.inlineRemoveAction),
                    NamedTextColor.RED,
                    miniMessage().deserialize(
                            msg.adminRemoveAttachmentButton,
                            Placeholder.component("attachment", attachment.displayName())),
                    () -> confirmRemoveAttachment(mail, attachment, msg)));

            Component desc = UiComponents.attachmentDescription(attachment, cfg, msg, mail.codStatus())
                    .append(Component.newline())
                    .append(Component.text("ID: ", NamedTextColor.GRAY))
                    .append(UiComponents.copyableId(attachment.id(), msg))
                    .append(Component.newline())
                    .append(Component.join(JoinConfiguration.spaces(), inlineBadges));
            body.add(DialogBody.item(attachment instanceof IAttachment<?, ?> internal ? internal.getPreviewItem() : PaperMailItems.toItemStack(attachment.icon()))
                    .description(DialogBody.plainMessage(desc, ITEM_DESC_WIDTH))
                    .showDecorations(true)
                    .showTooltip(true)
                    .build());
        }

        List<ActionButton> actions = new ArrayList<>();
        if (!mail.attachments().isEmpty()) {
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.adminResetAllAttachmentsButton),
                    BUTTON_WIDTH,
                    (_, _) -> mailService.adminResetAllAttachments(PaperPlayerRuntime.actorLabel(viewer), mail.id())
                            .whenComplete((_, err) -> ThreadUtils.runSync(viewer, () -> {
                                if (err != null) {
                                    this.statusBanner = Component.text(UiManager.describeError(err),
                                            NamedTextColor.RED);
                                } else {
                                    this.statusBanner = miniMessage().deserialize(msg.adminResetAllAttachmentsSuccess);
                                }
                                refresh();
                            }))));

            if (mail.hasClaimableAttachments()) {
                actions.add(DialogBuilderHelper.button(
                        miniMessage().deserialize(msg.adminClaimAllAttachmentsButton),
                        BUTTON_WIDTH,
                        (_, _) -> navigator.push(new ConfirmDialogScreen(
                                viewer,
                                navigator,
                                miniMessage().deserialize(msg.adminClaimAllAttachmentsConfirmTitle),
                                miniMessage().deserialize(msg.adminClaimAllAttachmentsConfirmContent),
                                () -> mailService.adminClaimAllAttachments(viewer.getUniqueId(), owner, List.of(mail.id()))
                                        .whenComplete((result, err) -> ThreadUtils.runSync(viewer, () -> {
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
                                        }))))));
            }
        }

        ActionButton exitButton = DialogBuilderHelper.button(
                miniMessage().deserialize(msg.backButton),
                (_, _) -> navigator.pop());

        return Dialog.create(factory -> factory.empty()
                .base(DialogBuilderHelper.base(miniMessage().deserialize(msg.adminManageAttachmentsTitle), true)
                        .body(body)
                        .build())
                .type(DialogBuilderHelper.multiActionOrNotice(actions, exitButton, 2)));
    }

    private void confiscateAttachment(Mail mail, MailAttachment<?> attachment) {
        mailService.adminClaimAttachment(viewer.getUniqueId(), mail.id(), attachment.id())
                .whenComplete((_, err) -> ThreadUtils.runSync(viewer, () -> {
                    if (err != null) {
                        this.statusBanner = Component.text(UiManager.describeError(err), NamedTextColor.RED);
                    } else {
                        this.statusBanner = null;
                    }
                    if (navigator.current().orElse(null) == this) {
                        refresh();
                    }
                }));
    }

    private void resetAttachment(Mail mail, MailAttachment<?> attachment, Messages msg) {
        mailService.adminResetAttachment(
                PaperPlayerRuntime.actorLabel(viewer), mail.id(), attachment.id(), null)
                .whenComplete((_, err) -> ThreadUtils.runSync(viewer, () -> {
                    if (err != null) {
                        this.statusBanner = Component.text(UiManager.describeError(err), NamedTextColor.RED);
                    } else {
                        this.statusBanner = miniMessage().deserialize(
                                msg.adminResetAttachmentSuccess,
                                Placeholder.component("attachment", attachment.displayName()));
                    }
                    refresh();
                }));
    }

    private void confirmRemoveAttachment(Mail mail, MailAttachment<?> attachment, Messages msg) {
        navigator.push(new ConfirmDialogScreen(
                viewer,
                navigator,
                miniMessage().deserialize(msg.adminRemoveAttachmentConfirmTitle),
                miniMessage().deserialize(
                        msg.adminRemoveAttachmentConfirmContent,
                        Placeholder.component("attachment", attachment.displayName())),
                () -> mailService.adminRemoveAttachment(
                        PaperPlayerRuntime.actorLabel(viewer), mail.id(), attachment.id())
                        .whenComplete((_, err) -> ThreadUtils.runSync(viewer, () -> {
                            if (err != null) {
                                this.statusBanner = Component.text(UiManager.describeError(err), NamedTextColor.RED);
                            } else {
                                this.statusBanner = miniMessage().deserialize(
                                        msg.adminRemoveAttachmentSuccess,
                                        Placeholder.component("attachment", attachment.displayName()));
                            }
                            navigator.pop();
                        }))));
    }
}
