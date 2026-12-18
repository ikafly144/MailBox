package net.sabafly.mailbox.paper.ui.template;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.TextDialogInput;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.paper.utils.EconomyUtils;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.common.mail.MailTemplateImpl;
import net.sabafly.mailbox.common.model.SystemMailUser;
import net.sabafly.mailbox.common.service.TemplateServiceImpl;
import net.sabafly.mailbox.paper.ui.core.ScreenNavigator;
import net.sabafly.mailbox.paper.ui.core.UiManager;
import net.sabafly.mailbox.paper.ui.dialog.DialogBuilderHelper;
import net.sabafly.mailbox.paper.ui.dialog.DialogScreen;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.service.UserService;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.sabafly.mailbox.paper.MailBoxPaper.messages;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public class TemplateBasicEditDialogScreen extends DialogScreen {

    private static final int BUTTON_WIDTH = DialogBuilderHelper.DEFAULT_TWO_COL_WIDTH;
    private static final int BODY_WIDTH = DialogBuilderHelper.DEFAULT_BODY_WIDTH;

    private final MailTemplateImpl template;
    private final TemplateServiceImpl templateService;
    private final UserService userService;
    private final Consumer<Component> onSavedBanner;

    private String senderInput;
    private String subjectInput;
    private String contentInput;
    private String codPriceInput;
    private @Nullable Component errorMessage;

    public TemplateBasicEditDialogScreen(
            Player viewer,
            ScreenNavigator navigator,
            MailTemplateImpl template,
            TemplateServiceImpl templateService,
            UserService userService,
            Consumer<Component> onSavedBanner) {
        super(viewer, navigator);
        this.template = Objects.requireNonNull(template, "template");
        this.templateService = Objects.requireNonNull(templateService, "templateService");
        this.userService = Objects.requireNonNull(userService, "userService");
        this.onSavedBanner = Objects.requireNonNull(onSavedBanner, "onSavedBanner");
        this.senderInput = template.sender().id().equals(SystemMailUser.SYSTEM_UUID)
                ? ""
                : template.sender().key().asMinimalString();
        this.subjectInput = template.subject();
        this.contentInput = template.content();
        this.codPriceInput = template.codPrice() > 0.0 ? String.valueOf(template.codPrice()) : "";
    }

    @Override
    protected CompletableFuture<Dialog> buildDialog() {
        Messages msg = messages();

        List<DialogBody> body = new ArrayList<>();
        if (errorMessage != null) {
            body.add(DialogBody.plainMessage(errorMessage, BODY_WIDTH));
        }

        List<DialogInput> inputs = new ArrayList<>();
        inputs.add(DialogInput.text("sender", miniMessage().deserialize(msg.templateSenderInputLabel))
                .initial(senderInput)
                .maxLength(64)
                .width(260)
                .build());
        inputs.add(DialogInput.text("subject", miniMessage().deserialize(msg.composeSubjectLabel))
                .initial(subjectInput)
                .maxLength(80)
                .width(260)
                .build());
        inputs.add(DialogInput.text("content", miniMessage().deserialize(msg.composeContentLabel))
                .initial(contentInput)
                .multiline(TextDialogInput.MultilineOptions.create(null, 80))
                .maxLength(2000)
                .width(260)
                .build());
        if (EconomyUtils.isAvailable()) {
            inputs.add(DialogInput.text("cod_price", miniMessage().deserialize(msg.composeCodPriceLabel))
                    .initial(codPriceInput)
                    .maxLength(32)
                    .width(260)
                    .build());
        }

        ActionButton saveButton = DialogBuilderHelper.button(
                miniMessage().deserialize(msg.templateSaveButton),
                BUTTON_WIDTH,
                (response, _) -> handleSave(response, msg));
        ActionButton cancelButton = DialogBuilderHelper.button(
                miniMessage().deserialize(msg.cancelButton),
                (_, _) -> navigator.pop());

        Dialog dialog = Dialog.create(factory -> factory.empty()
                .base(DialogBuilderHelper.base(miniMessage().deserialize(msg.templateBasicEditTitle), true)
                        .body(body)
                        .inputs(inputs)
                        .build())
                .type(DialogBuilderHelper.multiActionOrNotice(List.of(saveButton), cancelButton, 1)));
        return CompletableFuture.completedFuture(dialog);
    }

    @SuppressWarnings("PatternValidation")
    private void handleSave(DialogResponseView response, Messages msg) {
        this.senderInput = Objects.requireNonNullElse(response.getText("sender"), "").trim();
        this.subjectInput = Objects.requireNonNullElse(response.getText("subject"), "").trim();
        this.contentInput = Objects.requireNonNullElse(response.getText("content"), "").trim();
        String rawCod = response.getText("cod_price");
        if (rawCod != null) {
            this.codPriceInput = rawCod.trim();
        }

        if (subjectInput.isBlank()) {
            this.errorMessage = miniMessage().deserialize(msg.emptyInputError);
            refresh();
            return;
        }

        double codPrice = 0.0;
        if (!codPriceInput.isBlank()) {
            try {
                codPrice = Double.parseDouble(codPriceInput);
            } catch (NumberFormatException e) {
                this.errorMessage = miniMessage().deserialize(msg.composeInvalidCodPrice);
                refresh();
                return;
            }
            if (!Double.isFinite(codPrice) || codPrice < 0.0) {
                this.errorMessage = miniMessage().deserialize(msg.composeInvalidCodPrice);
                refresh();
                return;
            }
        }
        if (codPrice > 0.0 && template.attachmentsInternal().stream()
                .anyMatch(a -> a.getType().equals(AttachmentType.CURRENCY))) {
            this.errorMessage = miniMessage().deserialize(msg.templateCodVaultForbidden);
            refresh();
            return;
        }

        CompletableFuture<MailUser> senderFuture;
        if (senderInput.isBlank()) {
            senderFuture = CompletableFuture.completedFuture(SystemMailUser.SYSTEM_USER);
        } else {
            String normalized = senderInput.toLowerCase(Locale.ROOT);
            if (!Key.parseable(normalized)) {
                this.errorMessage = miniMessage().deserialize(msg.templateInvalidSenderError);
                refresh();
                return;
            }
            Key key = Key.key(normalized);
            senderFuture = userService.findByAddress(key).thenApply(opt -> opt.orElseThrow(
                    () -> new IllegalArgumentException("NOT_FOUND:" + senderInput)));
        }

        double finalCodPrice = codPrice;
        senderFuture.thenCompose(resolvedSender -> {
            template.setSender(resolvedSender);
            template.setSubject(subjectInput);
            template.setContent(contentInput);
            template.setCodPrice(finalCodPrice);
            return templateService.update(template);
        }).whenComplete((_, err) -> {
            if (err != null) {
                Throwable root = err.getCause() != null ? err.getCause() : err;
                if (root instanceof IllegalArgumentException iae
                        && iae.getMessage() != null
                        && iae.getMessage().startsWith("NOT_FOUND:")) {
                    this.errorMessage = miniMessage().deserialize(
                            msg.templateSenderNotFoundError,
                            Placeholder.unparsed("sender", senderInput));
                } else {
                    this.errorMessage = Component.text(UiManager.describeError(err), NamedTextColor.RED);
                }
                refresh();
                return;
            }
            onSavedBanner.accept(miniMessage().deserialize(msg.templateUpdatedBanner));
            ThreadUtils.runSync(viewer, () -> {
                if (navigator.current().orElse(null) == this) {
                    navigator.pop();
                }
            });
        });
    }
}
