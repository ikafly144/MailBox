package net.sabafly.mailBox.ui.dialog;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.TextDialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.sabafly.mailBox.ui.core.ScreenNavigator;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.sabafly.mailBox.MailBox.messages;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public class TextInputDialogScreen extends DialogScreen {

    private final Component title;
    private final String defaultText;
    private final boolean multiline;
    private final int maxLength;
    private final Consumer<String> onSubmit;

    public TextInputDialogScreen(
            Player viewer,
            ScreenNavigator navigator,
            Component title,
            @Nullable String defaultText,
            boolean multiline,
            int maxLength,
            Consumer<String> onSubmit
    ) {
        super(viewer, navigator);
        this.title = Objects.requireNonNull(title, "title");
        this.defaultText = defaultText == null ? "" : defaultText;
        this.multiline = multiline;
        this.maxLength = maxLength;
        this.onSubmit = Objects.requireNonNull(onSubmit, "onSubmit");
    }

    public TextInputDialogScreen(
            Player viewer,
            ScreenNavigator navigator,
            Component title,
            Consumer<String> onSubmit
    ) {
        this(viewer, navigator, title, "", false, 100, onSubmit);
    }

    @Override
    protected CompletableFuture<Dialog> buildDialog() {
        var inputBuilder = DialogInput.text("text", title)
                .initial(defaultText)
                .maxLength(maxLength)
                .width(260)
                .labelVisible(false);
        if (multiline) {
            inputBuilder.multiline(TextDialogInput.MultilineOptions.create(null, 80));
        }
        Dialog dialog = Dialog.create(factory -> factory.empty()
                .base(DialogBase.builder(title)
                        .canCloseWithEscape(false)
                        .inputs(List.of(inputBuilder.build()))
                        .build())
                .type(DialogType.multiAction(
                        List.of(DialogBuilderHelper.button(
                                miniMessage().deserialize(messages().submitButton),
                                DialogBuilderHelper.DEFAULT_TWO_COL_WIDTH,
                                (response, audience) -> {
                                    String raw = response.getText("text");
                                    String text = raw == null ? "" : raw;
                                    if (!multiline) {
                                        text = text.replace("\n", "");
                                    }
                                    text = text.trim();
                                    if (text.isBlank()) {
                                        audience.sendMessage(miniMessage().deserialize(messages().emptyInputError));
                                    } else {
                                        try {
                                            onSubmit.accept(text);
                                        } catch (Exception e) {
                                            audience.sendMessage(Component.text("Error: " + e.getMessage()));
                                        }
                                    }
                                    navigator.pop();
                                }
                        )),
                        DialogBuilderHelper.button(
                                miniMessage().deserialize(messages().cancelButton),
                                DialogBuilderHelper.DEFAULT_TWO_COL_WIDTH,
                                (_, _) -> navigator.pop()
                        ),
                        1
                )));
        return CompletableFuture.completedFuture(dialog);
    }
}
