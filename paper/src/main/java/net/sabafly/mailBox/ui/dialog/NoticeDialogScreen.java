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
public class NoticeDialogScreen extends DialogScreen {

    private final Component title;
    private final Component content;

    public NoticeDialogScreen(Player viewer, ScreenNavigator navigator, Component title, Component content) {
        super(viewer, navigator);
        this.title = Objects.requireNonNull(title, "title");
        this.content = Objects.requireNonNull(content, "content");
    }

    @Override
    protected CompletableFuture<Dialog> buildDialog() {
        Dialog dialog = Dialog.create(factory -> factory.empty()
                .base(DialogBase.builder(title)
                        .canCloseWithEscape(false)
                        .body(List.of(DialogBody.plainMessage(content, 300)))
                        .build())
                .type(DialogType.notice(DialogBuilderHelper.button(
                        miniMessage().deserialize(messages().closeButton),
                        (_, _) -> navigator.pop()
                ))));
        return CompletableFuture.completedFuture(dialog);
    }
}
