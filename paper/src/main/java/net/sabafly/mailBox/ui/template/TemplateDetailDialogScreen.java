package net.sabafly.mailBox.ui.template;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.sabafly.mailBox.configuration.Messages;
import net.sabafly.mailBox.mail.MailTemplateImpl;
import net.sabafly.mailBox.service.TemplateServiceImpl;
import net.sabafly.mailBox.ui.compose.AttachmentListDialogScreen;
import net.sabafly.mailBox.ui.core.DialogClickScope;
import net.sabafly.mailBox.ui.core.ScreenNavigator;
import net.sabafly.mailBox.ui.core.UiComponents;
import net.sabafly.mailBox.ui.core.UiManager;
import net.sabafly.mailBox.ui.dialog.ConfirmDialogScreen;
import net.sabafly.mailBox.ui.dialog.DialogBuilderHelper;
import net.sabafly.mailBox.ui.dialog.DialogScreen;
import net.sabafly.mailBox.utils.DateUtils;
import net.sabafly.mailBox.utils.EconomyUtils;
import net.sabafly.mailbox.api.model.MailTemplate;
import net.sabafly.mailbox.api.service.UserService;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText;
import static net.sabafly.mailBox.MailBox.messages;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public class TemplateDetailDialogScreen extends DialogScreen {

    private static final int BUTTON_WIDTH = DialogBuilderHelper.DEFAULT_TWO_COL_WIDTH;
    private static final int BODY_WIDTH = DialogBuilderHelper.DEFAULT_BODY_WIDTH;
    private static final int ITEM_DESC_WIDTH = DialogBuilderHelper.DEFAULT_ITEM_DESC_WIDTH;

    private final UUID templateId;
    private final TemplateServiceImpl templateService;
    private final UserService userService;
    private @Nullable Component statusBanner;

    public TemplateDetailDialogScreen(
            Player viewer,
            ScreenNavigator navigator,
            UUID templateId,
            TemplateServiceImpl templateService,
            UserService userService) {
        super(viewer, navigator);
        this.templateId = Objects.requireNonNull(templateId, "templateId");
        this.templateService = Objects.requireNonNull(templateService, "templateService");
        this.userService = Objects.requireNonNull(userService, "userService");
    }

    void setStatusBanner(@Nullable Component banner) {
        this.statusBanner = banner;
    }

    @Override
    protected CompletableFuture<Dialog> buildDialog(DialogClickScope clicks) {
        CompletableFuture<Optional<MailTemplate>> templateFuture = templateService.findById(templateId);
        CompletableFuture<Long> activeAnnouncementsFuture = templateService.countActiveAnnouncementsByTemplate(templateId);
        return templateFuture.thenCombine(activeAnnouncementsFuture, LoadedDetail::new)
                .thenApply(loaded -> createDialog(loaded, clicks));
    }

    private Dialog createDialog(LoadedDetail loaded, DialogClickScope clicks) {
        Messages msg = messages();
        if (loaded.template().isEmpty() || !(loaded.template().get() instanceof MailTemplateImpl template)) {
            ActionButton back = DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.templateBackToListButton),
                    (_, _) -> navigator.pop());
            return Dialog.create(factory -> factory.empty()
                    .base(DialogBuilderHelper.base(miniMessage().deserialize(msg.mailTemplateEditMenuTitle), true)
                            .body(List.of(DialogBody.plainMessage(
                                    miniMessage().deserialize(msg.templateListEmpty), BODY_WIDTH)))
                            .build())
                    .type(DialogBuilderHelper.multiActionOrNotice(List.of(), back, 1)));
        }

        List<DialogBody> body = new ArrayList<>();
        if (statusBanner != null) {
            body.add(DialogBody.plainMessage(statusBanner, BODY_WIDTH));
        }

        Component headerDesc = miniMessage().deserialize(
                msg.senderValue,
                Placeholder.parsed("sender", template.sender().name()))
                .append(Component.newline())
                .append(UiComponents.copyableId(template.id(), msg));
        body.add(DialogBody.item(UiComponents.senderHead(template.sender()))
                .description(DialogBody.plainMessage(headerDesc, ITEM_DESC_WIDTH))
                .showTooltip(true)
                .build());

        if (!template.content().isBlank()) {
            body.add(DialogBody.plainMessage(miniMessage().deserialize(template.content()), BODY_WIDTH));
        }

        if (template.codPrice() > 0.0) {
            body.add(DialogBody.plainMessage(
                    miniMessage().deserialize(
                            msg.templateCodLoreLine,
                            Placeholder.unparsed("price", EconomyUtils.formatSafe(template.codPrice()))),
                    BODY_WIDTH));
        }

        Component autoSendLine = miniMessage().deserialize(msg.templateDetailAutoSendHeader)
                .append(Component.newline())
                .append(buildAutoSendSummary(template, msg));
        body.add(DialogBody.plainMessage(autoSendLine, BODY_WIDTH));

        body.add(DialogBody.plainMessage(
                miniMessage().deserialize(
                        msg.templateDetailActiveAnnouncements,
                        Placeholder.parsed("count", String.valueOf(loaded.activeAnnouncements()))),
                BODY_WIDTH));

        for (var attachment : template.attachmentsInternal()) {
            List<Component> lore = UiComponents.draftAttachmentLore(attachment, true, msg);
            Component desc = attachment.getName();
            if (!lore.isEmpty()) {
                desc = desc.append(Component.newline()).append(lore.getFirst());
            }
            body.add(DialogBody.item(attachment.getPreviewItem())
                    .description(DialogBody.plainMessage(desc, ITEM_DESC_WIDTH))
                    .showDecorations(true)
                    .showTooltip(true)
                    .build());
        }

        List<ActionButton> actions = new ArrayList<>();
        boolean canEdit = viewer.hasPermission("mailbox.template.edit");
        if (canEdit) {
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.templateEditBasicButton),
                    BUTTON_WIDTH,
                    (_, _) -> {
                        this.statusBanner = null;
                        navigator.push(new TemplateBasicEditDialogScreen(
                                viewer, navigator, new MailTemplateImpl(template), templateService, userService,
                                this::setStatusBanner));
                    }));
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(
                            msg.composeManageAttachmentsButton,
                            Placeholder.parsed("count", String.valueOf(template.attachmentsInternal().size()))),
                    BUTTON_WIDTH,
                    (_, _) -> {
                        this.statusBanner = null;
                        navigator.push(new AttachmentListDialogScreen(
                                viewer,
                                navigator,
                                template.attachmentsInternal(),
                                true,
                                template.codPrice() > 0.0,
                                updated -> {
                                    MailTemplateImpl copy = new MailTemplateImpl(template);
                                    copy.setAttachments(updated);
                                    templateService.update(copy).whenComplete((_, err) -> {
                                        if (err != null) {
                                            this.statusBanner = Component.text(
                                                    UiManager.describeError(err), NamedTextColor.RED);
                                        } else {
                                            this.statusBanner = miniMessage().deserialize(msg.templateUpdatedBanner);
                                        }
                                    });
                                }));
                    }));
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.templateEditAutoSendButton),
                    BUTTON_WIDTH,
                    (_, _) -> {
                        this.statusBanner = null;
                        navigator.push(new TemplateAutoSendDialogScreen(
                                viewer, navigator, new MailTemplateImpl(template), templateService,
                                this::setStatusBanner));
                    }));
        }

        if (viewer.hasPermission("mailbox.template.announce")) {
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.templateAnnounceButton),
                    BUTTON_WIDTH,
                    (_, _) -> {
                        this.statusBanner = null;
                        navigator.push(new TemplateAnnounceDialogScreen(
                                viewer, navigator, new MailTemplateImpl(template), templateService,
                                this::setStatusBanner));
                    }));
        }

        actions.add(DialogBuilderHelper.button(
                miniMessage().deserialize(msg.templateAnnouncementHistoryButton),
                BUTTON_WIDTH,
                (_, _) -> {
                    this.statusBanner = null;
                    navigator.push(new AnnouncementListDialogScreen(
                            viewer, navigator, templateService, template.id(), template.subject()));
                }));

        if (viewer.hasPermission("mailbox.template.delete")) {
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.delete),
                    BUTTON_WIDTH,
                    (_, _) -> navigator.push(new ConfirmDialogScreen(
                            viewer,
                            navigator,
                            miniMessage().deserialize(msg.deleteMailConfirmTitle),
                            miniMessage().deserialize(
                                    msg.deleteMailConfirmContent,
                                    Placeholder.component("mail_title", plainText().deserialize(template.subject()))),
                            () -> templateService.delete(template.id())
                                    .whenComplete((_, err) -> {
                                        if (err != null) {
                                            this.statusBanner = Component.text(
                                                    UiManager.describeError(err), NamedTextColor.RED);
                                            navigator.pop();
                                        } else {
                                            navigator.pop(2);
                                        }
                                    })))));
        }

        Component title = template.subject().isBlank()
                ? miniMessage().deserialize(msg.mailTemplateEditMenuTitle)
                : plainText().deserialize(template.subject());

        ActionButton exitButton = DialogBuilderHelper.button(
                miniMessage().deserialize(msg.templateBackToListButton),
                (_, _) -> navigator.pop());

        return Dialog.create(factory -> factory.empty()
                .base(DialogBuilderHelper.base(title, true)
                        .body(body)
                        .build())
                .type(DialogBuilderHelper.multiActionOrNotice(actions, exitButton, 2)));
    }

    private Component buildAutoSendSummary(MailTemplateImpl template, Messages msg) {
        if (!template.autoSend()) {
            return miniMessage().deserialize(msg.templateDetailAutoSendDisabled);
        }
        String start = Optional.ofNullable(template.startTime())
                .map(DateUtils::format).orElse(msg.templateDetailImmediate);
        String end = Optional.ofNullable(template.endTime())
                .map(DateUtils::format).orElse(msg.templateDetailNoExpiry);
        String interval = Optional.ofNullable(template.interval())
                .map(DateUtils::formatDuration).orElse(msg.templateDetailOnce);
        String permission = template.permission() != null && !template.permission().isBlank()
                ? template.permission()
                : msg.templateDetailEveryone;
        return miniMessage().deserialize(
                msg.templateDetailAutoSendSummary,
                Placeholder.unparsed("start", start),
                Placeholder.unparsed("end", end),
                Placeholder.unparsed("interval", interval),
                Placeholder.unparsed("permission", permission));
    }

    private record LoadedDetail(Optional<MailTemplate> template, long activeAnnouncements) {
    }
}
