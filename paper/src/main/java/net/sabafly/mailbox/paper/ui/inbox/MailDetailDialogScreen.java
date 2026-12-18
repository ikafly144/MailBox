package net.sabafly.mailbox.paper.ui.inbox;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.paper.commands.arguments.MailUserArgumentType;
import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.common.service.MailServiceImpl;
import net.sabafly.mailbox.paper.service.PaperPlayerRuntime;
import net.sabafly.mailbox.paper.ui.compose.ComposeDialogScreen;
import net.sabafly.mailbox.paper.ui.core.DialogClickScope;
import net.sabafly.mailbox.paper.ui.core.ScreenNavigator;
import net.sabafly.mailbox.paper.ui.core.UiComponents;
import net.sabafly.mailbox.paper.ui.core.UiManager;
import net.sabafly.mailbox.paper.ui.dialog.ConfirmDialogScreen;
import net.sabafly.mailbox.paper.ui.dialog.DialogBuilderHelper;
import net.sabafly.mailbox.paper.ui.dialog.DialogScreen;
import net.sabafly.mailbox.common.utils.DateUtils;
import net.sabafly.mailbox.paper.utils.EconomyUtils;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import net.sabafly.mailbox.paper.mail.IAttachment;
import net.sabafly.mailbox.api.attachment.MailAttachment;
import net.sabafly.mailbox.api.paper.PaperMailItems;
import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailUser;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText;
import static net.sabafly.mailbox.paper.MailBoxPaper.config;
import static net.sabafly.mailbox.paper.MailBoxPaper.messages;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public class MailDetailDialogScreen extends DialogScreen {

    private static final int BUTTON_WIDTH = DialogBuilderHelper.DEFAULT_TWO_COL_WIDTH;
    private static final int BODY_WIDTH = DialogBuilderHelper.DEFAULT_BODY_WIDTH;
    private static final int ITEM_DESC_WIDTH = DialogBuilderHelper.DEFAULT_ITEM_DESC_WIDTH;

    private final MailUser owner;
    private final UUID mailId;
    private final MailServiceImpl mailService;
    private Mail currentMail;
    private @Nullable Component statusBanner;
    private boolean markedReadOnOpen = false;

    public MailDetailDialogScreen(
            Player viewer,
            ScreenNavigator navigator,
            MailUser owner,
            Mail initialMail,
            MailServiceImpl mailService) {
        super(viewer, navigator);
        this.owner = Objects.requireNonNull(owner, "owner");
        this.currentMail = Objects.requireNonNull(initialMail, "initialMail");
        this.mailId = initialMail.id();
        this.mailService = Objects.requireNonNull(mailService, "mailService");
    }

    private boolean isOwnerView() {
        return owner.id().equals(viewer.getUniqueId());
    }

    private boolean canManageOthers() {
        return !isOwnerView() && viewer.hasPermission("mailbox.inbox.others.manage");
    }

    @Override
    protected CompletableFuture<Dialog> buildDialog(DialogClickScope clicks) {
        CompletableFuture<Mail> mailFuture;
        if (!markedReadOnOpen) {
            markedReadOnOpen = true;
            if (isOwnerView() && !currentMail.read()) {
                mailFuture = mailService.markRead(mailId, true);
            } else {
                mailFuture = mailService.findById(mailId).thenApply(opt -> opt.orElse(currentMail));
            }
        } else {
            mailFuture = mailService.findById(mailId).thenApply(opt -> opt.orElse(currentMail));
        }

        return mailFuture.thenApply(mail -> {
            this.currentMail = mail;
            return createDialog(mail, clicks);
        });
    }

    private Dialog createDialog(Mail mail, DialogClickScope clicks) {
        Messages msg = messages();
        Config cfg = config();

        List<DialogBody> body = new ArrayList<>();
        if (statusBanner != null) {
            body.add(DialogBody.plainMessage(statusBanner, BODY_WIDTH));
        }

        if (!isOwnerView()) {
            Component idPart = UiComponents.copyableId(mail.id(), msg)
                    .appendSpace()
                    .append(UiComponents.copyBadge(
                            mail.id().toString(),
                            miniMessage().deserialize(msg.inlineCopyAction),
                            miniMessage().deserialize(msg.clickToCopyId)));
            Component statusBase = miniMessage().deserialize(mail.read() ? msg.read : msg.unread);
            Component statusPart = canManageOthers()
                    ? clicks.link(
                            statusBase,
                            miniMessage().deserialize(msg.inlineToggleReadTooltip),
                            () -> toggleAdminRead(mail))
                    : statusBase;
            body.add(DialogBody.plainMessage(
                    miniMessage().deserialize(
                            msg.adminDetailInfoLine,
                            Placeholder.component("id", idPart),
                            Placeholder.unparsed("receiver", owner.name()),
                            Placeholder.component("status", statusPart)),
                    BODY_WIDTH));
        }

        LocalDateTime sent = LocalDateTime.ofInstant(mail.sentAt(), ZoneId.systemDefault());
        boolean canReply = isOwnerView()
                && !mail.sender().id().equals(viewer.getUniqueId())
                && viewer.hasPermission("mailbox.send")
                && MailUserArgumentType.checkPermission(viewer, mail.sender().key());
        Component senderLine = miniMessage().deserialize(
                msg.senderValue,
                Placeholder.parsed("sender", mail.sender().name()));
        if (canReply) {
            senderLine = senderLine.appendSpace().append(clicks.actionBadge(
                    miniMessage().deserialize(msg.replyButton),
                    NamedTextColor.GREEN,
                    miniMessage().deserialize(
                            msg.inlineReplyTooltip,
                            Placeholder.unparsed("sender", mail.sender().name())),
                    () -> openReply(mail)));
        }
        Component headerDesc = senderLine
                .append(Component.newline())
                .append(Component.text(DateUtils.format(sent), NamedTextColor.GRAY));

        body.add(DialogBody.item(UiComponents.senderHead(mail.sender()))
                .description(DialogBody.plainMessage(headerDesc, ITEM_DESC_WIDTH))
                .showTooltip(true)
                .build());

        body.add(DialogBody.plainMessage(miniMessage().deserialize(mail.content()), BODY_WIDTH));

        if (mail.isCod()) {
            Component codComp = UiComponents.codBanner(mail, cfg, msg);
            if (isOwnerView() && mail.isCodPending()) {
                String formattedPrice = EconomyUtils.formatSafe(mail.codPrice());
                codComp = codComp.append(Component.newline())
                        .append(clicks.actionBadge(
                                miniMessage().deserialize(
                                        msg.codPayButton,
                                        Placeholder.unparsed("price", formattedPrice)),
                                NamedTextColor.GOLD,
                                null,
                                () -> confirmCodPay(mail, formattedPrice, msg)))
                        .appendSpace()
                        .append(clicks.actionBadge(
                                miniMessage().deserialize(msg.codRejectButton),
                                NamedTextColor.RED,
                                null,
                                () -> confirmCodReject(mail, msg)));
            } else if (canManageOthers() && mail.isCodPending()) {
                codComp = codComp.append(Component.newline())
                        .append(clicks.actionBadge(
                                miniMessage().deserialize(msg.adminCodCancelReturnButton),
                                NamedTextColor.GOLD,
                                null,
                                () -> confirmCodCancel(mail, true, msg)))
                        .appendSpace()
                        .append(clicks.actionBadge(
                                miniMessage().deserialize(msg.adminCodCancelVoidButton),
                                NamedTextColor.RED,
                                null,
                                () -> confirmCodCancel(mail, false, msg)));
            }
            body.add(DialogBody.plainMessage(codComp, BODY_WIDTH));
        }

        for (MailAttachment<?> attachment : mail.attachments()) {
            Component desc = UiComponents.attachmentDescription(attachment, cfg, msg, mail.codStatus());
            if (isOwnerView() && mail.canClaimAttachments() && attachment.canClaim()) {
                desc = desc.append(Component.newline()).append(clicks.actionBadge(
                        miniMessage().deserialize(msg.inlineClaimAction),
                        NamedTextColor.GREEN,
                        miniMessage().deserialize(
                                msg.inlineClaimTooltip,
                                Placeholder.component("attachment", attachment.displayName())),
                        () -> claimSingleAttachment(mail, attachment)));
            }
            body.add(DialogBody.item(attachment instanceof IAttachment<?, ?> internal ? internal.getPreviewItem() : PaperMailItems.toItemStack(attachment.icon()))
                    .description(DialogBody.plainMessage(desc, ITEM_DESC_WIDTH))
                    .showDecorations(true)
                    .showTooltip(true)
                    .build());
        }

        List<ActionButton> actions = new ArrayList<>();
        if (isOwnerView()) {
            addOwnerActions(actions, mail, msg, clicks);
        } else {
            addOthersInspectionAndAdminActions(actions, mail, msg);
        }

        Component baseTitle = mail.subject().isBlank()
                ? miniMessage().deserialize(msg.emptySubject)
                : plainText().deserialize(mail.subject());
        Component dialogTitle = canManageOthers()
                ? baseTitle.appendSpace().append(miniMessage().deserialize(msg.adminModeBadge))
                : baseTitle;

        ActionButton exitButton = DialogBuilderHelper.button(
                miniMessage().deserialize(msg.backToInboxButton),
                (_, _) -> navigator.pop());

        return Dialog.create(factory -> factory.empty()
                .base(DialogBuilderHelper.base(dialogTitle, true)
                        .body(body)
                        .build())
                .type(DialogBuilderHelper.multiActionOrNotice(actions, exitButton, 2)));
    }

    private void openReply(Mail mail) {
        String replySubject = mail.subject().startsWith("Re: ")
                ? mail.subject()
                : mail.subject().isBlank()
                        ? "Re:"
                        : "Re: " + mail.subject();
        navigator.push(ComposeDialogScreen.forReply(
                viewer,
                navigator,
                mailService,
                MailBoxPaper.api().users(),
                mail.sender().key().asMinimalString(),
                replySubject,
                mail.id()));
    }

    private void claimSingleAttachment(Mail mail, MailAttachment<?> attachment) {
        mailService.claimAttachment(viewer.getUniqueId(), mail.id(), attachment.id())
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

    private void toggleAdminRead(Mail mail) {
        boolean nextReadState = !mail.read();
        mailService.adminSetRead(PaperPlayerRuntime.actorLabel(viewer), mail.id(), nextReadState)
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

    private void confirmCodPay(Mail mail, String formattedPrice, Messages msg) {
        navigator.push(new ConfirmDialogScreen(
                viewer,
                navigator,
                miniMessage().deserialize(msg.codPayConfirmTitle),
                miniMessage().deserialize(
                        msg.codPayConfirmContent,
                        Placeholder.unparsed("price", formattedPrice),
                        Placeholder.component("mail_title", mailSubjectComponent(mail, msg))),
                () -> mailService.payCod(viewer.getUniqueId(), mail.id())
                        .whenComplete((_, err) -> ThreadUtils.runSync(viewer, () -> {
                            if (err != null) {
                                this.statusBanner = Component.text(UiManager.describeError(err), NamedTextColor.RED);
                            } else {
                                this.statusBanner = miniMessage().deserialize(
                                        msg.codPaySuccess,
                                        Placeholder.unparsed("price", formattedPrice));
                            }
                            navigator.pop();
                        }))));
    }

    private void confirmCodReject(Mail mail, Messages msg) {
        navigator.push(new ConfirmDialogScreen(
                viewer,
                navigator,
                miniMessage().deserialize(msg.codRejectConfirmTitle),
                miniMessage().deserialize(
                        msg.codRejectConfirmContent,
                        Placeholder.component("mail_title", mailSubjectComponent(mail, msg))),
                () -> mailService.rejectCod(viewer.getUniqueId(), mail.id())
                        .whenComplete((_, err) -> ThreadUtils.runSync(viewer, () -> {
                            if (err != null) {
                                this.statusBanner = Component.text(UiManager.describeError(err), NamedTextColor.RED);
                            } else {
                                this.statusBanner = miniMessage().deserialize(msg.codRejectSuccess);
                            }
                            navigator.pop();
                        }))));
    }

    private void addOwnerActions(List<ActionButton> actions, Mail mail, Messages msg, DialogClickScope clicks) {
        if (mail.hasClaimableAttachments()) {
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.claimAllButton),
                    BUTTON_WIDTH,
                    (_, _) -> {
                        if (!clicks.tryConsume()) {
                            return;
                        }
                        mailService.claimAllAttachments(viewer.getUniqueId(), List.of(mail.id()))
                                .whenComplete((result, err) -> ThreadUtils.runSync(viewer, () -> {
                                    if (err != null) {
                                        this.statusBanner = Component.text(UiManager.describeError(err),
                                                NamedTextColor.RED);
                                    } else {
                                        this.statusBanner = miniMessage().deserialize(
                                                msg.inboxBulkClaimResult,
                                                Placeholder.parsed("claimed",
                                                        String.valueOf(result.attachmentsClaimed())),
                                                Placeholder.parsed("mails", String.valueOf(result.mailsAffected())),
                                                Placeholder.parsed("skipped",
                                                        String.valueOf(result.attachmentsSkipped())));
                                    }
                                    if (navigator.current().orElse(null) == this) {
                                        refresh();
                                    }
                                }));
                    }));
        }

        actions.add(DialogBuilderHelper.button(
                miniMessage().deserialize(msg.markUnreadButton),
                BUTTON_WIDTH,
                (_, _) -> mailService.markRead(mail.id(), false)
                        .whenComplete((_, err) -> ThreadUtils.runSync(viewer, () -> {
                            if (err != null) {
                                this.statusBanner = Component.text(UiManager.describeError(err),
                                        NamedTextColor.RED);
                                refresh();
                            } else {
                                navigator.pop();
                            }
                        }))));

        actions.add(DialogBuilderHelper.button(
                miniMessage().deserialize(msg.delete),
                BUTTON_WIDTH,
                (_, _) -> {
                    if (mail.isCodPending()) {
                        this.statusBanner = miniMessage().deserialize(msg.deleteCodPendingWarning);
                        refresh();
                        return;
                    }
                    if (mail.hasUnclaimedAttachments()) {
                        this.statusBanner = miniMessage().deserialize(msg.deleteHasUnclaimedWarning);
                        refresh();
                        return;
                    }
                    navigator.push(new ConfirmDialogScreen(
                            viewer,
                            navigator,
                            miniMessage().deserialize(msg.deleteMailConfirmTitle),
                            miniMessage().deserialize(
                                    msg.deleteMailConfirmContent,
                                    Placeholder.component("mail_title", mailSubjectComponent(mail, msg))),
                            () -> mailService.delete(mail.id(), false)
                                    .whenComplete((_, err) -> ThreadUtils.runSync(viewer, () -> {
                                        if (err != null) {
                                            this.statusBanner = Component.text(UiManager.describeError(err),
                                                    NamedTextColor.RED);
                                            navigator.pop();
                                        } else {
                                            navigator.pop(2);
                                        }
                                    }))));
                }));
    }

    private void addOthersInspectionAndAdminActions(List<ActionButton> actions, Mail mail, Messages msg) {
        boolean manage = canManageOthers();
        actions.add(DialogBuilderHelper.button(
                miniMessage().deserialize(
                        msg.adminInspectMetadataButton,
                        Placeholder.parsed("count", String.valueOf(mail.metadata().size()))),
                BUTTON_WIDTH,
                (_, _) -> navigator.push(new AdminMailMetadataDialogScreen(
                        viewer, navigator, mail.id(), mailService, manage))));

        if (!manage) {
            return;
        }

        actions.add(DialogBuilderHelper.button(
                miniMessage().deserialize(msg.adminEditMailButton),
                BUTTON_WIDTH,
                (_, _) -> navigator.push(new AdminEditMailDialogScreen(
                        viewer, navigator, mail, mailService))));

        if (!mail.attachments().isEmpty()) {
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(
                            msg.adminManageAttachmentsButton,
                            Placeholder.parsed("count", String.valueOf(mail.attachments().size()))),
                    BUTTON_WIDTH,
                    (_, _) -> navigator.push(new AdminAttachmentManageDialogScreen(
                            viewer, navigator, owner, mail.id(), mailService))));
        }

        boolean hasProtectedContents = mail.isCodPending() || mail.hasUnclaimedAttachments();
        actions.add(DialogBuilderHelper.button(
                miniMessage().deserialize(msg.adminForceDeleteButton),
                BUTTON_WIDTH,
                (_, _) -> navigator.push(new ConfirmDialogScreen(
                        viewer,
                        navigator,
                        miniMessage().deserialize(msg.adminForceDeleteConfirmTitle),
                        miniMessage().deserialize(
                                hasProtectedContents
                                        ? msg.adminForceDeleteWarningConfirmContent
                                        : msg.adminForceDeleteConfirmContent,
                                Placeholder.component("mail_title", mailSubjectComponent(mail, msg))),
                        () -> mailService.adminDelete(PaperPlayerRuntime.actorLabel(viewer), mail.id(), true)
                                .whenComplete((_, err) -> ThreadUtils.runSync(viewer, () -> {
                                    if (err != null) {
                                        this.statusBanner = Component.text(UiManager.describeError(err),
                                                NamedTextColor.RED);
                                        navigator.pop();
                                    } else {
                                        navigator.pop(2);
                                    }
                                }))))));
    }

    private void confirmCodCancel(Mail mail, boolean returnToSender, Messages msg) {
        Component confirmTitle = miniMessage().deserialize(
                returnToSender ? msg.adminCodCancelReturnConfirmTitle : msg.adminCodCancelVoidConfirmTitle);
        Component confirmContent = miniMessage().deserialize(
                returnToSender ? msg.adminCodCancelReturnConfirmContent : msg.adminCodCancelVoidConfirmContent,
                Placeholder.component("mail_title", mailSubjectComponent(mail, msg)));
        String successMessage = returnToSender ? msg.adminCodCancelReturnSuccess : msg.adminCodCancelVoidSuccess;
        navigator.push(new ConfirmDialogScreen(
                viewer,
                navigator,
                confirmTitle,
                confirmContent,
                () -> mailService.adminForceCancelCod(PaperPlayerRuntime.actorLabel(viewer), mail.id(), returnToSender)
                        .whenComplete((_, err) -> {
                            if (err != null) {
                                this.statusBanner = Component.text(UiManager.describeError(err),
                                        NamedTextColor.RED);
                            } else {
                                this.statusBanner = miniMessage().deserialize(successMessage);
                            }
                            navigator.pop();
                        })));
    }

    private static Component mailSubjectComponent(Mail mail, Messages msg) {
        return mail.subject().isBlank()
                ? miniMessage().deserialize(msg.emptySubject)
                : plainText().deserialize(mail.subject());
    }
}
