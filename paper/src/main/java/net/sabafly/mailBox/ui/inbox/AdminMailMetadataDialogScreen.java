package net.sabafly.mailBox.ui.inbox;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.sabafly.mailBox.configuration.Messages;
import net.sabafly.mailBox.service.MailServiceImpl;
import net.sabafly.mailBox.ui.core.ScreenNavigator;
import net.sabafly.mailBox.ui.core.UiManager;
import net.sabafly.mailBox.ui.dialog.DialogBuilderHelper;
import net.sabafly.mailBox.ui.dialog.DialogScreen;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailMetadataKeys;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.sabafly.mailBox.MailBox.messages;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public class AdminMailMetadataDialogScreen extends DialogScreen {

    private static final int BUTTON_WIDTH = DialogBuilderHelper.DEFAULT_TWO_COL_WIDTH;

    private final UUID mailId;
    private final MailServiceImpl mailService;
    private final boolean canManage;
    private @Nullable Component statusBanner;
    private String keyInput = "";
    private String valueInput = "";

    public AdminMailMetadataDialogScreen(
            Player viewer,
            ScreenNavigator navigator,
            UUID mailId,
            MailServiceImpl mailService,
            boolean canManage) {
        super(viewer, navigator);
        this.mailId = Objects.requireNonNull(mailId, "mailId");
        this.mailService = Objects.requireNonNull(mailService, "mailService");
        this.canManage = canManage;
    }

    @Override
    protected CompletableFuture<Dialog> buildDialog() {
        return mailService.findById(mailId)
                .thenApply(opt -> opt.orElseThrow(() -> MailException.mailNotFound(mailId)))
                .thenApply(this::createDialog);
    }

    @SuppressWarnings("PatternValidation")
    private Dialog createDialog(Mail mail) {
        Messages msg = messages();

        List<DialogBody> body = new ArrayList<>();
        if (statusBanner != null) {
            body.add(DialogBody.plainMessage(statusBanner, 320));
        }

        if (mail.metadata().isEmpty()) {
            body.add(DialogBody.plainMessage(miniMessage().deserialize(msg.adminMetadataEmpty), 320));
        } else {
            for (Map.Entry<Key, String> entry : mail.metadata().asMap().entrySet()) {
                boolean reserved = MailMetadataKeys.isReserved(entry.getKey());
                Component line = Component.text(entry.getKey().asString(),
                        reserved ? NamedTextColor.GOLD : NamedTextColor.AQUA)
                        .append(Component.text(" = ", NamedTextColor.GRAY))
                        .append(Component.text(entry.getValue(), NamedTextColor.WHITE));
                if (reserved) {
                    line = line.append(Component.text(" [readonly]", NamedTextColor.DARK_GRAY));
                }
                body.add(DialogBody.plainMessage(line, 320));
            }
        }

        List<DialogInput> inputs = new ArrayList<>();
        List<ActionButton> actions = new ArrayList<>();

        if (canManage) {
            inputs.add(DialogInput.text("meta_key", miniMessage().deserialize(msg.adminMetadataKeyLabel))
                    .initial(keyInput)
                    .maxLength(128)
                    .width(260)
                    .build());
            inputs.add(DialogInput.text("meta_value", miniMessage().deserialize(msg.adminMetadataValueLabel))
                    .initial(valueInput)
                    .maxLength(512)
                    .width(260)
                    .build());

            actions.add(DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.adminMetadataSetButton),
                    BUTTON_WIDTH,
                    (response, _) -> {
                        this.keyInput = Objects.requireNonNullElse(response.getText("meta_key"), "").trim();
                        this.valueInput = Objects.requireNonNullElse(response.getText("meta_value"), "");
                        if (this.keyInput.isBlank() || !Key.parseable(this.keyInput)) {
                            this.statusBanner = miniMessage().deserialize(msg.adminMetadataInvalidKey);
                            refresh();
                            return;
                        }
                        Key parsedKey = Key.key(this.keyInput);
                        if (MailMetadataKeys.isReserved(parsedKey)) {
                            this.statusBanner = miniMessage().deserialize(msg.adminMetadataReservedKey);
                            refresh();
                            return;
                        }
                        mailService.adminSetMetadata(
                                MailServiceImpl.actorLabel(viewer), mailId, parsedKey, this.valueInput)
                                .whenComplete((_, err) -> {
                                    if (err != null) {
                                        this.statusBanner = Component.text(UiManager.describeError(err),
                                                NamedTextColor.RED);
                                    } else {
                                        this.statusBanner = miniMessage().deserialize(
                                                msg.adminMetadataUpdated,
                                                Placeholder.unparsed("key", parsedKey.asString()));
                                        this.keyInput = "";
                                        this.valueInput = "";
                                    }
                                    refresh();
                                });
                    }));

            for (Key key : mail.metadata().keys()) {
                if (MailMetadataKeys.isReserved(key)) {
                    continue;
                }
                actions.add(DialogBuilderHelper.button(
                        miniMessage().deserialize(
                                msg.adminMetadataRemoveButton,
                                Placeholder.unparsed("key", key.asString())),
                        BUTTON_WIDTH,
                        (_, _) -> mailService.adminRemoveMetadata(
                                MailServiceImpl.actorLabel(viewer), mailId, key)
                                .whenComplete((_, err) -> {
                                    if (err != null) {
                                        this.statusBanner = Component.text(UiManager.describeError(err),
                                                NamedTextColor.RED);
                                    } else {
                                        this.statusBanner = miniMessage().deserialize(
                                                msg.adminMetadataRemoved,
                                                Placeholder.unparsed("key", key.asString()));
                                    }
                                    refresh();
                                })));
            }
        }

        return Dialog.create(factory -> factory.empty()
                .base(DialogBase.builder(miniMessage().deserialize(msg.adminMetadataTitle))
                        .canCloseWithEscape(true)
                        .body(body)
                        .inputs(inputs)
                        .build())
                .type(DialogType.multiAction(actions)
                        .columns(2)
                        .exitAction(DialogBuilderHelper.button(
                                miniMessage().deserialize(msg.backButton),
                                (_, _) -> navigator.pop()))
                        .build()));
    }
}
