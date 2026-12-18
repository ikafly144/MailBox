package net.sabafly.mailbox.paper.ui.inbox;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.common.service.MailServiceImpl;
import net.sabafly.mailbox.paper.service.PaperPlayerRuntime;
import net.sabafly.mailbox.paper.ui.core.DialogClickScope;
import net.sabafly.mailbox.paper.ui.core.ScreenNavigator;
import net.sabafly.mailbox.paper.ui.core.UiComponents;
import net.sabafly.mailbox.paper.ui.core.UiManager;
import net.sabafly.mailbox.paper.ui.dialog.DialogBuilderHelper;
import net.sabafly.mailbox.paper.ui.dialog.DialogScreen;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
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
import static net.sabafly.mailbox.paper.MailBoxPaper.messages;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public class AdminMailMetadataDialogScreen extends DialogScreen {

    private static final int BUTTON_WIDTH = DialogBuilderHelper.DEFAULT_TWO_COL_WIDTH;
    private static final int BODY_WIDTH = DialogBuilderHelper.DEFAULT_BODY_WIDTH;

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
    protected CompletableFuture<Dialog> buildDialog(DialogClickScope clicks) {
        return mailService.findById(mailId)
                .thenApply(opt -> opt.orElseThrow(() -> MailException.mailNotFound(mailId)))
                .thenApply(mail -> createDialog(mail, clicks));
    }

    @SuppressWarnings("PatternValidation")
    private Dialog createDialog(Mail mail, DialogClickScope clicks) {
        Messages msg = messages();

        List<DialogBody> body = new ArrayList<>();
        if (statusBanner != null) {
            body.add(DialogBody.plainMessage(statusBanner, BODY_WIDTH));
        }

        if (mail.metadata().isEmpty()) {
            body.add(DialogBody.plainMessage(miniMessage().deserialize(msg.adminMetadataEmpty), BODY_WIDTH));
        } else {
            Component copyTooltip = miniMessage().deserialize(msg.clickToCopyValue);
            for (Map.Entry<Key, String> entry : mail.metadata().asMap().entrySet()) {
                Key key = entry.getKey();
                String keyStr = key.asString();
                boolean reserved = MailMetadataKeys.isReserved(key);
                Component keyComp = UiComponents.copyableText(
                        keyStr,
                        reserved ? NamedTextColor.GOLD : NamedTextColor.AQUA,
                        copyTooltip);
                Component valComp = UiComponents.copyableText(
                        entry.getValue(),
                        NamedTextColor.WHITE,
                        copyTooltip);
                Component line = keyComp
                        .append(Component.text(" = ", NamedTextColor.GRAY))
                        .append(valComp);
                if (reserved) {
                    line = line.append(Component.text(" [readonly]", NamedTextColor.DARK_GRAY));
                } else if (canManage) {
                    line = line.appendSpace()
                            .append(clicks.actionBadge(
                                    miniMessage().deserialize(msg.inlineEditAction),
                                    NamedTextColor.YELLOW,
                                    miniMessage().deserialize(
                                            msg.inlineEditMetadataTooltip,
                                            Placeholder.unparsed("key", keyStr)),
                                    () -> {
                                        this.keyInput = keyStr;
                                        this.valueInput = entry.getValue();
                                        this.statusBanner = null;
                                        refresh();
                                    }))
                            .appendSpace()
                            .append(clicks.actionBadge(
                                    miniMessage().deserialize(msg.inlineRemoveAction),
                                    NamedTextColor.RED,
                                    miniMessage().deserialize(
                                            msg.adminMetadataRemoveButton,
                                            Placeholder.unparsed("key", keyStr)),
                                    () -> removeMetadata(key, msg)));
                }
                body.add(DialogBody.plainMessage(line, BODY_WIDTH));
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
                                PaperPlayerRuntime.actorLabel(viewer), mailId, parsedKey, this.valueInput)
                                .whenComplete((_, err) -> ThreadUtils.runSync(viewer, () -> {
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
                                }));
                    }));
        }

        ActionButton exitButton = DialogBuilderHelper.button(
                miniMessage().deserialize(msg.backButton),
                (_, _) -> navigator.pop());

        return Dialog.create(factory -> factory.empty()
                .base(DialogBuilderHelper.base(miniMessage().deserialize(msg.adminMetadataTitle), true)
                        .body(body)
                        .inputs(inputs)
                        .build())
                .type(DialogBuilderHelper.multiActionOrNotice(actions, exitButton, 2)));
    }

    private void removeMetadata(Key key, Messages msg) {
        mailService.adminRemoveMetadata(PaperPlayerRuntime.actorLabel(viewer), mailId, key)
                .whenComplete((_, err) -> ThreadUtils.runSync(viewer, () -> {
                    if (err != null) {
                        this.statusBanner = Component.text(UiManager.describeError(err), NamedTextColor.RED);
                    } else {
                        this.statusBanner = miniMessage().deserialize(
                                msg.adminMetadataRemoved,
                                Placeholder.unparsed("key", key.asString()));
                    }
                    refresh();
                }));
    }
}
