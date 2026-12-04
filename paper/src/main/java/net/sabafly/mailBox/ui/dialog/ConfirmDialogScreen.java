package net.sabafly.mailBox.ui.dialog;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.sabafly.mailBox.ui.core.ScreenNavigator;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.sabafly.mailBox.MailBox.messages;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public class ConfirmDialogScreen extends DialogScreen {

        private final Component title;
        private final Component content;
        private final Runnable onConfirm;
        private final Runnable onCancel;

        public ConfirmDialogScreen(
                        Player viewer,
                        ScreenNavigator navigator,
                        Component title,
                        Component content,
                        Runnable onConfirm) {
                this(viewer, navigator, title, content, onConfirm, navigator::pop);
        }

        public ConfirmDialogScreen(
                        Player viewer,
                        ScreenNavigator navigator,
                        Component title,
                        Component content,
                        Runnable onConfirm,
                        Runnable onCancel) {
                super(viewer, navigator);
                this.title = Objects.requireNonNull(title, "title");
                this.content = Objects.requireNonNull(content, "content");
                this.onConfirm = Objects.requireNonNull(onConfirm, "onConfirm");
                this.onCancel = Objects.requireNonNull(onCancel, "onCancel");
        }

        @Override
        protected CompletableFuture<Dialog> buildDialog() {
                Dialog dialog = Dialog.create(factory -> factory.empty()
                                .base(DialogBase.builder(title)
                                                .canCloseWithEscape(false)
                                                .body(List.of(DialogBody.plainMessage(content, 300)))
                                                .build())
                                .type(DialogType.confirmation(
                                                DialogBuilderHelper.button(
                                                                miniMessage().deserialize(messages().submitButton),
                                                                (_, _) -> onConfirm.run()),
                                                DialogBuilderHelper.button(
                                                                miniMessage().deserialize(messages().cancelButton),
                                                                (_, _) -> onCancel.run()))));
                return CompletableFuture.completedFuture(dialog);
        }
}
