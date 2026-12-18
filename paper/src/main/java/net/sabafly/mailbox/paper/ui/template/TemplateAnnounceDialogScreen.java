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
import net.sabafly.mailbox.paper.ui.dialog.ConfirmDialogScreen;
import net.sabafly.mailbox.paper.ui.dialog.DialogBuilderHelper;
import net.sabafly.mailbox.paper.ui.dialog.DialogScreen;
import net.sabafly.mailbox.common.utils.DateUtils;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.sabafly.mailbox.paper.MailBoxPaper.messages;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public class TemplateAnnounceDialogScreen extends DialogScreen {

    private static final int BUTTON_WIDTH = DialogBuilderHelper.DEFAULT_TWO_COL_WIDTH;
    private static final int BODY_WIDTH = DialogBuilderHelper.DEFAULT_BODY_WIDTH;

    private final MailTemplateImpl template;
    private final TemplateServiceImpl templateService;
    private final Consumer<Component> onAnnouncedBanner;

    private String endAtInput = "";
    private @Nullable Component errorMessage;

    public TemplateAnnounceDialogScreen(
            Player viewer,
            ScreenNavigator navigator,
            MailTemplateImpl template,
            TemplateServiceImpl templateService,
            Consumer<Component> onAnnouncedBanner) {
        super(viewer, navigator);
        this.template = Objects.requireNonNull(template, "template");
        this.templateService = Objects.requireNonNull(templateService, "templateService");
        this.onAnnouncedBanner = Objects.requireNonNull(onAnnouncedBanner, "onAnnouncedBanner");
    }

    @Override
    protected CompletableFuture<Dialog> buildDialog() {
        return templateService.countRegisteredPlayers().thenApply(this::createDialog);
    }

    private Dialog createDialog(int registeredPlayers) {
        Messages msg = messages();
        String dateFormat = MailBoxPaper.config().mail.dateFormat;

        List<DialogBody> body = new ArrayList<>();
        if (errorMessage != null) {
            body.add(DialogBody.plainMessage(errorMessage, BODY_WIDTH));
        }
        body.add(DialogBody.plainMessage(
                miniMessage().deserialize(
                        msg.templateAnnounceInfo,
                        Placeholder.unparsed("template", template.subject()),
                        Placeholder.parsed("players", String.valueOf(registeredPlayers))),
                BODY_WIDTH));
        body.add(DialogBody.plainMessage(
                miniMessage().deserialize(
                        msg.templateAnnounceEndAtHelp,
                        Placeholder.unparsed("format", dateFormat)),
                BODY_WIDTH));

        List<DialogInput> inputs = List.of(
                DialogInput.text("end_at", miniMessage().deserialize(msg.templateAnnounceEndAtLabel))
                        .initial(endAtInput)
                        .maxLength(32)
                        .width(260)
                        .build());

        ActionButton submitButton = DialogBuilderHelper.button(
                miniMessage().deserialize(msg.templateAnnounceSubmitButton),
                BUTTON_WIDTH,
                (response, _) -> handleSubmit(response, registeredPlayers, msg, dateFormat));
        ActionButton cancelButton = DialogBuilderHelper.button(
                miniMessage().deserialize(msg.cancelButton),
                (_, _) -> navigator.pop());

        return Dialog.create(factory -> factory.empty()
                .base(DialogBuilderHelper.base(miniMessage().deserialize(msg.templateAnnounceTitle), true)
                        .body(body)
                        .inputs(inputs)
                        .build())
                .type(DialogBuilderHelper.multiActionOrNotice(List.of(submitButton), cancelButton, 1)));
    }

    private void handleSubmit(
            DialogResponseView response,
            int registeredPlayers,
            Messages msg,
            String dateFormat) {
        this.endAtInput = Objects.requireNonNullElse(response.getText("end_at"), "").trim();
        LocalDateTime now = LocalDateTime.now();
        @Nullable LocalDateTime parsedEndAt;
        try {
            parsedEndAt = DateUtils.parseEndAt(endAtInput, now);
        } catch (IllegalArgumentException e) {
            this.errorMessage = miniMessage().deserialize(
                    msg.templateAnnounceInvalidEndAtError,
                    Placeholder.unparsed("format", dateFormat));
            refresh();
            return;
        }
        if (parsedEndAt != null && !parsedEndAt.isAfter(now)) {
            this.errorMessage = miniMessage().deserialize(msg.templateAnnouncePastEndAtError);
            refresh();
            return;
        }

        Component confirmContent = parsedEndAt != null
                ? miniMessage().deserialize(
                        msg.templateAnnounceConfirmWithEndAt,
                        Placeholder.unparsed("template", template.subject()),
                        Placeholder.parsed("players", String.valueOf(registeredPlayers)),
                        Placeholder.unparsed("end_at", DateUtils.format(parsedEndAt)))
                : miniMessage().deserialize(
                        msg.templateAnnounceConfirmOneShot,
                        Placeholder.unparsed("template", template.subject()),
                        Placeholder.parsed("players", String.valueOf(registeredPlayers)));

        LocalDateTime finalEndAt = parsedEndAt;
        navigator.push(new ConfirmDialogScreen(
                viewer,
                navigator,
                miniMessage().deserialize(msg.templateAnnounceConfirmTitle),
                confirmContent,
                () -> templateService.announce(template.id(), finalEndAt).whenComplete((announcement, err) -> {
                    if (err != null) {
                        this.errorMessage = Component.text(UiManager.describeError(err), NamedTextColor.RED);
                        navigator.pop();
                        return;
                    }
                    Component banner = announcement.endAt() != null
                            ? miniMessage().deserialize(
                                    msg.templateAnnounceSuccessWithEndAt,
                                    Placeholder.unparsed("template", announcement.subject()),
                                    Placeholder.parsed("count", String.valueOf(announcement.deliveredCount())),
                                    Placeholder.unparsed("end_at", DateUtils.format(announcement.endAt())))
                            : miniMessage().deserialize(
                                    msg.templateAnnounceSuccess,
                                    Placeholder.unparsed("template", announcement.subject()),
                                    Placeholder.parsed("count", String.valueOf(announcement.deliveredCount())));
                    onAnnouncedBanner.accept(banner);
                    navigator.pop(2);
                })));
    }
}
