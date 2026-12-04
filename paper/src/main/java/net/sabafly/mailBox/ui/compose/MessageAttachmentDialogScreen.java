package net.sabafly.mailBox.ui.compose;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.TextDialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.sabafly.mailBox.configuration.Messages;
import net.sabafly.mailBox.mail.attachments.MessageAttachment;
import net.sabafly.mailBox.ui.core.ScreenNavigator;
import net.sabafly.mailBox.ui.dialog.DialogBuilderHelper;
import net.sabafly.mailBox.ui.dialog.DialogScreen;
import net.sabafly.mailBox.ui.inventory.ItemPickerScreen;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.sabafly.mailBox.MailBox.messages;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public class MessageAttachmentDialogScreen extends DialogScreen {

        private final Consumer<MessageAttachment> onCreate;
        private String name = "";
        private String message = "";
        private ItemStack icon = ItemType.BOOK.createItemStack();
        private @Nullable Component errorBanner;

        public MessageAttachmentDialogScreen(
                        Player viewer,
                        ScreenNavigator navigator,
                        Consumer<MessageAttachment> onCreate) {
                super(viewer, navigator);
                this.onCreate = Objects.requireNonNull(onCreate, "onCreate");
        }

        @Override
        protected CompletableFuture<Dialog> buildDialog() {
                Messages msg = messages();
                List<DialogBody> body = new ArrayList<>();
                if (errorBanner != null) {
                        body.add(DialogBody.plainMessage(errorBanner, 320));
                }
                body.add(DialogBody.item(icon)
                                .description(DialogBody.plainMessage(miniMessage().deserialize(msg.displayItem), 260))
                                .showTooltip(true)
                                .build());

                List<DialogInput> inputs = List.of(
                                DialogInput.text("name", miniMessage().deserialize(msg.setName))
                                                .initial(name)
                                                .maxLength(50)
                                                .width(260)
                                                .build(),
                                DialogInput.text("message", miniMessage().deserialize(msg.composeMessageLabel))
                                                .initial(message)
                                                .multiline(TextDialogInput.MultilineOptions.create(null, 80))
                                                .maxLength(2000)
                                                .width(260)
                                                .build());

                var buttons = List.of(
                                DialogBuilderHelper.button(
                                                miniMessage().deserialize(msg.composeSetIconButton),
                                                DialogBuilderHelper.DEFAULT_TWO_COL_WIDTH,
                                                (response, _) -> {
                                                        name = Objects.requireNonNullElse(response.getText("name"), "")
                                                                        .trim();
                                                        message = Objects.requireNonNullElse(
                                                                        response.getText("message"), "").trim();
                                                        navigator.push(ItemPickerScreen.forIcon(
                                                                        viewer,
                                                                        navigator,
                                                                        miniMessage().deserialize(msg.displayItem),
                                                                        icon,
                                                                        picked -> this.icon = picked));
                                                }),
                                DialogBuilderHelper.button(
                                                miniMessage().deserialize(msg.composeAddAttachmentButton),
                                                DialogBuilderHelper.DEFAULT_TWO_COL_WIDTH,
                                                (response, _) -> {
                                                        name = Objects.requireNonNullElse(response.getText("name"), "")
                                                                        .trim();
                                                        message = Objects.requireNonNullElse(
                                                                        response.getText("message"), "").trim();
                                                        if (name.isBlank() || message.isBlank()) {
                                                                errorBanner = miniMessage()
                                                                                .deserialize(msg.emptyInputError);
                                                                refresh();
                                                                return;
                                                        }
                                                        onCreate.accept(new MessageAttachment(
                                                                        name,
                                                                        false,
                                                                        icon.clone(),
                                                                        null,
                                                                        Duration.ZERO,
                                                                        miniMessage().deserialize(message)));
                                                        navigator.pop();
                                                }));

                Dialog dialog = Dialog.create(factory -> factory.empty()
                                .base(DialogBase.builder(miniMessage().deserialize(msg.attachmentAppendMessage))
                                                .canCloseWithEscape(false)
                                                .body(body)
                                                .inputs(inputs)
                                                .build())
                                .type(DialogType.multiAction(buttons)
                                                .columns(2)
                                                .exitAction(DialogBuilderHelper.button(
                                                                miniMessage().deserialize(msg.cancelButton),
                                                                (_, _) -> navigator.pop()))
                                                .build()));
                return CompletableFuture.completedFuture(dialog);
        }
}
