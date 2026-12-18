package net.sabafly.mailbox.paper.ui.inbox;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.common.service.MailServiceImpl;
import net.sabafly.mailbox.paper.service.PaperPlayerRuntime;
import net.sabafly.mailbox.api.service.UserService;
import net.sabafly.mailbox.paper.ui.compose.ComposeDialogScreen;
import net.sabafly.mailbox.paper.ui.core.DialogClickScope;
import net.sabafly.mailbox.paper.ui.core.ScreenNavigator;
import net.sabafly.mailbox.paper.ui.core.UiComponents;
import net.sabafly.mailbox.paper.ui.core.UiManager;
import net.sabafly.mailbox.paper.ui.dialog.ConfirmDialogScreen;
import net.sabafly.mailbox.paper.ui.dialog.DialogBuilderHelper;
import net.sabafly.mailbox.paper.ui.dialog.DialogScreen;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.query.BulkOperationResult;
import net.sabafly.mailbox.api.query.Page;
import net.sabafly.mailbox.api.query.ReadFilter;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.sabafly.mailbox.paper.MailBoxPaper.config;
import static net.sabafly.mailbox.paper.MailBoxPaper.messages;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public class InboxDialogScreen extends DialogScreen {

    private static final int BUTTON_WIDTH = DialogBuilderHelper.DEFAULT_TWO_COL_WIDTH;
    private static final int BODY_WIDTH = DialogBuilderHelper.DEFAULT_BODY_WIDTH;

    private final MailServiceImpl mailService;
    private final @Nullable UserService userService;
    private final long lifecycleGeneration;
    private InboxState state;

    public InboxDialogScreen(
            Player viewer,
            ScreenNavigator navigator,
            MailUser owner,
            MailServiceImpl mailService) {
        this(viewer, navigator, owner, mailService, null, 0L);
    }

    public InboxDialogScreen(
            Player viewer,
            ScreenNavigator navigator,
            MailUser owner,
            MailServiceImpl mailService,
            @Nullable UserService userService) {
        this(viewer, navigator, owner, mailService, userService, 0L);
    }

    public InboxDialogScreen(
            Player viewer,
            ScreenNavigator navigator,
            MailUser owner,
            MailServiceImpl mailService,
            @Nullable UserService userService,
            long lifecycleGeneration) {
        super(viewer, navigator);
        this.mailService = Objects.requireNonNull(mailService, "mailService");
        this.userService = userService;
        this.lifecycleGeneration = lifecycleGeneration;
        this.state = InboxState.initial(owner, Math.max(1, config().mail.inboxPageSize));
    }

    public boolean isOwnInbox() {
        return state.owner().id().equals(viewer.getUniqueId());
    }

    public long lifecycleGeneration() {
        return lifecycleGeneration;
    }

    private boolean canManageOthers() {
        return !isOwnInbox() && viewer.hasPermission("mailbox.inbox.others.manage");
    }

    @Override
    protected CompletableFuture<Dialog> buildDialog(DialogClickScope clicks) {
        if (isOwnInbox() && userService != null) {
            return userService.findById(viewer.getUniqueId()).thenCompose(opt -> {
                if (opt.isEmpty() || !opt.get().isActive()) {
                    return CompletableFuture.failedFuture(
                            MailException.userDisabled(state.owner().key().asMinimalString()));
                }
                mailService.clearNotifications(opt.get());
                return loadAndBuild(state, clicks);
            });
        }
        if (isOwnInbox()) {
            mailService.clearNotifications(state.owner());
        }
        return loadAndBuild(state, clicks);
    }

    private CompletableFuture<Dialog> loadAndBuild(InboxState targetState, DialogClickScope clicks) {
        CompletableFuture<Page<Mail>> pageFuture = mailService.queryInbox(targetState.owner(), targetState.toQuery());
        CompletableFuture<Long> unreadFuture = mailService.count(targetState.owner(), ReadFilter.UNREAD);

        return pageFuture.thenCombine(unreadFuture, (page, unreadCount) -> new LoadedInbox(page, unreadCount))
                .thenCompose(loaded -> {
                    int totalPages = loaded.page().totalPages();
                    if (targetState.page() > totalPages) {
                        InboxState clamped = targetState.withPage(totalPages);
                        this.state = clamped;
                        return loadAndBuild(clamped, clicks);
                    }
                    this.state = targetState;
                    return CompletableFuture
                            .completedFuture(createDialog(targetState, loaded.page(), loaded.unreadCount(), clicks));
                });
    }

    private Dialog createDialog(InboxState currentState, Page<Mail> page, long unreadCount, DialogClickScope clicks) {
        Messages msg = messages();
        if (currentState.selectionMode()) {
            return createSelectModeDialog(currentState, page, msg);
        }
        return createBrowseModeDialog(currentState, page, unreadCount, msg, clicks);
    }

    private Dialog createBrowseModeDialog(
            InboxState currentState,
            Page<Mail> page,
            long unreadCount,
            Messages msg,
            DialogClickScope clicks) {
        String titlePattern = msg.inboxMenuTitle
                .replace("{page}", String.valueOf(page.page()))
                .replace("{total_pages}", String.valueOf(page.totalPages()));
        if (!isOwnInbox()) {
            titlePattern += " " + msg.inboxOwner.replace("{owner}", currentState.owner().name());
            if (canManageOthers()) {
                titlePattern += " " + msg.adminModeBadge;
            }
        }
        Component title = miniMessage().deserialize(titlePattern);

        List<DialogBody> body = new ArrayList<>();
        if (currentState.statusMessage() != null) {
            body.add(DialogBody.plainMessage(currentState.statusMessage(), BODY_WIDTH));
        }

        Component summaryComp = miniMessage().deserialize(
                msg.inboxSummary,
                Placeholder.parsed("total", String.valueOf(page.totalItems())),
                Placeholder.parsed("unread", String.valueOf(unreadCount)),
                Placeholder.parsed("page", String.valueOf(page.page())),
                Placeholder.parsed("total_pages", String.valueOf(page.totalPages())));
        Component sortLabelComp = miniMessage().deserialize(
                msg.inboxSortLabel,
                Placeholder.component("sort", UiComponents.sortLabel(currentState.sort(), msg)));
        Component sortBadge = clicks.actionBadge(
                sortLabelComp,
                NamedTextColor.AQUA,
                miniMessage().deserialize(msg.inboxSortTooltip),
                () -> {
                    this.state = currentState.nextSort();
                    refresh();
                });
        Component refreshBadge = clicks.actionBadge(
                miniMessage().deserialize(msg.refreshButton),
                NamedTextColor.GRAY,
                null,
                this::refresh);
        body.add(DialogBody.plainMessage(
                summaryComp.append(Component.text("  ")).append(sortBadge).appendSpace().append(refreshBadge),
                BODY_WIDTH));

        List<Component> filterTabs = new ArrayList<>();
        for (InboxFilter filter : InboxFilter.values()) {
            Component filterLabel = miniMessage().deserialize(filter.label(msg));
            Component filterTooltip = miniMessage().deserialize(
                    msg.inboxFilterTooltip,
                    Placeholder.component("filter", filterLabel));
            filterTabs.add(clicks.tabBadge(
                    filterLabel,
                    filter == currentState.filter(),
                    filterTooltip,
                    () -> {
                        this.state = currentState.withFilter(filter);
                        refresh();
                    }));
        }
        if (currentState.hasActiveSearchOrFilter()) {
            filterTabs.add(clicks.actionBadge(
                    miniMessage().deserialize(msg.inboxClearFilterAction),
                    NamedTextColor.RED,
                    miniMessage().deserialize(msg.inboxClearFilterTooltip),
                    () -> {
                        this.state = currentState.clearSearchAndFilter();
                        refresh();
                    }));
        }
        body.add(DialogBody.plainMessage(Component.join(JoinConfiguration.spaces(), filterTabs), BODY_WIDTH));

        if (page.isEmpty()) {
            body.add(DialogBody.plainMessage(miniMessage().deserialize(msg.inboxEmpty), BODY_WIDTH));
        } else {
            for (Mail mail : page.items()) {
                Component mailLabel = UiComponents.mailButtonLabel(mail, 28, msg)
                        .append(Component.text(" - " + mail.sender().name(), NamedTextColor.GRAY));
                Component tooltip = UiComponents.mailTooltip(mail, msg)
                        .append(Component.newline())
                        .append(miniMessage().deserialize(msg.inboxClickToOpen));
                Component row = clicks.link(
                        mailLabel,
                        tooltip,
                        () -> navigator.push(new MailDetailDialogScreen(
                                viewer,
                                navigator,
                                currentState.owner(),
                                mail,
                                mailService)));
                if (isOwnInbox() && mail.hasClaimableAttachments()) {
                    row = row.appendSpace().append(clicks.actionBadge(
                            miniMessage().deserialize(msg.inboxQuickClaimAction),
                            NamedTextColor.GREEN,
                            miniMessage().deserialize(msg.inboxQuickClaimTooltip),
                            () -> handleQuickClaim(currentState, mail, msg)));
                }
                body.add(DialogBody.plainMessage(row, BODY_WIDTH));
            }
        }

        if (page.totalPages() > 1) {
            Component prev = page.hasPrevious()
                    ? clicks.actionBadge(
                            Component.text("◀ " + msg.previousPage),
                            NamedTextColor.AQUA,
                            null,
                            () -> {
                                this.state = currentState.withPage(page.page() - 1);
                                refresh();
                            })
                    : Component.text("[◀ " + msg.previousPage + "]", NamedTextColor.DARK_GRAY);
            Component center = Component.text("  " + page.page() + " / " + page.totalPages() + "  ", NamedTextColor.GRAY);
            Component next = page.hasNext()
                    ? clicks.actionBadge(
                            Component.text(msg.nextPage + " ▶"),
                            NamedTextColor.AQUA,
                            null,
                            () -> {
                                this.state = currentState.withPage(page.page() + 1);
                                refresh();
                            })
                    : Component.text("[" + msg.nextPage + " ▶]", NamedTextColor.DARK_GRAY);
            body.add(DialogBody.plainMessage(prev.append(center).append(next), BODY_WIDTH));
        }

        List<DialogInput> inputs = List.of(
                DialogInput.text("search", miniMessage().deserialize(msg.inboxSearchLabel))
                        .initial(currentState.searchText())
                        .maxLength(64)
                        .width(260)
                        .build());

        List<ActionButton> actions = new ArrayList<>();
        actions.add(DialogBuilderHelper.button(
                miniMessage().deserialize(msg.inboxApplySearchButton),
                BUTTON_WIDTH,
                (response, _) -> {
                    String query = Objects.requireNonNullElse(response.getText("search"), "");
                    this.state = currentState.withSearch(query, currentState.filter());
                    refresh();
                }));

        if (isOwnInbox()) {
            if (viewer.hasPermission("mailbox.send")) {
                actions.add(DialogBuilderHelper.button(
                        miniMessage().deserialize(msg.inboxComposeButton),
                        BUTTON_WIDTH,
                        (_, _) -> navigator.push(ComposeDialogScreen.forMail(
                                viewer,
                                navigator,
                                mailService,
                                MailBoxPaper.api().users(),
                                ""))));
            }
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.inboxBulkSelectButton),
                    BUTTON_WIDTH,
                    (_, _) -> {
                        this.state = currentState.enterSelectionMode();
                        refresh();
                    }));
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.notifySettingsButton),
                    BUTTON_WIDTH,
                    (_, _) -> navigator.push(new NotificationSettingsDialogScreen(
                            viewer, navigator, MailBoxPaper.notificationService()))));
        } else if (canManageOthers()) {
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.adminSendSystemButton),
                    BUTTON_WIDTH,
                    (_, _) -> navigator.push(ComposeDialogScreen.forAdminSystem(
                            viewer,
                            navigator,
                            mailService,
                            MailBoxPaper.api().users(),
                            currentState.owner().key().asMinimalString()))));
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.inboxBulkSelectButton),
                    BUTTON_WIDTH,
                    (_, _) -> {
                        this.state = currentState.enterSelectionMode();
                        refresh();
                    }));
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

    private void handleQuickClaim(InboxState currentState, Mail mail, Messages msg) {
        mailService.claimAllAttachments(viewer.getUniqueId(), List.of(mail.id()))
                .whenComplete((result, err) -> ThreadUtils.runSync(viewer, () -> {
                    if (err != null) {
                        this.state = currentState
                                .withStatus(Component.text(UiManager.describeError(err), NamedTextColor.RED));
                    } else {
                        Component banner = miniMessage().deserialize(
                                msg.inboxBulkClaimResult,
                                Placeholder.parsed("claimed", String.valueOf(result.attachmentsClaimed())),
                                Placeholder.parsed("mails", String.valueOf(result.mailsAffected())),
                                Placeholder.parsed("skipped", String.valueOf(result.attachmentsSkipped())));
                        this.state = currentState.withStatus(banner);
                    }
                    if (navigator.current().orElse(null) == this) {
                        refresh();
                    }
                }));
    }

    private Dialog createSelectModeDialog(InboxState currentState, Page<Mail> page, Messages msg) {
        String titlePattern = msg.inboxSelectModeTitle
                .replace("{page}", String.valueOf(page.page()))
                .replace("{total_pages}", String.valueOf(page.totalPages()));
        if (!isOwnInbox()) {
            titlePattern += " " + msg.inboxOwner.replace("{owner}", currentState.owner().name());
            if (canManageOthers()) {
                titlePattern += " " + msg.adminModeBadge;
            }
        }
        Component title = miniMessage().deserialize(
                titlePattern,
                Placeholder.parsed("count", String.valueOf(currentState.selectedIds().size())));

        List<DialogBody> body = new ArrayList<>();
        if (currentState.statusMessage() != null) {
            body.add(DialogBody.plainMessage(currentState.statusMessage(), 320));
        }
        body.add(DialogBody.plainMessage(
                miniMessage().deserialize(
                        msg.inboxSelectionSummary,
                        Placeholder.parsed("count", String.valueOf(currentState.selectedIds().size()))),
                320));
        if (page.isEmpty()) {
            body.add(DialogBody.plainMessage(miniMessage().deserialize(msg.inboxEmpty), 320));
        }

        List<Mail> pageMails = page.items();
        List<UUID> pageIds = pageMails.stream().map(Mail::id).toList();
        List<DialogInput> inputs = new ArrayList<>();
        for (Mail mail : pageMails) {
            Component label = UiComponents.mailButtonLabel(mail, 24, msg)
                    .append(Component.text(" - " + mail.sender().name(), NamedTextColor.GRAY));
            inputs.add(DialogInput.bool(selectionInputKey(mail.id()), label)
                    .initial(currentState.selectedIds().contains(mail.id()))
                    .build());
        }

        List<ActionButton> actions = new ArrayList<>();
        actions.add(DialogBuilderHelper.button(
                miniMessage().deserialize(msg.inboxSelectAllPageButton),
                BUTTON_WIDTH,
                (_, _) -> {
                    this.state = currentState.selectAllOnPage(pageIds);
                    refresh();
                }));
        actions.add(DialogBuilderHelper.button(
                miniMessage().deserialize(msg.inboxClearSelectionButton),
                BUTTON_WIDTH,
                (_, _) -> {
                    this.state = currentState.clearSelection();
                    refresh();
                }));

        boolean adminMode = canManageOthers();
        actions.add(DialogBuilderHelper.button(
                miniMessage().deserialize(msg.inboxBulkMarkReadButton),
                BUTTON_WIDTH,
                (response, _) -> handleBulkMarkRead(mergeSelection(currentState, pageIds, response), msg, true,
                        adminMode)));

        if (adminMode) {
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.adminBulkMarkUnreadButton),
                    BUTTON_WIDTH,
                    (response, _) -> handleBulkMarkRead(mergeSelection(currentState, pageIds, response), msg, false,
                            true)));
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.adminBulkClaimButton),
                    BUTTON_WIDTH,
                    (response, _) -> handleAdminBulkClaim(mergeSelection(currentState, pageIds, response), msg)));
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.adminBulkForceDeleteButton),
                    BUTTON_WIDTH,
                    (response, _) -> handleBulkDelete(mergeSelection(currentState, pageIds, response), msg, true)));
        } else {
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.inboxBulkClaimButton),
                    BUTTON_WIDTH,
                    (response, _) -> handleBulkClaim(mergeSelection(currentState, pageIds, response), msg)));
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.inboxBulkDeleteButton),
                    BUTTON_WIDTH,
                    (response, _) -> handleBulkDelete(mergeSelection(currentState, pageIds, response), msg, false)));
        }

        actions.add(DialogBuilderHelper.button(
                miniMessage().deserialize(msg.inboxBackToBrowseButton),
                BUTTON_WIDTH,
                (_, _) -> {
                    this.state = currentState.exitSelectionMode();
                    refresh();
                }));

        addPaginationButtons(actions, currentState, page, pageIds, msg);

        return Dialog.create(factory -> factory.empty()
                .base(DialogBuilderHelper.base(title, true)
                        .body(body)
                        .inputs(inputs)
                        .build())
                .type(DialogType.multiAction(actions)
                        .columns(2)
                        .exitAction(DialogBuilderHelper.button(
                                miniMessage().deserialize(msg.inboxBackToBrowseButton),
                                (_, _) -> {
                                    this.state = currentState.exitSelectionMode();
                                    refresh();
                                }))
                        .build()));
    }

    private void addPaginationButtons(
            List<ActionButton> actions,
            InboxState currentState,
            Page<Mail> page,
            List<UUID> pageIds,
            Messages msg) {
        if (page.totalPages() <= 1) {
            return;
        }
        if (page.hasPrevious()) {
            actions.add(DialogBuilderHelper.button(
                    Component.text("◀ " + msg.previousPage),
                    BUTTON_WIDTH,
                    (response, _) -> {
                        InboxState base = currentState.selectionMode()
                                ? mergeSelection(currentState, pageIds, response)
                                : currentState;
                        this.state = base.withPage(page.page() - 1);
                        refresh();
                    }));
        } else {
            actions.add(DialogBuilderHelper.button(
                    Component.text("◀ " + msg.previousPage, NamedTextColor.DARK_GRAY),
                    BUTTON_WIDTH,
                    (_, _) -> refresh()));
        }

        if (page.hasNext()) {
            actions.add(DialogBuilderHelper.button(
                    Component.text(msg.nextPage + " ▶"),
                    BUTTON_WIDTH,
                    (response, _) -> {
                        InboxState base = currentState.selectionMode()
                                ? mergeSelection(currentState, pageIds, response)
                                : currentState;
                        this.state = base.withPage(page.page() + 1);
                        refresh();
                    }));
        } else {
            actions.add(DialogBuilderHelper.button(
                    Component.text(msg.nextPage + " ▶", NamedTextColor.DARK_GRAY),
                    BUTTON_WIDTH,
                    (_, _) -> refresh()));
        }
    }

    static String selectionInputKey(UUID mailId) {
        return "sel_" + mailId.toString().replace("-", "");
    }

    private InboxState mergeSelection(InboxState currentState, List<UUID> pageIds, DialogResponseView response) {
        Set<UUID> checked = new LinkedHashSet<>();
        for (UUID id : pageIds) {
            if (Boolean.TRUE.equals(response.getBoolean(selectionInputKey(id)))) {
                checked.add(id);
            }
        }
        return currentState.mergePageSelection(pageIds, checked);
    }

    private void handleBulkMarkRead(InboxState merged, Messages msg, boolean read, boolean adminMode) {
        if (merged.selectedIds().isEmpty()) {
            this.state = merged.withStatus(miniMessage().deserialize(msg.inboxBulkNoneSelected));
            refresh();
            return;
        }
        CompletableFuture<BulkOperationResult> future = adminMode
                ? mailService.adminSetReadBulk(
                        PaperPlayerRuntime.actorLabel(viewer), merged.owner(), merged.selectedIds(), read)
                : mailService.markReadBulk(merged.selectedIds(), read);
        future.whenComplete((result, err) -> {
            if (err != null) {
                this.state = merged
                        .withStatus(Component.text(UiManager.describeError(err), NamedTextColor.RED));
            } else {
                String template = read ? msg.inboxBulkMarkReadResult : msg.adminBulkMarkUnreadResult;
                Component banner = miniMessage().deserialize(
                        template,
                        Placeholder.parsed("count", String.valueOf(result.succeeded())));
                this.state = merged.clearSelection().withStatus(banner);
            }
            refresh();
        });
    }

    private void handleBulkClaim(InboxState merged, Messages msg) {
        if (merged.selectedIds().isEmpty()) {
            this.state = merged.withStatus(miniMessage().deserialize(msg.inboxBulkNoneSelected));
            refresh();
            return;
        }
        mailService.claimAllAttachments(viewer.getUniqueId(), merged.selectedIds())
                .whenComplete((result, err) -> {
                    if (err != null) {
                        this.state = merged
                                .withStatus(Component.text(UiManager.describeError(err), NamedTextColor.RED));
                    } else {
                        Component banner = miniMessage().deserialize(
                                msg.inboxBulkClaimResult,
                                Placeholder.parsed("claimed", String.valueOf(result.attachmentsClaimed())),
                                Placeholder.parsed("mails", String.valueOf(result.mailsAffected())),
                                Placeholder.parsed("skipped", String.valueOf(result.attachmentsSkipped())));
                        this.state = merged.clearSelection().withStatus(banner);
                    }
                    if (navigator.current().orElse(null) == this) {
                        refresh();
                    }
                });
    }

    private void handleAdminBulkClaim(InboxState merged, Messages msg) {
        if (merged.selectedIds().isEmpty()) {
            this.state = merged.withStatus(miniMessage().deserialize(msg.inboxBulkNoneSelected));
            refresh();
            return;
        }
        this.state = merged;
        navigator.push(new ConfirmDialogScreen(
                viewer,
                navigator,
                miniMessage().deserialize(msg.adminBulkClaimConfirmTitle),
                miniMessage().deserialize(
                        msg.adminBulkClaimConfirmContent,
                        Placeholder.parsed("count", String.valueOf(merged.selectedIds().size()))),
                () -> mailService.adminClaimAllAttachments(viewer.getUniqueId(), merged.owner(), merged.selectedIds())
                        .whenComplete((result, err) -> {
                            if (err != null) {
                                this.state = merged
                                        .withStatus(Component.text(UiManager.describeError(err), NamedTextColor.RED));
                            } else {
                                Component banner = miniMessage().deserialize(
                                        msg.inboxBulkClaimResult,
                                        Placeholder.parsed("claimed", String.valueOf(result.attachmentsClaimed())),
                                        Placeholder.parsed("mails", String.valueOf(result.mailsAffected())),
                                        Placeholder.parsed("skipped", String.valueOf(result.attachmentsSkipped())));
                                this.state = merged.clearSelection().withStatus(banner);
                            }
                            navigator.pop();
                        })));
    }

    private void handleBulkDelete(InboxState merged, Messages msg, boolean force) {
        if (merged.selectedIds().isEmpty()) {
            this.state = merged.withStatus(miniMessage().deserialize(msg.inboxBulkNoneSelected));
            refresh();
            return;
        }
        this.state = merged;
        Component confirmTitle = miniMessage().deserialize(
                force ? msg.adminBulkForceDeleteConfirmTitle : msg.inboxBulkDeleteConfirmTitle);
        Component confirmContent = miniMessage().deserialize(
                force ? msg.adminBulkForceDeleteConfirmContent : msg.inboxBulkDeleteConfirmContent,
                Placeholder.parsed("count", String.valueOf(merged.selectedIds().size())));
        navigator.push(new ConfirmDialogScreen(
                viewer,
                navigator,
                confirmTitle,
                confirmContent,
                () -> {
                    CompletableFuture<BulkOperationResult> future = force
                            ? mailService.adminDeleteBulk(
                                    PaperPlayerRuntime.actorLabel(viewer), merged.owner(), merged.selectedIds(), true)
                            : mailService.deleteBulk(merged.selectedIds(), true);
                    future.whenComplete((result, err) -> {
                        if (err != null) {
                            this.state = merged
                                    .withStatus(Component.text(UiManager.describeError(err), NamedTextColor.RED));
                        } else {
                            Component banner = miniMessage().deserialize(
                                    msg.inboxBulkDeleteResult,
                                    Placeholder.parsed("deleted", String.valueOf(result.succeeded())),
                                    Placeholder.parsed("skipped", String.valueOf(result.skipped())));
                            this.state = merged.clearSelection().withStatus(banner);
                        }
                        navigator.pop();
                    });
                }));
    }

    private record LoadedInbox(Page<Mail> page, long unreadCount) {
    }
}
