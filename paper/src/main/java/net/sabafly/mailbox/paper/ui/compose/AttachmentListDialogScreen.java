package net.sabafly.mailbox.paper.ui.compose;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.api.extension.ResolvedCurrency;
import net.sabafly.mailbox.common.module.extension.CurrencyPermissions;
import net.sabafly.mailbox.common.module.extension.ModuleExtensions;
import net.sabafly.mailbox.common.mail.attachments.CommonCurrencyAttachment;
import java.util.regex.Matcher;
import java.math.BigDecimal;
import net.sabafly.mailbox.paper.module.extension.AttachmentUiContributor;
import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.common.configuration.type.Duration;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import net.sabafly.mailbox.paper.mail.PaperAttachmentPreview;
import net.sabafly.mailbox.paper.mail.attachments.ItemAttachment;
import net.sabafly.mailbox.paper.ui.core.DialogClickScope;
import net.sabafly.mailbox.paper.ui.core.ScreenNavigator;
import net.sabafly.mailbox.paper.ui.core.UiComponents;
import net.sabafly.mailbox.paper.ui.core.UiManager;
import net.sabafly.mailbox.paper.ui.dialog.DialogBuilderHelper;
import net.sabafly.mailbox.paper.ui.dialog.DialogScreen;
import net.sabafly.mailbox.paper.ui.dialog.TextInputDialogScreen;
import net.sabafly.mailbox.paper.ui.inventory.ItemPickerScreen;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.sabafly.mailbox.paper.MailBoxPaper.config;
import static net.sabafly.mailbox.paper.MailBoxPaper.messages;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public class AttachmentListDialogScreen extends DialogScreen {

    private static final int BUTTON_WIDTH = DialogBuilderHelper.DEFAULT_TWO_COL_WIDTH;
    private static final int BODY_WIDTH = DialogBuilderHelper.DEFAULT_BODY_WIDTH;
    private static final int ITEM_DESC_WIDTH = DialogBuilderHelper.DEFAULT_ITEM_DESC_WIDTH;

    private final List<CommonAttachment<?>> attachments;
    private final boolean templateMode;
    private final boolean codMode;
    private final @Nullable Consumer<List<CommonAttachment<?>>> onSave;
    private final @Nullable Function<List<CommonAttachment<?>>, CompletableFuture<Void>> onSaveAsync;
    private boolean saving;
    private @Nullable Component errorBanner;

    public AttachmentListDialogScreen(
            Player viewer,
            ScreenNavigator navigator,
            List<CommonAttachment<?>> initialAttachments,
            boolean templateMode,
            Consumer<List<CommonAttachment<?>>> onSave) {
        this(viewer, navigator, initialAttachments, templateMode, false, onSave);
    }

    public AttachmentListDialogScreen(
            Player viewer,
            ScreenNavigator navigator,
            List<CommonAttachment<?>> initialAttachments,
            boolean templateMode,
            boolean codMode,
            Consumer<List<CommonAttachment<?>>> onSave) {
        super(viewer, navigator);
        this.attachments = new ArrayList<>(Objects.requireNonNull(initialAttachments, "initialAttachments"));
        this.templateMode = templateMode;
        this.codMode = codMode;
        this.onSave = Objects.requireNonNull(onSave, "onSave");
        this.onSaveAsync = null;
    }

    private AttachmentListDialogScreen(
            Player viewer,
            ScreenNavigator navigator,
            List<CommonAttachment<?>> initialAttachments,
            boolean templateMode,
            boolean codMode,
            Function<List<CommonAttachment<?>>, CompletableFuture<Void>> onSaveAsync) {
        super(viewer, navigator);
        this.attachments = new ArrayList<>(Objects.requireNonNull(initialAttachments, "initialAttachments"));
        this.templateMode = templateMode;
        this.codMode = codMode;
        this.onSave = null;
        this.onSaveAsync = Objects.requireNonNull(onSaveAsync, "onSaveAsync");
    }

    public static AttachmentListDialogScreen withAsyncSave(
            Player viewer,
            ScreenNavigator navigator,
            List<CommonAttachment<?>> initialAttachments,
            boolean templateMode,
            boolean codMode,
            Function<List<CommonAttachment<?>>, CompletableFuture<Void>> onSaveAsync) {
        return new AttachmentListDialogScreen(
                viewer, navigator, initialAttachments, templateMode, codMode, onSaveAsync);
    }

    private boolean canAddMore(Config cfg) {
        return viewer.hasPermission("mailbox.attachment.admin") || attachments.size() < cfg.mail.maxAttachmentCount;
    }

    private void addAttachment(CommonAttachment<?> attachment, Config cfg) {
        if (!templateMode) {
            attachment.setExpireDuration(cfg.mail.getExpirationDuration());
        }
        attachments.add(attachment);
        errorBanner = null;
    }

    @Override
    protected CompletableFuture<Dialog> buildDialog(DialogClickScope clicks) {
        Messages msg = messages();
        Config cfg = config();

        List<DialogBody> body = new ArrayList<>();
        if (errorBanner != null) {
            body.add(DialogBody.plainMessage(errorBanner, BODY_WIDTH));
        }

        for (int i = 0; i < attachments.size(); i++) {
            int idx = i;
            CommonAttachment<?> attachment = attachments.get(i);
            List<Component> lore = UiComponents.draftAttachmentLore(attachment, templateMode, msg);
            List<Component> inlineBadges = new ArrayList<>();
            if (templateMode) {
                inlineBadges.add(clicks.actionBadge(
                        miniMessage().deserialize(msg.inlineExpirationAction),
                        NamedTextColor.AQUA,
                        miniMessage().deserialize(
                                msg.inlineExpirationTooltip,
                                Placeholder.component("name", attachment.getName())),
                        () -> openExpirationEditor(attachment, msg)));
            }
            inlineBadges.add(clicks.actionBadge(
                    miniMessage().deserialize(msg.inlineRemoveAction),
                    NamedTextColor.RED,
                    miniMessage().deserialize(
                            msg.inlineRemoveTooltip,
                            Placeholder.component("name", attachment.getName())),
                    () -> {
                        attachments.remove(idx);
                        refresh();
                    }));

            Component desc = attachment.getName()
                    .append(Component.newline())
                    .append(lore.getFirst())
                    .append(Component.newline())
                    .append(Component.join(JoinConfiguration.spaces(), inlineBadges));
            body.add(DialogBody.item(PaperAttachmentPreview.resolve(attachment))
                    .description(DialogBody.plainMessage(desc, ITEM_DESC_WIDTH))
                    .showDecorations(true)
                    .showTooltip(true)
                    .build());
        }

        List<ActionButton> actions = new ArrayList<>();

        if (viewer.hasPermission("mailbox.attachment.item")) {
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.attachmentAppendItem),
                    BUTTON_WIDTH,
                    (_, _) -> {
                        if (!canAddMore(cfg)) {
                            errorBanner = miniMessage().deserialize(msg.composeAttachmentLimitError);
                            refresh();
                            return;
                        }
                        navigator.push(ItemPickerScreen.forAttachmentItem(
                                viewer,
                                navigator,
                                miniMessage().deserialize(msg.attachmentAppendItem),
                                picked -> addAttachment(
                                        new ItemAttachment(picked, false, null, java.time.Duration.ZERO), cfg)));
                    }));
        }

        if (!codMode) {
            List<ResolvedCurrency> currencies = MailBoxPaper.tryExtensions()
                    .map(ModuleExtensions::availableCurrencies)
                    .orElse(List.of())
                    .stream()
                    .filter(c -> CurrencyPermissions.hasPermission(viewer::permissionValue, c.id()))
                    .toList();
            for (ResolvedCurrency resolvedCurrency : currencies) {
                String labelName = resolvedCurrency.currencyNamePlural();
                if (labelName.isBlank()) {
                    labelName = resolvedCurrency.id().asString();
                } else if (currencies.size() > 1) {
                    labelName = labelName + " (" + resolvedCurrency.id().asString() + ")";
                }
                Component title = miniMessage().deserialize(
                        msg.attachmentAppendVault
                                .replaceAll("\\{currency}", Matcher.quoteReplacement(labelName)));
                actions.add(DialogBuilderHelper.button(
                        title,
                        BUTTON_WIDTH,
                        (_, _) -> {
                            if (!canAddMore(cfg)) {
                                errorBanner = miniMessage().deserialize(msg.composeAttachmentLimitError);
                                refresh();
                                return;
                            }
                            navigator.push(new TextInputDialogScreen(
                                    viewer,
                                    navigator,
                                    title,
                                    raw -> {
                                        try {
                                            BigDecimal amount = new BigDecimal(raw.trim());
                                            if (amount.compareTo(BigDecimal.ZERO) <= 0
                                                    || !CommonCurrencyAttachment.isValidPlainLength(amount)) {
                                                errorBanner = miniMessage().deserialize(msg.composeInvalidVaultAmount);
                                                refresh();
                                                return;
                                            }
                                            addAttachment(CommonCurrencyAttachment.createNew(amount, resolvedCurrency.id()), cfg);
                                        } catch (NumberFormatException e) {
                                            errorBanner = miniMessage().deserialize(msg.composeInvalidVaultAmount);
                                            refresh();
                                        }
                                    }));
                        }));
            }
        }

                AttachmentUiContributor.Context contributorContext = new AttachmentUiContributor.Context() {
            @Override
            public Player viewer() {
                return viewer;
            }

            @Override
            public ScreenNavigator navigator() {
                return navigator;
            }

            @Override
            public Config config() {
                return cfg;
            }

            @Override
            public Messages messages() {
                return msg;
            }

            @Override
            public boolean codMode() {
                return codMode;
            }

            @Override
            public int buttonWidth() {
                return BUTTON_WIDTH;
            }

            @Override
            public boolean canAddMore() {
                return AttachmentListDialogScreen.this.canAddMore(cfg);
            }

            @Override
            public void addAttachment(CommonAttachment<?> attachment) {
                AttachmentListDialogScreen.this.addAttachment(attachment, cfg);
            }

            @Override
            public void showError(Component message) {
                errorBanner = message;
                refresh();
            }
        };
        MailBoxPaper.tryAttachmentContributors().ifPresent(ext -> {
            for (AttachmentUiContributor contributor : ext.uiContributors()) {
                if (contributor.isAvailable(viewer, codMode)) {
                    actions.addAll(contributor.buildButtons(contributorContext));
                }
            }
        });

        if (viewer.hasPermission("mailbox.attachment.command")) {
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.attachmentAppendCommand),
                    BUTTON_WIDTH,
                    (_, _) -> {
                        if (!canAddMore(cfg)) {
                            errorBanner = miniMessage().deserialize(msg.composeAttachmentLimitError);
                            refresh();
                            return;
                        }
                        navigator.push(new CommandAttachmentDialogScreen(
                                viewer,
                                navigator,
                                attachment -> addAttachment(attachment, cfg)));
                    }));
        }

        if (viewer.hasPermission("mailbox.attachment.message")) {
            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.attachmentAppendMessage),
                    BUTTON_WIDTH,
                    (_, _) -> {
                        if (!canAddMore(cfg)) {
                            errorBanner = miniMessage().deserialize(msg.composeAttachmentLimitError);
                            refresh();
                            return;
                        }
                        navigator.push(new MessageAttachmentDialogScreen(
                                viewer,
                                navigator,
                                attachment -> addAttachment(attachment, cfg)));
                    }));
        }

        ActionButton exitButton = DialogBuilderHelper.button(
                miniMessage().deserialize(msg.backButton),
                (_, _) -> handleExit());

        Dialog dialog = Dialog.create(factory -> factory.empty()
                .base(DialogBuilderHelper.base(miniMessage().deserialize(msg.attachmentMenuTitle), false)
                        .body(body)
                        .build())
                .type(DialogBuilderHelper.multiActionOrNotice(actions, exitButton, 2)));
        return CompletableFuture.completedFuture(dialog);
    }

    private void handleExit() {
        List<CommonAttachment<?>> snapshot = List.copyOf(attachments);
        if (onSaveAsync != null) {
            if (saving) {
                return;
            }
            saving = true;
            onSaveAsync.apply(snapshot).whenComplete((_, err) -> ThreadUtils.runSync(viewer, () -> {
                saving = false;
                if (err != null) {
                    errorBanner = Component.text(UiManager.describeError(err), NamedTextColor.RED);
                    if (navigator.current().orElse(null) == this) {
                        refresh();
                    }
                    return;
                }
                if (navigator.current().orElse(null) == this) {
                    navigator.pop();
                }
            }));
            return;
        }
        if (onSave != null) {
            onSave.accept(snapshot);
        }
        navigator.pop();
    }

    private void openExpirationEditor(CommonAttachment<?> att, Messages msg) {
        navigator.push(new TextInputDialogScreen(
                viewer,
                navigator,
                miniMessage().deserialize(msg.setExpiration),
                Optional.ofNullable(att.expireDuration())
                        .map(d -> Duration.of("%d%s".formatted(
                                d.toMinutes() == 0 ? d.toSeconds()
                                        : d.toHours() == 0 ? d.toMinutes() : d.toHours(),
                                d.toMinutes() == 0 ? "s" : d.toHours() == 0 ? "m" : "h")).value())
                        .orElse(null),
                false,
                30,
                raw -> {
                    try {
                        long sec = Duration.of(raw).seconds();
                        att.setExpireDuration(sec <= 0 ? null : java.time.Duration.ofSeconds(sec));
                    } catch (Exception e) {
                        errorBanner = Component.text(e.getMessage(), NamedTextColor.RED);
                    }
                }));
    }
}
