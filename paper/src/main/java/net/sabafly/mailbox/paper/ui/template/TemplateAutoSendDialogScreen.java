package net.sabafly.mailbox.paper.ui.template;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.common.mail.MailTemplateImpl;
import net.sabafly.mailbox.common.service.TemplateServiceImpl;
import net.sabafly.mailbox.paper.ui.core.ScreenNavigator;
import net.sabafly.mailbox.paper.ui.core.UiManager;
import net.sabafly.mailbox.paper.ui.dialog.DialogBuilderHelper;
import net.sabafly.mailbox.paper.ui.dialog.DialogScreen;
import net.sabafly.mailbox.common.utils.DateUtils;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.sabafly.mailbox.paper.MailBoxPaper.messages;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public class TemplateAutoSendDialogScreen extends DialogScreen {

    private static final int BUTTON_WIDTH = DialogBuilderHelper.DEFAULT_TWO_COL_WIDTH;
    private static final int BODY_WIDTH = DialogBuilderHelper.DEFAULT_BODY_WIDTH;

    private final MailTemplateImpl template;
    private final TemplateServiceImpl templateService;
    private final Consumer<Component> onSavedBanner;

    private boolean enabled;
    private String startTimeInput;
    private String endTimeInput;
    private String intervalInput;
    private String permissionInput;
    private @Nullable Component errorMessage;

    public TemplateAutoSendDialogScreen(
            Player viewer,
            ScreenNavigator navigator,
            MailTemplateImpl template,
            TemplateServiceImpl templateService,
            Consumer<Component> onSavedBanner) {
        super(viewer, navigator);
        this.template = Objects.requireNonNull(template, "template");
        this.templateService = Objects.requireNonNull(templateService, "templateService");
        this.onSavedBanner = Objects.requireNonNull(onSavedBanner, "onSavedBanner");
        this.enabled = template.autoSend();
        this.startTimeInput = Optional.ofNullable(template.startTime()).map(DateUtils::format).orElse("");
        this.endTimeInput = Optional.ofNullable(template.endTime()).map(DateUtils::format).orElse("");
        this.intervalInput = Optional.ofNullable(template.interval()).map(DateUtils::formatDuration).orElse("");
        this.permissionInput = Objects.requireNonNullElse(template.permission(), "");
    }

    @Override
    protected CompletableFuture<Dialog> buildDialog() {
        Messages msg = messages();
        String dateFormat = MailBoxPaper.config().mail.dateFormat;
        String exampleDate = DateUtils.format(LocalDateTime.now().withSecond(0).withNano(0));

        List<DialogBody> body = new ArrayList<>();
        if (errorMessage != null) {
            body.add(DialogBody.plainMessage(errorMessage, BODY_WIDTH));
        }
        body.add(DialogBody.plainMessage(
                miniMessage().deserialize(
                        msg.templateAutoSendHelp,
                        Placeholder.unparsed("format", dateFormat),
                        Placeholder.unparsed("example", exampleDate)),
                BODY_WIDTH));

        List<DialogInput> inputs = List.of(
                DialogInput.bool("enabled", miniMessage().deserialize(msg.templateAutoSendEnableLabel))
                        .initial(enabled)
                        .build(),
                DialogInput.text("start_time", miniMessage().deserialize(msg.templateStartTimeInputLabel))
                        .initial(startTimeInput)
                        .maxLength(32)
                        .width(260)
                        .build(),
                DialogInput.text("end_time", miniMessage().deserialize(msg.templateEndTimeInputLabel))
                        .initial(endTimeInput)
                        .maxLength(32)
                        .width(260)
                        .build(),
                DialogInput.text("interval", miniMessage().deserialize(msg.templateIntervalInputLabel))
                        .initial(intervalInput)
                        .maxLength(24)
                        .width(260)
                        .build(),
                DialogInput.text("permission", miniMessage().deserialize(msg.templatePermissionInputLabel))
                        .initial(permissionInput)
                        .maxLength(80)
                        .width(260)
                        .build());

        List<ActionButton> actions = List.of(
                DialogBuilderHelper.button(
                        miniMessage().deserialize(msg.templateSaveButton),
                        BUTTON_WIDTH,
                        (response, _) -> handleSave(response, msg, dateFormat)),
                DialogBuilderHelper.button(
                        miniMessage().deserialize(msg.templateAutoSendClearButton),
                        BUTTON_WIDTH,
                        (_, _) -> {
                            this.enabled = false;
                            this.startTimeInput = "";
                            this.endTimeInput = "";
                            this.intervalInput = "";
                            this.permissionInput = "";
                            this.errorMessage = null;
                            refresh();
                        }));

        ActionButton cancelButton = DialogBuilderHelper.button(
                miniMessage().deserialize(msg.cancelButton),
                (_, _) -> navigator.pop());

        Dialog dialog = Dialog.create(factory -> factory.empty()
                .base(DialogBuilderHelper.base(miniMessage().deserialize(msg.templateAutoSendTitle), true)
                        .body(body)
                        .inputs(inputs)
                        .build())
                .type(DialogBuilderHelper.multiActionOrNotice(actions, cancelButton, 2)));
        return CompletableFuture.completedFuture(dialog);
    }

    private void handleSave(DialogResponseView response, Messages msg, String dateFormat) {
        this.enabled = Boolean.TRUE.equals(response.getBoolean("enabled"));
        this.startTimeInput = Objects.requireNonNullElse(response.getText("start_time"), "").trim();
        this.endTimeInput = Objects.requireNonNullElse(response.getText("end_time"), "").trim();
        this.intervalInput = Objects.requireNonNullElse(response.getText("interval"), "").trim();
        this.permissionInput = Objects.requireNonNullElse(response.getText("permission"), "").trim();

        @Nullable LocalDateTime parsedStart = null;
        if (!startTimeInput.isBlank()) {
            try {
                parsedStart = DateUtils.parse(startTimeInput);
            } catch (DateTimeParseException e) {
                this.errorMessage = miniMessage().deserialize(
                        msg.templateAutoSendInvalidStartError,
                        Placeholder.unparsed("format", dateFormat));
                refresh();
                return;
            }
        }

        @Nullable LocalDateTime parsedEnd = null;
        if (!endTimeInput.isBlank()) {
            try {
                parsedEnd = DateUtils.parse(endTimeInput);
            } catch (DateTimeParseException e) {
                this.errorMessage = miniMessage().deserialize(
                        msg.templateAutoSendInvalidEndError,
                        Placeholder.unparsed("format", dateFormat));
                refresh();
                return;
            }
        }

        @Nullable Duration parsedInterval = null;
        if (!intervalInput.isBlank()) {
            Optional<Duration> opt = DateUtils.parseDuration(intervalInput);
            if (opt.isEmpty()) {
                this.errorMessage = miniMessage().deserialize(msg.templateAutoSendInvalidIntervalError);
                refresh();
                return;
            }
            parsedInterval = opt.get();
        }

        if (enabled && parsedStart == null) {
            parsedStart = LocalDateTime.now().withSecond(0).withNano(0);
        }

        if (parsedStart != null && parsedEnd != null && !parsedEnd.isAfter(parsedStart)) {
            this.errorMessage = miniMessage().deserialize(msg.templateAutoSendRangeError);
            refresh();
            return;
        }

        @Nullable String parsedPermission = permissionInput.isBlank() ? null : permissionInput;

        template.setAutoSend(enabled);
        template.setStartTime(parsedStart);
        template.setEndTime(parsedEnd);
        template.setInterval(parsedInterval);
        template.setPermission(parsedPermission);

        templateService.update(template).whenComplete((_, err) -> {
            if (err != null) {
                this.errorMessage = Component.text(UiManager.describeError(err), NamedTextColor.RED);
                refresh();
                return;
            }
            onSavedBanner.accept(miniMessage().deserialize(msg.templateAutoSendSavedBanner));
            ThreadUtils.runSync(viewer, () -> {
                if (navigator.current().orElse(null) == this) {
                    navigator.pop();
                }
            });
        });
    }
}
