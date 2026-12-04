package net.sabafly.mailBox.ui.inbox;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.sabafly.mailBox.MailBox;
import net.sabafly.mailBox.configuration.Messages;
import net.sabafly.mailBox.service.MailServiceImpl;
import net.sabafly.mailBox.ui.compose.ComposeDialogScreen;
import net.sabafly.mailBox.ui.core.ScreenNavigator;
import net.sabafly.mailBox.ui.core.UiComponents;
import net.sabafly.mailBox.ui.core.UiManager;
import net.sabafly.mailBox.ui.dialog.ConfirmDialogScreen;
import net.sabafly.mailBox.ui.dialog.DialogBuilderHelper;
import net.sabafly.mailBox.ui.dialog.DialogScreen;
import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.query.Page;
import net.sabafly.mailbox.api.query.ReadFilter;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.sabafly.mailBox.MailBox.config;
import static net.sabafly.mailBox.MailBox.messages;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public class InboxDialogScreen extends DialogScreen {

    private static final int BUTTON_WIDTH = DialogBuilderHelper.DEFAULT_TWO_COL_WIDTH;

    private final MailServiceImpl mailService;
    private InboxState state;

    public InboxDialogScreen(
            Player viewer,
            ScreenNavigator navigator,
            MailUser owner,
            MailServiceImpl mailService
    ) {
        super(viewer, navigator);
        this.mailService = Objects.requireNonNull(mailService, "mailService");
        this.state = InboxState.initial(owner, Math.max(1, config().mail.inboxPageSize));
    }

    private boolean isOwnInbox() {
        return state.owner().id().equals(viewer.getUniqueId());
    }

    @Override
    protected CompletableFuture<Dialog> buildDialog() {
        if (isOwnInbox()) {
            mailService.clearNotifications(state.owner());
        }
        return loadAndBuild(state);
    }

    private CompletableFuture<Dialog> loadAndBuild(InboxState targetState) {
        CompletableFuture<Page<Mail>> pageFuture = mailService.queryInbox(targetState.owner(), targetState.toQuery());
        CompletableFuture<Long> unreadFuture = mailService.count(targetState.owner(), ReadFilter.UNREAD);

        return pageFuture.thenCombine(unreadFuture, (page, unreadCount) -> new LoadedInbox(page, unreadCount))
                .thenCompose(loaded -> {
                    int totalPages = loaded.page().totalPages();
                    if (targetState.page() > totalPages) {
                        InboxState clamped = targetState.withPage(totalPages);
                        this.state = clamped;
                        return loadAndBuild(clamped);
                    }
                    this.state = targetState;
                    return CompletableFuture.completedFuture(createDialog(targetState, loaded.page(), loaded.unreadCount()));
                });
    }

    private Dialog createDialog(InboxState currentState, Page<Mail> page, long unreadCount) {
        Messages msg = messages();
        if (currentState.selectionMode()) {
            return createSelectModeDialog(currentState, page, msg);
        }
        return createBrowseModeDialog(currentState, page, unreadCount, msg);
    }

    private Dialog createBrowseModeDialog(InboxState currentState, Page<Mail> page, long unreadCount, Messages msg) {
        String titlePattern = msg.inboxMenuTitle
                .replace("{page}", String.valueOf(page.page()))
                .replace("{total_pages}", String.valueOf(page.totalPages()));
        if (!isOwnInbox()) {
            titlePattern += " " + msg.inboxOwner.replace("{owner}", currentState.owner().name());
        }
        Component title = miniMessage().deserialize(titlePattern);

        List<DialogBody> body = new ArrayList<>();
        if (currentState.statusMessage() != null) {
            body.add(DialogBody.plainMessage(currentState.statusMessage(), 320));
        }
        body.add(DialogBody.plainMessage(
                miniMessage().deserialize(
                        msg.inboxSummary,
                        Placeholder.parsed("total", String.valueOf(page.totalItems())),
                        Placeholder.parsed("unread", String.valueOf(unreadCount)),
                        Placeholder.parsed("page", String.valueOf(page.page())),
                        Placeholder.parsed("total_pages", String.valueOf(page.totalPages()))
                ),
                320
        ));
        if (page.isEmpty()) {
            body.add(DialogBody.plainMessage(miniMessage().deserialize(msg.inboxEmpty), 320));
        }

        List<SingleOptionDialogInput.OptionEntry> filterEntries = new ArrayList<>();
        for (InboxFilter filter : InboxFilter.values()) {
            filterEntries.add(SingleOptionDialogInput.OptionEntry.create(
                    filter.id(),
                    miniMessage().deserialize(filter.label(msg)),
                    filter == currentState.filter()
            ));
        }

        List<DialogInput> inputs = List.of(
                DialogInput.text("search", miniMessage().deserialize(msg.inboxSearchLabel))
                        .initial(currentState.searchText())
                        .maxLength(64)
                        .width(260)
                        .build(),
                DialogInput.singleOption("filter", miniMessage().deserialize(msg.inboxFilterLabel), filterEntries)
                        .width(260)
                        .build()
        );

        List<ActionButton> actions = new ArrayList<>();
        actions.add(DialogBuilderHelper.button(
                miniMessage().deserialize(msg.inboxApplySearchButton),
                BUTTON_WIDTH,
                (response, _) -> {
                    String query = Objects.requireNonNullElse(response.getText("search"), "");
                    InboxFilter selectedFilter = InboxFilter.fromId(response.getText("filter"));
                    this.state = currentState.withSearch(query, selectedFilter);
                    refresh();
                }
        ));

        if (isOwnInbox()) {
            if (viewer.hasPermission("mailbox.send")) {
                actions.add(DialogBuilderHelper.button(
                        miniMessage().deserialize(msg.inboxComposeButton),
                        BUTTON_WIDTH,
                        (_, _) -> navigator.push(ComposeDialogScreen.forMail(
                                viewer,
                                navigator,
                                mailService,
                                MailBox.api().users(),
                                ""
                        ))
                ));
            } else {
                actions.add(DialogBuilderHelper.button(
                        miniMessage().deserialize(msg.refreshButton),
                        BUTTON_WIDTH,
                        (_, _) -> refresh()
                ));
            }
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.inboxBulkSelectButton),
                    BUTTON_WIDTH,
                    (_, _) -> {
                        this.state = currentState.enterSelectionMode();
                        refresh();
                    }
            ));
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.refreshButton),
                    BUTTON_WIDTH,
                    (_, _) -> refresh()
            ));
        } else {
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.refreshButton),
                    BUTTON_WIDTH,
                    (_, _) -> refresh()
            ));
        }

        addPaginationButtons(actions, currentState, page, List.of(), msg);

        for (Mail mail : page.items()) {
            actions.add(DialogBuilderHelper.button(
                    UiComponents.mailButtonLabel(mail, 22, msg),
                    UiComponents.mailTooltip(mail, msg),
                    BUTTON_WIDTH,
                    (_, _) -> navigator.push(new MailDetailDialogScreen(
                            viewer,
                            navigator,
                            currentState.owner(),
                            mail,
                            mailService
                    ))
            ));
        }

        return Dialog.create(factory -> factory.empty()
                .base(DialogBase.builder(title)
                        .canCloseWithEscape(true)
                        .body(body)
                        .inputs(inputs)
                        .build())
                .type(DialogType.multiAction(actions)
                        .columns(2)
                        .exitAction(DialogBuilderHelper.button(
                                miniMessage().deserialize(msg.closeButton),
                                (_, _) -> navigator.closeAll()
                        ))
                        .build()));
    }

    private Dialog createSelectModeDialog(InboxState currentState, Page<Mail> page, Messages msg) {
        String titlePattern = msg.inboxSelectModeTitle
                .replace("{page}", String.valueOf(page.page()))
                .replace("{total_pages}", String.valueOf(page.totalPages()));
        Component title = miniMessage().deserialize(
                titlePattern,
                Placeholder.parsed("count", String.valueOf(currentState.selectedIds().size()))
        );

        List<DialogBody> body = new ArrayList<>();
        if (currentState.statusMessage() != null) {
            body.add(DialogBody.plainMessage(currentState.statusMessage(), 320));
        }
        body.add(DialogBody.plainMessage(
                miniMessage().deserialize(
                        msg.inboxSelectionSummary,
                        Placeholder.parsed("count", String.valueOf(currentState.selectedIds().size()))
                ),
                320
        ));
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
                }
        ));
        actions.add(DialogBuilderHelper.button(
                miniMessage().deserialize(msg.inboxClearSelectionButton),
                BUTTON_WIDTH,
                (_, _) -> {
                    this.state = currentState.clearSelection();
                    refresh();
                }
        ));

        actions.add(DialogBuilderHelper.button(
                miniMessage().deserialize(msg.inboxBulkMarkReadButton),
                BUTTON_WIDTH,
                (response, _) -> handleBulkMarkRead(mergeSelection(currentState, pageIds, response), msg)
        ));
        actions.add(DialogBuilderHelper.button(
                miniMessage().deserialize(msg.inboxBulkClaimButton),
                BUTTON_WIDTH,
                (response, _) -> handleBulkClaim(mergeSelection(currentState, pageIds, response), msg)
        ));

        actions.add(DialogBuilderHelper.button(
                miniMessage().deserialize(msg.inboxBulkDeleteButton),
                BUTTON_WIDTH,
                (response, _) -> handleBulkDelete(mergeSelection(currentState, pageIds, response), msg)
        ));
        actions.add(DialogBuilderHelper.button(
                miniMessage().deserialize(msg.inboxBackToBrowseButton),
                BUTTON_WIDTH,
                (_, _) -> {
                    this.state = currentState.exitSelectionMode();
                    refresh();
                }
        ));

        addPaginationButtons(actions, currentState, page, pageIds, msg);

        return Dialog.create(factory -> factory.empty()
                .base(DialogBase.builder(title)
                        .canCloseWithEscape(true)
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
                                }
                        ))
                        .build()));
    }

    private void addPaginationButtons(
            List<ActionButton> actions,
            InboxState currentState,
            Page<Mail> page,
            List<UUID> pageIds,
            Messages msg
    ) {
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
                    }
            ));
        } else {
            actions.add(DialogBuilderHelper.button(
                    Component.text("◀ " + msg.previousPage, NamedTextColor.DARK_GRAY),
                    BUTTON_WIDTH,
                    (_, _) -> refresh()
            ));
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
                    }
            ));
        } else {
            actions.add(DialogBuilderHelper.button(
                    Component.text(msg.nextPage + " ▶", NamedTextColor.DARK_GRAY),
                    BUTTON_WIDTH,
                    (_, _) -> refresh()
            ));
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

    private void handleBulkMarkRead(InboxState merged, Messages msg) {
        if (merged.selectedIds().isEmpty()) {
            this.state = merged.withStatus(miniMessage().deserialize(msg.inboxBulkNoneSelected));
            refresh();
            return;
        }
        mailService.markReadBulk(merged.selectedIds(), true)
                .whenComplete((result, err) -> {
                    if (err != null) {
                        this.state = merged.withStatus(Component.text(UiManager.describeError(err), NamedTextColor.RED));
                    } else {
                        Component banner = miniMessage().deserialize(
                                msg.inboxBulkMarkReadResult,
                                Placeholder.parsed("count", String.valueOf(result.succeeded()))
                        );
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
        mailService.claimAllAttachments(viewer, merged.selectedIds())
                .whenComplete((result, err) -> {
                    if (err != null) {
                        this.state = merged.withStatus(Component.text(UiManager.describeError(err), NamedTextColor.RED));
                    } else {
                        Component banner = miniMessage().deserialize(
                                msg.inboxBulkClaimResult,
                                Placeholder.parsed("claimed", String.valueOf(result.attachmentsClaimed())),
                                Placeholder.parsed("mails", String.valueOf(result.mailsAffected())),
                                Placeholder.parsed("skipped", String.valueOf(result.attachmentsSkipped()))
                        );
                        this.state = merged.clearSelection().withStatus(banner);
                    }
                    if (navigator.current().orElse(null) == this) {
                        refresh();
                    }
                });
    }

    private void handleBulkDelete(InboxState merged, Messages msg) {
        if (merged.selectedIds().isEmpty()) {
            this.state = merged.withStatus(miniMessage().deserialize(msg.inboxBulkNoneSelected));
            refresh();
            return;
        }
        this.state = merged;
        Component confirmContent = miniMessage().deserialize(
                msg.inboxBulkDeleteConfirmContent,
                Placeholder.parsed("count", String.valueOf(merged.selectedIds().size()))
        );
        navigator.push(new ConfirmDialogScreen(
                viewer,
                navigator,
                miniMessage().deserialize(msg.inboxBulkDeleteConfirmTitle),
                confirmContent,
                () -> mailService.deleteBulk(merged.selectedIds(), true)
                        .whenComplete((result, err) -> {
                            if (err != null) {
                                this.state = merged.withStatus(Component.text(UiManager.describeError(err), NamedTextColor.RED));
                            } else {
                                Component banner = miniMessage().deserialize(
                                        msg.inboxBulkDeleteResult,
                                        Placeholder.parsed("deleted", String.valueOf(result.succeeded())),
                                        Placeholder.parsed("skipped", String.valueOf(result.skipped()))
                                );
                                this.state = merged.clearSelection().withStatus(banner);
                            }
                            navigator.pop();
                        })
        ));
    }

    private record LoadedInbox(Page<Mail> page, long unreadCount) {
    }
}
