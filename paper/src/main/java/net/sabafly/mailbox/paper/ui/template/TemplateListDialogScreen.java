package net.sabafly.mailbox.paper.ui.template;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.common.service.TemplateServiceImpl;
import net.sabafly.mailbox.paper.ui.compose.ComposeDialogScreen;
import net.sabafly.mailbox.paper.ui.core.DialogClickScope;
import net.sabafly.mailbox.paper.ui.core.ScreenNavigator;
import net.sabafly.mailbox.paper.ui.dialog.DialogBuilderHelper;
import net.sabafly.mailbox.paper.ui.dialog.DialogScreen;
import net.sabafly.mailbox.common.utils.DateUtils;
import net.sabafly.mailbox.paper.utils.EconomyUtils;
import net.sabafly.mailbox.api.model.MailTemplate;
import net.sabafly.mailbox.api.service.UserService;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText;
import static net.sabafly.mailbox.paper.MailBoxPaper.messages;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public class TemplateListDialogScreen extends DialogScreen {

    private static final int PAGE_SIZE = 10;
    private static final int BUTTON_WIDTH = DialogBuilderHelper.DEFAULT_TWO_COL_WIDTH;
    private static final int BODY_WIDTH = DialogBuilderHelper.DEFAULT_BODY_WIDTH;

    public enum Filter {
        ALL,
        AUTO_SEND_ON,
        AUTO_SEND_OFF;

        public String label(Messages msg) {
            return switch (this) {
                case ALL -> msg.templateFilterAll;
                case AUTO_SEND_ON -> msg.templateFilterAutoSendOn;
                case AUTO_SEND_OFF -> msg.templateFilterAutoSendOff;
            };
        }
    }

    private final TemplateServiceImpl templateService;
    private final UserService userService;
    private Filter filter = Filter.ALL;
    private String searchText = "";
    private int page = 1;
    private @Nullable Component statusMessage;

    public TemplateListDialogScreen(
            Player viewer,
            ScreenNavigator navigator,
            TemplateServiceImpl templateService,
            UserService userService) {
        super(viewer, navigator);
        this.templateService = Objects.requireNonNull(templateService, "templateService");
        this.userService = Objects.requireNonNull(userService, "userService");
    }

    @Override
    protected CompletableFuture<Dialog> buildDialog(DialogClickScope clicks) {
        return templateService.listAll().thenApply(all -> createDialog(all, clicks));
    }

    private Dialog createDialog(List<MailTemplate> allTemplates, DialogClickScope clicks) {
        Messages msg = messages();

        long autoSendCount = allTemplates.stream().filter(MailTemplate::autoSend).count();
        String needle = searchText.trim().toLowerCase(Locale.ROOT);
        List<MailTemplate> filtered = allTemplates.stream()
                .filter(t -> switch (filter) {
                    case ALL -> true;
                    case AUTO_SEND_ON -> t.autoSend();
                    case AUTO_SEND_OFF -> !t.autoSend();
                })
                .filter(t -> needle.isEmpty()
                        || t.subject().toLowerCase(Locale.ROOT).contains(needle)
                        || t.sender().name().toLowerCase(Locale.ROOT).contains(needle))
                .sorted(Comparator.comparing(MailTemplate::subject, String.CASE_INSENSITIVE_ORDER))
                .toList();

        int totalItems = filtered.size();
        int totalPages = Math.max(1, (int) Math.ceil((double) totalItems / PAGE_SIZE));
        if (page > totalPages) {
            page = totalPages;
        }
        if (page < 1) {
            page = 1;
        }
        int from = (page - 1) * PAGE_SIZE;
        int to = Math.min(from + PAGE_SIZE, totalItems);
        List<MailTemplate> pageItems = from < to ? filtered.subList(from, to) : List.of();

        Component title = miniMessage().deserialize(msg.mailTemplateMenuTitle);
        List<DialogBody> body = new ArrayList<>();
        if (statusMessage != null) {
            body.add(DialogBody.plainMessage(statusMessage, BODY_WIDTH));
        }

        Component summary = miniMessage().deserialize(
                msg.templateListSummary,
                Placeholder.parsed("total", String.valueOf(totalItems)),
                Placeholder.parsed("auto_send", String.valueOf(autoSendCount)),
                Placeholder.parsed("page", String.valueOf(page)),
                Placeholder.parsed("total_pages", String.valueOf(totalPages)));
        Component refreshBadge = clicks.actionBadge(
                miniMessage().deserialize(msg.refreshButton),
                NamedTextColor.GRAY,
                null,
                () -> {
                    this.statusMessage = null;
                    refresh();
                });
        body.add(DialogBody.plainMessage(summary.append(Component.text("  ")).append(refreshBadge), BODY_WIDTH));

        List<Component> filterTabs = new ArrayList<>();
        for (Filter f : Filter.values()) {
            Component label = miniMessage().deserialize(f.label(msg));
            Component tooltip = miniMessage().deserialize(
                    msg.inboxFilterTooltip,
                    Placeholder.component("filter", label));
            filterTabs.add(clicks.tabBadge(
                    label,
                    f == filter,
                    tooltip,
                    () -> {
                        this.filter = f;
                        this.page = 1;
                        this.statusMessage = null;
                        refresh();
                    }));
        }
        if (filter != Filter.ALL || !needle.isEmpty()) {
            filterTabs.add(clicks.actionBadge(
                    miniMessage().deserialize(msg.inboxClearFilterAction),
                    NamedTextColor.RED,
                    miniMessage().deserialize(msg.inboxClearFilterTooltip),
                    () -> {
                        this.filter = Filter.ALL;
                        this.searchText = "";
                        this.page = 1;
                        this.statusMessage = null;
                        refresh();
                    }));
        }
        body.add(DialogBody.plainMessage(Component.join(JoinConfiguration.spaces(), filterTabs), BODY_WIDTH));

        if (pageItems.isEmpty()) {
            body.add(DialogBody.plainMessage(miniMessage().deserialize(msg.templateListEmpty), BODY_WIDTH));
        } else {
            for (MailTemplate template : pageItems) {
                Component row = buildTemplateRow(template, msg, clicks);
                body.add(DialogBody.plainMessage(row, BODY_WIDTH));
            }
        }

        if (totalPages > 1) {
            Component prev = page > 1
                    ? clicks.actionBadge(
                            Component.text("◀ " + msg.previousPage),
                            NamedTextColor.AQUA,
                            null,
                            () -> {
                                this.page = Math.max(1, page - 1);
                                refresh();
                            })
                    : Component.text("[◀ " + msg.previousPage + "]", NamedTextColor.DARK_GRAY);
            Component center = Component.text("  " + page + " / " + totalPages + "  ", NamedTextColor.GRAY);
            Component next = page < totalPages
                    ? clicks.actionBadge(
                            Component.text(msg.nextPage + " ▶"),
                            NamedTextColor.AQUA,
                            null,
                            () -> {
                                this.page = Math.min(totalPages, page + 1);
                                refresh();
                            })
                    : Component.text("[" + msg.nextPage + " ▶]", NamedTextColor.DARK_GRAY);
            body.add(DialogBody.plainMessage(prev.append(center).append(next), BODY_WIDTH));
        }

        List<DialogInput> inputs = List.of(
                DialogInput.text("search", miniMessage().deserialize(msg.templateSearchLabel))
                        .initial(searchText)
                        .maxLength(64)
                        .width(260)
                        .build());

        List<ActionButton> actions = new ArrayList<>();
        actions.add(DialogBuilderHelper.button(
                miniMessage().deserialize(msg.inboxApplySearchButton),
                BUTTON_WIDTH,
                (response, _) -> {
                    this.searchText = Objects.requireNonNullElse(response.getText("search"), "").trim();
                    this.page = 1;
                    this.statusMessage = null;
                    refresh();
                }));

        if (viewer.hasPermission("mailbox.template.create")) {
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.createMailTemplate),
                    BUTTON_WIDTH,
                    (_, _) -> navigator.push(ComposeDialogScreen.forTemplate(viewer, navigator, templateService))));
        }

        if (viewer.hasPermission("mailbox.template.announce") || viewer.hasPermission("mailbox.template")) {
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.templateAnnouncementHistoryButton),
                    BUTTON_WIDTH,
                    (_, _) -> navigator.push(new AnnouncementListDialogScreen(
                            viewer, navigator, templateService, null, null))));
        }

        ActionButton exitButton = DialogBuilderHelper.button(
                miniMessage().deserialize(msg.closeButton),
                (_, _) -> navigator.closeAll());

        return Dialog.create(factory -> factory.empty()
                .base(DialogBuilderHelper.base(title, true)
                        .body(body)
                        .inputs(inputs)
                        .build())
                .type(DialogBuilderHelper.multiActionOrNotice(actions, exitButton, 2)));
    }

    private Component buildTemplateRow(MailTemplate template, Messages msg, DialogClickScope clicks) {
        Component label = Component.empty();
        if (template.autoSend()) {
            label = label.append(miniMessage().deserialize(msg.templateAutoSendBadge)).appendSpace();
        }
        if (template.codPrice() > 0.0) {
            label = label.append(miniMessage().deserialize(msg.templateCodBadge)).appendSpace();
        }
        String subjectDisplay = template.subject().length() > 28
                ? template.subject().substring(0, 27) + "…"
                : template.subject();
        label = label.append(plainText().deserialize(subjectDisplay).color(NamedTextColor.WHITE))
                .append(Component.text(" - " + template.sender().name(), NamedTextColor.GRAY));
        if (!template.attachments().isEmpty()) {
            label = label.append(Component.text(" (" + template.attachments().size() + ")", NamedTextColor.YELLOW));
        }

        Component tooltip = buildTemplateTooltip(template, msg);
        return clicks.link(
                label,
                tooltip,
                () -> navigator.push(new TemplateDetailDialogScreen(
                        viewer, navigator, template.id(), templateService, userService)));
    }

    private Component buildTemplateTooltip(MailTemplate template, Messages msg) {
        List<Component> lines = new ArrayList<>();
        lines.add(plainText().deserialize(template.subject()).color(NamedTextColor.WHITE));
        lines.add(Component.text("Sender: " + template.sender().name(), NamedTextColor.GRAY));
        lines.add(Component.text("Attachments: " + template.attachments().size(), NamedTextColor.GRAY));
        if (template.autoSend()) {
            String start = Optional.ofNullable(template.startTime())
                    .map(DateUtils::format).orElse(msg.templateDetailImmediate);
            String end = Optional.ofNullable(template.endTime())
                    .map(DateUtils::format).orElse(msg.templateDetailNoExpiry);
            String interval = Optional.ofNullable(template.interval())
                    .map(DateUtils::formatDuration).orElse(msg.templateDetailOnce);
            lines.add(Component.text("Auto-Send: " + start + " -> " + end + " (" + interval + ")",
                    NamedTextColor.GREEN));
        } else {
            lines.add(miniMessage().deserialize(msg.templateDetailAutoSendDisabled));
        }
        if (template.codPrice() > 0.0) {
            lines.add(miniMessage().deserialize(
                    msg.templateCodLoreLine,
                    Placeholder.unparsed("price", EconomyUtils.formatSafe(template.codPrice()))));
        }
        lines.add(miniMessage().deserialize(msg.templateClickToOpen));
        return Component.join(JoinConfiguration.newlines(), lines);
    }
}
