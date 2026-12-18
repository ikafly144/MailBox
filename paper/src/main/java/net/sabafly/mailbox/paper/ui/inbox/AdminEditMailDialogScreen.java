package net.sabafly.mailbox.paper.ui.inbox;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.TextDialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.common.service.MailServiceImpl;
import net.sabafly.mailbox.paper.service.PaperPlayerRuntime;
import net.sabafly.mailbox.paper.ui.core.ScreenNavigator;
import net.sabafly.mailbox.paper.ui.core.UiManager;
import net.sabafly.mailbox.paper.ui.dialog.DialogBuilderHelper;
import net.sabafly.mailbox.paper.ui.dialog.DialogScreen;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import net.sabafly.mailbox.api.model.Mail;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.sabafly.mailbox.paper.MailBoxPaper.messages;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public class AdminEditMailDialogScreen extends DialogScreen {

    private final UUID mailId;
    private final MailServiceImpl mailService;
    private String subject;
    private String content;
    private @Nullable Component errorBanner;

    public AdminEditMailDialogScreen(
            Player viewer,
            ScreenNavigator navigator,
            Mail mail,
            MailServiceImpl mailService) {
        super(viewer, navigator);
        Objects.requireNonNull(mail, "mail");
        this.mailId = mail.id();
        this.mailService = Objects.requireNonNull(mailService, "mailService");
        this.subject = mail.subject();
        this.content = mail.content();
    }

    @Override
    protected CompletableFuture<Dialog> buildDialog() {
        Messages msg = messages();
        List<DialogBody> body = new ArrayList<>();
        if (errorBanner != null) {
            body.add(DialogBody.plainMessage(errorBanner, 320));
        }

        List<DialogInput> inputs = List.of(
                DialogInput.text("subject", miniMessage().deserialize(msg.composeSubjectLabel))
                        .initial(subject)
                        .maxLength(80)
                        .width(260)
                        .build(),
                DialogInput.text("content", miniMessage().deserialize(msg.composeContentLabel))
                        .initial(content)
                        .multiline(TextDialogInput.MultilineOptions.create(null, 80))
                        .maxLength(2000)
                        .width(260)
                        .build());

        ActionButton submitButton = DialogBuilderHelper.button(
                miniMessage().deserialize(msg.submitButton),
                DialogBuilderHelper.DEFAULT_TWO_COL_WIDTH,
                (response, _) -> {
                    this.subject = Objects.requireNonNullElse(response.getText("subject"), "").trim();
                    this.content = Objects.requireNonNullElse(response.getText("content"), "").trim();
                    if (this.content.isBlank()) {
                        this.errorBanner = miniMessage().deserialize(msg.emptyContentError);
                        refresh();
                        return;
                    }
                    mailService.adminEditMail(PaperPlayerRuntime.actorLabel(viewer), mailId, this.subject, this.content)
                            .whenComplete((_, err) -> {
                                if (err != null) {
                                    this.errorBanner = Component.text(UiManager.describeError(err), NamedTextColor.RED);
                                    refresh();
                                } else {
                                    ThreadUtils.runSync(viewer, () -> {
                                        viewer.sendMessage(miniMessage().deserialize(msg.adminEditMailSuccess));
                                        navigator.pop();
                                    });
                                }
                            });
                });

        ActionButton cancelButton = DialogBuilderHelper.button(
                miniMessage().deserialize(msg.cancelButton),
                (_, _) -> navigator.pop());

        return CompletableFuture.completedFuture(Dialog.create(factory -> factory.empty()
                .base(DialogBuilderHelper.base(miniMessage().deserialize(msg.adminEditMailTitle), true)
                        .body(body)
                        .inputs(inputs)
                        .build())
                .type(DialogType.confirmation(submitButton, cancelButton))));
    }
}
