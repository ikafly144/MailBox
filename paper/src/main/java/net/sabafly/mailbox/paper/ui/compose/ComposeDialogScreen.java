package net.sabafly.mailbox.paper.ui.compose;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.TextDialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.paper.commands.arguments.MailUserArgumentType;
import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import net.sabafly.mailbox.paper.mail.PaperAttachmentPreview;
import net.sabafly.mailbox.common.model.SystemMailUser;
import net.sabafly.mailbox.common.service.MailServiceImpl;
import net.sabafly.mailbox.paper.service.PaperPlayerRuntime;
import net.sabafly.mailbox.paper.ui.core.ScreenNavigator;
import net.sabafly.mailbox.paper.ui.core.UiComponents;
import net.sabafly.mailbox.paper.ui.core.UiManager;
import net.sabafly.mailbox.paper.ui.dialog.DialogBuilderHelper;
import net.sabafly.mailbox.paper.ui.dialog.DialogScreen;
import net.sabafly.mailbox.paper.utils.EconomyUtils;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.service.TemplateService;
import net.sabafly.mailbox.api.service.UserService;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.OptionalDouble;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.sabafly.mailbox.paper.MailBoxPaper.config;
import static net.sabafly.mailbox.paper.MailBoxPaper.messages;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public class ComposeDialogScreen extends DialogScreen {

    private static final int BUTTON_WIDTH = DialogBuilderHelper.DEFAULT_TWO_COL_WIDTH;

    private final @Nullable MailServiceImpl mailService;
    private final @Nullable UserService userService;
    private final @Nullable TemplateService templateService;
    private final ComposeState state;

    private ComposeDialogScreen(
            Player viewer,
            ScreenNavigator navigator,
            @Nullable MailServiceImpl mailService,
            @Nullable UserService userService,
            @Nullable TemplateService templateService,
            ComposeState state) {
        super(viewer, navigator);
        this.mailService = mailService;
        this.userService = userService;
        this.templateService = templateService;
        this.state = Objects.requireNonNull(state, "state");
    }

    public static ComposeDialogScreen forMail(
            Player viewer,
            ScreenNavigator navigator,
            MailServiceImpl mailService,
            UserService userService,
            String recipientAddress) {
        return new ComposeDialogScreen(
                viewer,
                navigator,
                Objects.requireNonNull(mailService, "mailService"),
                Objects.requireNonNull(userService, "userService"),
                null,
                new ComposeState(recipientAddress, "", "", List.of(), false));
    }

    public static ComposeDialogScreen forReply(
            Player viewer,
            ScreenNavigator navigator,
            MailServiceImpl mailService,
            UserService userService,
            String recipientAddress,
            String subject) {
        return forReply(viewer, navigator, mailService, userService, recipientAddress, subject, null);
    }

    public static ComposeDialogScreen forReply(
            Player viewer,
            ScreenNavigator navigator,
            MailServiceImpl mailService,
            UserService userService,
            String recipientAddress,
            String subject,
            @Nullable UUID replyToMailId) {
        return new ComposeDialogScreen(
                viewer,
                navigator,
                Objects.requireNonNull(mailService, "mailService"),
                Objects.requireNonNull(userService, "userService"),
                null,
                new ComposeState(recipientAddress, subject, "", List.of(), false, replyToMailId));
    }

    public static ComposeDialogScreen forTemplate(
            Player viewer,
            ScreenNavigator navigator,
            TemplateService templateService) {
        return new ComposeDialogScreen(
                viewer,
                navigator,
                null,
                null,
                Objects.requireNonNull(templateService, "templateService"),
                new ComposeState("", "", "", List.of(), true));
    }

    public static ComposeDialogScreen forAdminSystem(
            Player viewer,
            ScreenNavigator navigator,
            MailServiceImpl mailService,
            UserService userService,
            String recipientAddress) {
        return new ComposeDialogScreen(
                viewer,
                navigator,
                Objects.requireNonNull(mailService, "mailService"),
                Objects.requireNonNull(userService, "userService"),
                null,
                new ComposeState(recipientAddress, "", "", List.of(), false, null, true));
    }

    @Override
    protected CompletableFuture<Dialog> buildDialog() {
        Messages msg = messages();
        Config cfg = config();

        Component title = state.templateMode()
                ? miniMessage().deserialize(msg.createMailTemplate)
                : state.adminSystemMode()
                        ? miniMessage().deserialize(
                                msg.adminSendSystemTitle,
                                Placeholder.unparsed("target", state.recipientInput()))
                        : miniMessage().deserialize(msg.createMailMenuTitle);

        List<DialogBody> body = new ArrayList<>();
        if (state.errorMessage() != null) {
            body.add(DialogBody.plainMessage(state.errorMessage(), 320));
        }

        boolean codInputAvailable = isCodInputAvailable(cfg);
        OptionalDouble parsedCod = parseCodPrice(state.codPriceInput());
        double currentCodPrice = parsedCod.isPresent() ? parsedCod.getAsDouble() : 0.0;

        if (!state.templateMode() && !state.adminSystemMode() && EconomyUtils.isAvailable()
                && (cfg.mail.mailPrice > 0 || cfg.mail.attachmentPrice > 0
                        || (currentCodPrice > 0.0 && cfg.cod.sendFee > 0.0))) {
            double sendFee = (currentCodPrice > 0.0 && !viewer.hasPermission("mailbox.cod.fee.bypass"))
                    ? Math.max(0.0, cfg.cod.sendFee)
                    : 0.0;
            double totalPrice = cfg.mail.mailPrice + state.attachments().size() * cfg.mail.attachmentPrice + sendFee;
            String currency = EconomyUtils.currencyNamePlural();
            body.add(DialogBody.plainMessage(
                    miniMessage().deserialize(
                            msg.totalPriceInfo,
                            Placeholder.parsed("price", EconomyUtils.formatSafe(totalPrice)),
                            Placeholder.parsed("currency", currency)),
                    320));
        }

        if (codInputAvailable) {
            if (!state.templateMode() && !state.adminSystemMode()
                    && cfg.cod.sendFee > 0.0 && !viewer.hasPermission("mailbox.cod.fee.bypass")) {
                body.add(DialogBody.plainMessage(
                        miniMessage().deserialize(
                                msg.composeCodFeeInfo,
                                Placeholder.unparsed("fee", EconomyUtils.formatSafe(cfg.cod.sendFee))),
                        320));
            }
            if (cfg.cod.taxRate > 0.0) {
                body.add(DialogBody.plainMessage(
                        miniMessage().deserialize(
                                msg.composeCodTaxInfo,
                                Placeholder.unparsed("tax", String.valueOf(cfg.cod.taxRate))),
                        320));
            }
        }

        for (CommonAttachment<?> attachment : state.attachments()) {
            List<Component> lore = UiComponents.draftAttachmentLore(attachment, state.templateMode(), msg);
            Component desc = attachment.getName();
            if (!lore.isEmpty()) {
                desc = desc.append(Component.newline()).append(lore.getFirst());
            }
            body.add(DialogBody.item(PaperAttachmentPreview.resolve(attachment))
                    .description(DialogBody.plainMessage(desc, 260))
                    .showDecorations(true)
                    .showTooltip(true)
                    .build());
        }

        List<DialogInput> inputs = new ArrayList<>();
        if (!state.templateMode()) {
            inputs.add(DialogInput.text("recipient", miniMessage().deserialize(msg.sendMailRecipientInput))
                    .initial(state.recipientInput())
                    .maxLength(64)
                    .width(260)
                    .build());
        }
        inputs.add(DialogInput.text("subject", miniMessage().deserialize(msg.composeSubjectLabel))
                .initial(state.subject())
                .maxLength(80)
                .width(260)
                .build());
        inputs.add(DialogInput.text("content", miniMessage().deserialize(msg.composeContentLabel))
                .initial(state.content())
                .multiline(TextDialogInput.MultilineOptions.create(null, 80))
                .maxLength(2000)
                .width(260)
                .build());
        if (codInputAvailable) {
            inputs.add(DialogInput.text("cod_price", miniMessage().deserialize(msg.composeCodPriceLabel))
                    .initial(state.codPriceInput())
                    .maxLength(32)
                    .width(260)
                    .build());
        }

        List<ActionButton> actions = new ArrayList<>();
        actions.add(DialogBuilderHelper.button(
                miniMessage().deserialize(
                        msg.composeManageAttachmentsButton,
                        Placeholder.parsed("count", String.valueOf(state.attachments().size()))),
                BUTTON_WIDTH,
                (response, _) -> {
                    captureInputs(response);
                    state.setErrorMessage(null);
                    boolean codMode = parseCodPrice(state.codPriceInput()).orElse(0.0) > 0.0;
                    navigator.push(new AttachmentListDialogScreen(
                            viewer,
                            navigator,
                            state.attachments(),
                            state.templateMode(),
                            codMode,
                            updated -> {
                                state.attachments().clear();
                                state.attachments().addAll(updated);
                            }));
                }));

        actions.add(DialogBuilderHelper.button(
                miniMessage().deserialize(state.templateMode() ? msg.createMailTemplate : msg.send),
                BUTTON_WIDTH,
                (response, _) -> {
                    captureInputs(response);
                    if (state.templateMode()) {
                        submitTemplate(msg);
                    } else {
                        submitMail(msg);
                    }
                }));

        Dialog dialog = Dialog.create(factory -> factory.empty()
                .base(DialogBuilderHelper.base(title, true)
                        .body(body)
                        .inputs(inputs)
                        .build())
                .type(DialogType.multiAction(actions)
                        .columns(2)
                        .exitAction(DialogBuilderHelper.button(
                                miniMessage().deserialize(navigator.depth() > 1 ? msg.backButton : msg.cancelButton),
                                (_, _) -> closeOrPop()))
                        .build()));
        return CompletableFuture.completedFuture(dialog);
    }

    private boolean isCodInputAvailable(Config cfg) {
        if (!EconomyUtils.isAvailable()) {
            return false;
        }
        if (state.templateMode()) {
            return true;
        }
        if (state.adminSystemMode()) {
            return cfg.cod.enabled;
        }
        return cfg.cod.enabled && viewer.hasPermission("mailbox.cod.send");
    }

    private static OptionalDouble parseCodPrice(String raw) {
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return OptionalDouble.of(0.0);
        }
        try {
            double value = Double.parseDouble(trimmed);
            if (!Double.isFinite(value) || value < 0.0) {
                return OptionalDouble.empty();
            }
            return OptionalDouble.of(value);
        } catch (NumberFormatException e) {
            return OptionalDouble.empty();
        }
    }

    private void captureInputs(DialogResponseView response) {
        if (!state.templateMode()) {
            state.setRecipientInput(Objects.requireNonNullElse(response.getText("recipient"), "").trim());
        }
        state.setSubject(Objects.requireNonNullElse(response.getText("subject"), "").trim());
        state.setContent(Objects.requireNonNullElse(response.getText("content"), "").trim());
        String rawCod = response.getText("cod_price");
        if (rawCod != null) {
            state.setCodPriceInput(rawCod.trim());
        }
    }

    private void submitTemplate(Messages msg) {
        if (state.subject().isBlank() || state.content().isBlank()) {
            state.setErrorMessage(miniMessage().deserialize(msg.createMailTemplateError));
            refresh();
            return;
        }
        OptionalDouble parsedCod = parseCodPrice(state.codPriceInput());
        if (parsedCod.isEmpty()) {
            state.setErrorMessage(miniMessage().deserialize(msg.composeInvalidCodPrice));
            refresh();
            return;
        }
        double codPrice = parsedCod.getAsDouble();
        if (codPrice > 0.0 && state.attachments().stream().anyMatch(a -> a.getType().equals(AttachmentType.CURRENCY))) {
            state.setErrorMessage(miniMessage().deserialize(msg.composeCodVaultAttachmentForbidden));
            refresh();
            return;
        }
        Objects.requireNonNull(templateService).create(builder -> builder
                .subject(state.subject())
                .content(state.content())
                .attachments(state.attachments())
                .codPrice(codPrice))
                .whenComplete((_, err) -> {
                    if (err != null) {
                        state.setErrorMessage(Component.text(UiManager.describeError(err), NamedTextColor.RED));
                        refresh();
                    } else {
                        ThreadUtils.runSync(viewer, () -> {
                            viewer.sendMessage(miniMessage().deserialize(msg.createMailTemplateSuccess));
                            closeOrPop();
                        });
                    }
                });
    }

    @SuppressWarnings("PatternValidation")
    private void submitMail(Messages msg) {
        String recipientRaw = state.recipientInput().toLowerCase(Locale.ROOT);
        if (recipientRaw.isBlank()) {
            state.setErrorMessage(miniMessage().deserialize(msg.emptyInputError));
            refresh();
            return;
        }
        if (!Key.parseable(recipientRaw)) {
            state.setErrorMessage(miniMessage().deserialize(msg.invalidRecipientError));
            refresh();
            return;
        }
        if (state.content().isBlank()) {
            state.setErrorMessage(miniMessage().deserialize(msg.emptyContentError));
            refresh();
            return;
        }
        OptionalDouble parsedCod = parseCodPrice(state.codPriceInput());
        if (parsedCod.isEmpty()) {
            state.setErrorMessage(miniMessage().deserialize(msg.composeInvalidCodPrice));
            refresh();
            return;
        }
        double codPrice = parsedCod.getAsDouble();
        Config cfg = config();
        if (codPrice > 0.0) {
            if (!cfg.cod.enabled || !EconomyUtils.isAvailable()) {
                state.setErrorMessage(miniMessage().deserialize(msg.codDisabledError));
                refresh();
                return;
            }
            if (codPrice < cfg.cod.minPrice) {
                state.setErrorMessage(miniMessage().deserialize(
                        msg.composeCodPriceMinError,
                        Placeholder.unparsed("min", EconomyUtils.formatSafe(cfg.cod.minPrice))));
                refresh();
                return;
            }
            if (cfg.cod.maxPrice > 0.0 && codPrice > cfg.cod.maxPrice) {
                state.setErrorMessage(miniMessage().deserialize(
                        msg.composeCodPriceRangeError,
                        Placeholder.unparsed("min", EconomyUtils.formatSafe(cfg.cod.minPrice)),
                        Placeholder.unparsed("max", EconomyUtils.formatSafe(cfg.cod.maxPrice))));
                refresh();
                return;
            }
            if (state.attachments().isEmpty()) {
                state.setErrorMessage(miniMessage().deserialize(msg.composeCodRequiresAttachmentError));
                refresh();
                return;
            }
            if (state.attachments().stream().anyMatch(a -> a.getType().equals(AttachmentType.CURRENCY))) {
                state.setErrorMessage(miniMessage().deserialize(msg.composeCodVaultAttachmentForbidden));
                refresh();
                return;
            }
        }

        Key recipientKey = Key.key(recipientRaw);
        Objects.requireNonNull(userService).findByAddress(recipientKey)
                .thenCompose(optTarget -> {
                    if (optTarget.isEmpty()) {
                        state.setErrorMessage(miniMessage().deserialize(msg.notRegisteredError));
                        refresh();
                        return CompletableFuture.completedFuture(null);
                    }
                    var target = optTarget.get();
                    if (state.adminSystemMode()) {
                        return Objects.requireNonNull(mailService).adminSendMail(
                                PaperPlayerRuntime.actorLabel(viewer),
                                SystemMailUser.SYSTEM_USER,
                                target,
                                state.subject(),
                                state.content(),
                                List.copyOf(state.attachments()),
                                codPrice).thenAccept(_ -> ThreadUtils.runSync(viewer, () -> {
                                    viewer.sendMessage(miniMessage().deserialize(msg.createMailSuccess));
                                    closeOrPop();
                                }));
                    }
                    if (viewer.getUniqueId().equals(target.id()) && !viewer.hasPermission("mailbox.admin")) {
                        state.setErrorMessage(miniMessage().deserialize(msg.composeSendSelfError));
                        refresh();
                        return CompletableFuture.completedFuture(null);
                    }
                    if (!MailUserArgumentType.checkPermission(viewer, target.key())) {
                        state.setErrorMessage(miniMessage().deserialize(msg.notRegisteredError));
                        refresh();
                        return CompletableFuture.completedFuture(null);
                    }
                    return Objects.requireNonNull(mailService).sendFromPlayer(
                            viewer.getUniqueId(),
                            target,
                            state.subject(),
                            state.content(),
                            List.copyOf(state.attachments()),
                            codPrice,
                            state.replyToMailId()).thenAccept(_ -> ThreadUtils.runSync(viewer, () -> {
                                viewer.sendMessage(miniMessage().deserialize(msg.createMailSuccess));
                                closeOrPop();
                            }));
                })
                .exceptionally(err -> {
                    state.setErrorMessage(Component.text(UiManager.describeError(err), NamedTextColor.RED));
                    refresh();
                    return null;
                });
    }

    private void closeOrPop() {
        if (navigator.depth() > 1) {
            navigator.pop();
        } else {
            navigator.closeAll();
        }
    }
}
