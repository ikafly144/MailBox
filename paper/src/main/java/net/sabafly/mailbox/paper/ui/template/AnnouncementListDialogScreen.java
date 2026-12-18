package net.sabafly.mailbox.paper.ui.template;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.common.service.TemplateServiceImpl;
import net.sabafly.mailbox.paper.ui.core.DialogClickScope;
import net.sabafly.mailbox.paper.ui.core.ScreenNavigator;
import net.sabafly.mailbox.paper.ui.core.UiComponents;
import net.sabafly.mailbox.paper.ui.core.UiManager;
import net.sabafly.mailbox.paper.ui.dialog.ConfirmDialogScreen;
import net.sabafly.mailbox.paper.ui.dialog.DialogBuilderHelper;
import net.sabafly.mailbox.paper.ui.dialog.DialogScreen;
import net.sabafly.mailbox.common.utils.DateUtils;
import net.sabafly.mailbox.api.model.TemplateAnnouncement;
import net.sabafly.mailbox.api.query.Page;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText;
import static net.sabafly.mailbox.paper.MailBoxPaper.messages;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public class AnnouncementListDialogScreen extends DialogScreen {

    private static final int PAGE_SIZE = 8;
    private static final int BODY_WIDTH = DialogBuilderHelper.DEFAULT_BODY_WIDTH;

    private final TemplateServiceImpl templateService;
    private final @Nullable UUID filterTemplateId;
    private final @Nullable String filterTemplateSubject;
    private int page = 1;
    private @Nullable Component statusBanner;

    public AnnouncementListDialogScreen(
            Player viewer,
            ScreenNavigator navigator,
            TemplateServiceImpl templateService,
            @Nullable UUID filterTemplateId,
            @Nullable String filterTemplateSubject) {
        super(viewer, navigator);
        this.templateService = Objects.requireNonNull(templateService, "templateService");
        this.filterTemplateId = filterTemplateId;
        this.filterTemplateSubject = filterTemplateSubject;
    }

    @Override
    protected CompletableFuture<Dialog> buildDialog(DialogClickScope clicks) {
        CompletableFuture<Page<TemplateAnnouncement>> future = filterTemplateId != null
                ? templateService.listAnnouncementsByTemplate(filterTemplateId, page, PAGE_SIZE)
                : templateService.listAnnouncements(page, PAGE_SIZE);
        return future.thenCompose(result -> {
            if (page > result.totalPages()) {
                page = result.totalPages();
                return filterTemplateId != null
                        ? templateService.listAnnouncementsByTemplate(filterTemplateId, page, PAGE_SIZE)
                        : templateService.listAnnouncements(page, PAGE_SIZE);
            }
            return CompletableFuture.completedFuture(result);
        }).thenApply(result -> createDialog(result, clicks));
    }

    private Dialog createDialog(Page<TemplateAnnouncement> result, DialogClickScope clicks) {
        Messages msg = messages();
        LocalDateTime now = LocalDateTime.now();

        Component title = filterTemplateSubject != null
                ? miniMessage().deserialize(
                        msg.announcementListTemplateTitle,
                        Placeholder.unparsed("template", filterTemplateSubject))
                : miniMessage().deserialize(msg.announcementListTitle);

        List<DialogBody> body = new ArrayList<>();
        if (statusBanner != null) {
            body.add(DialogBody.plainMessage(statusBanner, BODY_WIDTH));
        }

        Component summary = miniMessage().deserialize(
                msg.announcementListSummary,
                Placeholder.parsed("total", String.valueOf(result.totalItems())),
                Placeholder.parsed("page", String.valueOf(result.page())),
                Placeholder.parsed("total_pages", String.valueOf(result.totalPages())));
        Component refreshBadge = clicks.actionBadge(
                miniMessage().deserialize(msg.refreshButton),
                NamedTextColor.GRAY,
                null,
                () -> {
                    this.statusBanner = null;
                    refresh();
                });
        body.add(DialogBody.plainMessage(summary.append(Component.text("  ")).append(refreshBadge), BODY_WIDTH));

        if (result.isEmpty()) {
            body.add(DialogBody.plainMessage(miniMessage().deserialize(msg.announcementListEmpty), BODY_WIDTH));
        } else {
            boolean canStop = viewer.hasPermission("mailbox.template.announce");
            for (TemplateAnnouncement ann : result.items()) {
                Component row = buildAnnouncementRow(ann, now, canStop, msg, clicks);
                body.add(DialogBody.plainMessage(row, BODY_WIDTH));
            }
        }

        if (result.totalPages() > 1) {
            Component prev = result.hasPrevious()
                    ? clicks.actionBadge(
                            Component.text("◀ " + msg.previousPage),
                            NamedTextColor.AQUA,
                            null,
                            () -> {
                                this.page = Math.max(1, page - 1);
                                refresh();
                            })
                    : Component.text("[◀ " + msg.previousPage + "]", NamedTextColor.DARK_GRAY);
            Component center = Component.text("  " + result.page() + " / " + result.totalPages() + "  ",
                    NamedTextColor.GRAY);
            Component next = result.hasNext()
                    ? clicks.actionBadge(
                            Component.text(msg.nextPage + " ▶"),
                            NamedTextColor.AQUA,
                            null,
                            () -> {
                                this.page = Math.min(result.totalPages(), page + 1);
                                refresh();
                            })
                    : Component.text("[" + msg.nextPage + " ▶]", NamedTextColor.DARK_GRAY);
            body.add(DialogBody.plainMessage(prev.append(center).append(next), BODY_WIDTH));
        }

        ActionButton backButton = DialogBuilderHelper.button(
                miniMessage().deserialize(msg.backButton),
                (_, _) -> navigator.pop());

        return Dialog.create(factory -> factory.empty()
                .base(DialogBuilderHelper.base(title, true)
                        .body(body)
                        .build())
                .type(DialogBuilderHelper.multiActionOrNotice(List.of(), backButton, 1)));
    }

    private Component buildAnnouncementRow(
            TemplateAnnouncement ann,
            LocalDateTime now,
            boolean canStop,
            Messages msg,
            DialogClickScope clicks) {
        Component statusBadge;
        if (ann.isCancelled()) {
            statusBadge = miniMessage().deserialize(msg.announcementStatusCancelled);
        } else if (ann.endAt() == null) {
            statusBadge = miniMessage().deserialize(msg.announcementStatusOneShot);
        } else if (ann.isActive(now)) {
            statusBadge = miniMessage().deserialize(msg.announcementStatusActive);
        } else {
            statusBadge = miniMessage().deserialize(msg.announcementStatusEnded);
        }

        String subjectDisplay = ann.subject().length() > 24
                ? ann.subject().substring(0, 23) + "…"
                : ann.subject();
        Component deliveredComp = miniMessage().deserialize(
                msg.announcementDeliveredCount,
                Placeholder.parsed("count", String.valueOf(ann.deliveredCount())));
        Component line = statusBadge.appendSpace()
                .append(plainText().deserialize(subjectDisplay).color(NamedTextColor.WHITE))
                .append(Component.text(" | ", NamedTextColor.DARK_GRAY))
                .append(deliveredComp.color(NamedTextColor.YELLOW));

        List<Component> tooltipLines = new ArrayList<>();
        tooltipLines.add(plainText().deserialize(ann.subject()).color(NamedTextColor.WHITE));
        tooltipLines.add(Component.text("Sender: " + ann.sender().name(), NamedTextColor.GRAY));
        tooltipLines.add(Component.text("Announced: " + DateUtils.format(ann.announcedAt()), NamedTextColor.GRAY));
        if (ann.endAt() != null) {
            tooltipLines.add(Component.text("End At: " + DateUtils.format(ann.endAt()), NamedTextColor.AQUA));
        }
        if (ann.cancelledAt() != null) {
            tooltipLines.add(Component.text("Stopped: " + DateUtils.format(ann.cancelledAt()), NamedTextColor.RED));
        }
        tooltipLines.add(Component.text("Attachments: " + ann.attachments().size(), NamedTextColor.GRAY));
        Component tooltip = Component.join(JoinConfiguration.newlines(), tooltipLines);

        Component row = line.hoverEvent(tooltip.asHoverEvent())
                .appendSpace()
                .append(UiComponents.copyableId(ann.id(), msg));

        if (canStop && ann.isActive(now)) {
            row = row.appendSpace().append(clicks.actionBadge(
                    miniMessage().deserialize(msg.announcementStopAction),
                    NamedTextColor.RED,
                    miniMessage().deserialize(msg.announcementStopTooltip),
                    () -> confirmStop(ann, msg)));
        }
        return row;
    }

    private void confirmStop(TemplateAnnouncement ann, Messages msg) {
        navigator.push(new ConfirmDialogScreen(
                viewer,
                navigator,
                miniMessage().deserialize(msg.announcementStopConfirmTitle),
                miniMessage().deserialize(
                        msg.announcementStopConfirmContent,
                        Placeholder.unparsed("template", ann.subject())),
                () -> templateService.cancelAnnouncement(ann.id()).whenComplete((cancelled, err) -> {
                    if (err != null) {
                        this.statusBanner = Component.text(UiManager.describeError(err), NamedTextColor.RED);
                    } else if (Boolean.TRUE.equals(cancelled)) {
                        this.statusBanner = miniMessage().deserialize(msg.announcementStoppedBanner);
                    } else {
                        this.statusBanner = miniMessage().deserialize(msg.announcementAlreadyStoppedBanner);
                    }
                    navigator.pop();
                })));
    }
}
