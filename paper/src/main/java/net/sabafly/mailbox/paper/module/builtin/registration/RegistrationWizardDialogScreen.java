package net.sabafly.mailbox.paper.module.builtin.registration;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.paper.mail.PlayerMailUser;
import net.sabafly.mailbox.paper.ui.core.ScreenNavigator;
import net.sabafly.mailbox.paper.ui.dialog.DialogBuilderHelper;
import net.sabafly.mailbox.paper.ui.dialog.DialogScreen;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.service.UserService;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;

/**
 * Simple Paper Dialog confirmation screen presented to unregistered players
 * by {@link RegistrationWizardModule}.
 */
@SuppressWarnings("UnstableApiUsage")
@NullMarked
final class RegistrationWizardDialogScreen extends DialogScreen {

    private final UserService userService;
    private final Runnable onRegistered;

    RegistrationWizardDialogScreen(
            Player viewer,
            ScreenNavigator navigator,
            UserService userService,
            Runnable onRegistered) {
        super(viewer, navigator);
        this.userService = Objects.requireNonNull(userService, "userService");
        this.onRegistered = Objects.requireNonNull(onRegistered, "onRegistered");
    }

    @Override
    protected CompletableFuture<Dialog> buildDialog() {
        Messages msg = MailBoxPaper.messages();
        String address = PlayerMailUser.keyOf(viewer).asMinimalString();

        Component title = miniMessage().deserialize(msg.registrationWizardTitle);
        Component description = miniMessage().deserialize(msg.registrationWizardDescription);
        Component addressLine = miniMessage().deserialize(
                msg.registrationWizardAddress,
                Placeholder.unparsed("address", address));

        Dialog dialog = Dialog.create(factory -> factory.empty()
                .base(DialogBuilderHelper.base(title, false)
                        .body(List.of(
                                DialogBody.plainMessage(description, 300),
                                DialogBody.plainMessage(addressLine, 300)))
                        .build())
                .type(DialogType.confirmation(
                        DialogBuilderHelper.button(
                                miniMessage().deserialize(msg.registrationWizardConfirmButton),
                                (_, _) -> handleConfirm()),
                        DialogBuilderHelper.button(
                                miniMessage().deserialize(msg.registrationWizardCancelButton),
                                (_, _) -> navigator.pop()))));
        return CompletableFuture.completedFuture(dialog);
    }

    private void handleConfirm() {
        userService.registerPlayer(viewer.getUniqueId(), viewer.getName())
                .whenComplete((user, throwable) -> ThreadUtils.runSync(viewer, () -> {
                    Messages msg = MailBoxPaper.messages();
                    if (throwable != null) {
                        Throwable root = unwrap(throwable);
                        if (root instanceof MailException mailException) {
                            if (mailException.errorCode() == MailException.ErrorCode.CANCELLED) {
                                viewer.sendMessage(miniMessage().deserialize(msg.registrationWizardCancelled));
                                return;
                            }
                            if (mailException.errorCode() == MailException.ErrorCode.USER_ALREADY_EXISTS) {
                                viewer.sendMessage(miniMessage().deserialize(msg.userAlreadyRegistered));
                                onRegistered.run();
                                return;
                            }
                        }
                        MailBoxPaper.logger().error("Failed to register player {} via registration wizard", viewer.getName(), throwable);
                        viewer.sendMessage(miniMessage().deserialize(msg.registrationWizardFailed));
                        return;
                    }
                    viewer.sendMessage(miniMessage().deserialize(
                            msg.registrationWizardSuccess,
                            Placeholder.unparsed("address", user.key().asMinimalString())));
                    onRegistered.run();
                }));
    }

    private static Throwable unwrap(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current;
    }
}
