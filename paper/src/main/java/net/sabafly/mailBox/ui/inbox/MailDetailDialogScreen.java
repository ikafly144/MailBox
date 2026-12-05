package net.sabafly.mailBox.ui.inbox;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.sabafly.mailBox.MailBox;
import net.sabafly.mailBox.commands.arguments.MailUserArgumentType;
import net.sabafly.mailBox.configuration.Config;
import net.sabafly.mailBox.configuration.Messages;
import net.sabafly.mailBox.service.MailServiceImpl;
import net.sabafly.mailBox.ui.compose.ComposeDialogScreen;
import net.sabafly.mailBox.ui.core.ScreenNavigator;
import net.sabafly.mailBox.ui.core.UiComponents;
import net.sabafly.mailBox.ui.core.UiManager;
import net.sabafly.mailBox.ui.dialog.ConfirmDialogScreen;
import net.sabafly.mailBox.ui.dialog.DialogBuilderHelper;
import net.sabafly.mailBox.ui.dialog.DialogScreen;
import net.sabafly.mailBox.utils.DateUtils;
import net.sabafly.mailBox.utils.EconomyUtils;
import net.sabafly.mailbox.api.attachment.MailAttachment;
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
import static net.sabafly.mailBox.MailBox.config;
import static net.sabafly.mailBox.MailBox.messages;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public class MailDetailDialogScreen extends DialogScreen {

    private static final int BUTTON_WIDTH = DialogBuilderHelper.DEFAULT_TWO_COL_WIDTH;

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

    @Override
    protected CompletableFuture<Dialog> buildDialog() {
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
            return createDialog(mail);
        });
    }

    private Dialog createDialog(Mail mail) {
        Messages msg = messages();
        Config cfg = config();

        List<DialogBody> body = new ArrayList<>();
        if (statusBanner != null) {
            body.add(DialogBody.plainMessage(statusBanner, 320));
        }

        LocalDateTime sent = LocalDateTime.ofInstant(mail.sentAt(), ZoneId.systemDefault());
        Component headerDesc = miniMessage().deserialize(
                msg.senderValue,
                Placeholder.parsed("sender", mail.sender().name())).append(Component.newline())
                .append(Component.text(DateUtils.format(sent), NamedTextColor.GRAY));

        body.add(DialogBody.item(UiComponents.senderHead(mail.sender()))
                .description(DialogBody.plainMessage(headerDesc, 260))
                .showTooltip(true)
                .build());

        body.add(DialogBody.plainMessage(miniMessage().deserialize(mail.content()), 320));

        if (mail.isCod()) {
            body.add(DialogBody.plainMessage(UiComponents.codBanner(mail, cfg, msg), 320));
        }

        for (MailAttachment<?> attachment : mail.attachments()) {
            body.add(DialogBody.item(attachment.icon())
                    .description(DialogBody.plainMessage(
                            UiComponents.attachmentDescription(attachment, cfg, msg, mail.codStatus()),
                            260))
                    .showDecorations(true)
                    .showTooltip(true)
                    .build());
        }

        List<ActionButton> actions = new ArrayList<>();
        if (isOwnerView()) {
            if (mail.isCodPending()) {
                String formattedPrice = EconomyUtils.formatSafe(mail.codPrice());
                actions.add(DialogBuilderHelper.button(
                        miniMessage().deserialize(
                                msg.codPayButton,
                                Placeholder.unparsed("price", formattedPrice)),
                        BUTTON_WIDTH,
                        (_, _) -> navigator.push(new ConfirmDialogScreen(
                                viewer,
                                navigator,
                                miniMessage().deserialize(msg.codPayConfirmTitle),
                                miniMessage().deserialize(
                                        msg.codPayConfirmContent,
                                        Placeholder.unparsed("price", formattedPrice),
                                        Placeholder.component("mail_title", mail.subject().isBlank()
                                                ? miniMessage().deserialize(msg.emptySubject)
                                                : plainText().deserialize(mail.subject()))),
                                () -> mailService.payCod(viewer, mail.id())
                                        .whenComplete((_, err) -> {
                                            if (err != null) {
                                                this.statusBanner = Component.text(UiManager.describeError(err),
                                                        NamedTextColor.RED);
                                            } else {
                                                this.statusBanner = miniMessage().deserialize(
                                                        msg.codPaySuccess,
                                                        Placeholder.unparsed("price", formattedPrice));
                                            }
                                            navigator.pop();
                                        })))));

                actions.add(DialogBuilderHelper.button(
                        miniMessage().deserialize(msg.codRejectButton),
                        BUTTON_WIDTH,
                        (_, _) -> navigator.push(new ConfirmDialogScreen(
                                viewer,
                                navigator,
                                miniMessage().deserialize(msg.codRejectConfirmTitle),
                                miniMessage().deserialize(
                                        msg.codRejectConfirmContent,
                                        Placeholder.component("mail_title", mail.subject().isBlank()
                                                ? miniMessage().deserialize(msg.emptySubject)
                                                : plainText().deserialize(mail.subject()))),
                                () -> mailService.rejectCod(viewer, mail.id())
                                        .whenComplete((_, err) -> {
                                            if (err != null) {
                                                this.statusBanner = Component.text(UiManager.describeError(err),
                                                        NamedTextColor.RED);
                                            } else {
                                                this.statusBanner = miniMessage().deserialize(msg.codRejectSuccess);
                                            }
                                            navigator.pop();
                                        })))));
            } else if (mail.canClaimAttachments()) {
                if (mail.hasUnclaimedAttachments()) {
                    actions.add(DialogBuilderHelper.button(
                            miniMessage().deserialize(msg.claimAllButton),
                            BUTTON_WIDTH,
                            (_, _) -> mailService.claimAllAttachments(viewer, List.of(mail.id()))
                                    .whenComplete((result, err) -> {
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
                                    })));
                }

                for (MailAttachment<?> attachment : mail.attachments()) {
                    if (!attachment.canClaim()) {
                        continue;
                    }
                    actions.add(DialogBuilderHelper.button(
                            miniMessage().deserialize(
                                    msg.claimAttachmentButton,
                                    Placeholder.component("attachment", attachment.displayName())),
                            BUTTON_WIDTH,
                            (_, _) -> mailService.claimAttachment(viewer, mail.id(), attachment.id())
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
            }
        }

        boolean canReply = !mail.sender().id().equals(viewer.getUniqueId())
                && viewer.hasPermission("mailbox.send")
                && MailUserArgumentType.checkPermission(viewer, mail.sender().key());
        if (canReply) {
            String replySubject = mail.subject().startsWith("Re: ")
                    ? mail.subject()
                    : mail.subject().isBlank()
                            ? "Re:"
                            : "Re: " + mail.subject();
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.replyButton),
                    BUTTON_WIDTH,
                    (_, _) -> navigator.push(ComposeDialogScreen.forReply(
                            viewer,
                            navigator,
                            mailService,
                            MailBox.api().users(),
                            mail.sender().key().asMinimalString(),
                            replySubject,
                            mail.id()))));
        }

        if (isOwnerView()) {
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.markUnreadButton),
                    BUTTON_WIDTH,
                    (_, _) -> mailService.markRead(mail.id(), false)
                            .whenComplete((_, err) -> {
                                if (err != null) {
                                    this.statusBanner = Component.text(UiManager.describeError(err),
                                            NamedTextColor.RED);
                                    refresh();
                                } else {
                                    navigator.pop();
                                }
                            })));
        }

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
                                    Placeholder.component("mail_title", mail.subject().isBlank()
                                            ? miniMessage().deserialize(msg.emptySubject)
                                            : plainText().deserialize(mail.subject()))),
                            () -> mailService.delete(mail.id(), false)
                                    .whenComplete((_, err) -> {
                                        if (err != null) {
                                            this.statusBanner = Component.text(UiManager.describeError(err),
                                                    NamedTextColor.RED);
                                            navigator.pop();
                                        } else {
                                            navigator.pop(2);
                                        }
                                    })));
                }));

        return Dialog.create(factory -> factory.empty()
                .base(DialogBase.builder(mail.subject().isBlank()
                        ? miniMessage().deserialize(msg.emptySubject)
                        : plainText().deserialize(mail.subject()))
                        .canCloseWithEscape(true)
                        .body(body)
                        .build())
                .type(DialogType.multiAction(actions)
                        .columns(2)
                        .exitAction(DialogBuilderHelper.button(
                                miniMessage().deserialize(msg.backToInboxButton),
                                (_, _) -> navigator.pop()))
                        .build()));
    }
}
