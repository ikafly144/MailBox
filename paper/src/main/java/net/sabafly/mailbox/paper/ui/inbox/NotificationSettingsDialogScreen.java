package net.sabafly.mailbox.paper.ui.inbox;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.api.extension.NotificationChannel;
import net.sabafly.mailbox.common.notification.NotificationService;
import net.sabafly.mailbox.paper.ui.core.DialogClickScope;
import net.sabafly.mailbox.paper.ui.core.ScreenNavigator;
import net.sabafly.mailbox.paper.ui.core.UiManager;
import net.sabafly.mailbox.paper.ui.dialog.DialogBuilderHelper;
import net.sabafly.mailbox.paper.ui.dialog.DialogScreen;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.sabafly.mailbox.paper.MailBoxPaper.messages;

/**
 * Dialog screen allowing a player to individually enable or disable each
 * available {@link NotificationChannel}, triggering custom activation flows
 * when a channel requests opt-in registration.
 */
@SuppressWarnings("UnstableApiUsage")
@NullMarked
public final class NotificationSettingsDialogScreen extends DialogScreen {

    private static final int BUTTON_WIDTH = DialogBuilderHelper.DEFAULT_TWO_COL_WIDTH;
    private static final int BODY_WIDTH = DialogBuilderHelper.DEFAULT_BODY_WIDTH;

    private final NotificationService notificationService;
    private @Nullable Component statusBanner;

    public NotificationSettingsDialogScreen(
            Player viewer,
            ScreenNavigator navigator,
            NotificationService notificationService) {
        super(viewer, navigator);
        this.notificationService = Objects.requireNonNull(notificationService, "notificationService");
    }

    @Override
    protected CompletableFuture<Dialog> buildDialog(DialogClickScope clicks) {
        Messages msg = messages();
        return notificationService.listChannelStatuses(viewer.getUniqueId()).thenApply(statuses -> {
            List<DialogBody> body = new ArrayList<>();
            body.add(DialogBody.plainMessage(miniMessage().deserialize(msg.notifySettingsDescription), BODY_WIDTH));
            if (statusBanner != null) {
                body.add(DialogBody.plainMessage(statusBanner, BODY_WIDTH));
            }
            if (statuses.isEmpty()) {
                body.add(DialogBody.plainMessage(miniMessage().deserialize(msg.notifySettingsEmpty), BODY_WIDTH));
            }

            List<ActionButton> actions = new ArrayList<>();
            for (NotificationService.ChannelStatus status : statuses) {
                NotificationChannel channel = status.channel();
                Component stateBadge = status.enabled()
                        ? miniMessage().deserialize(msg.notifyStateOn)
                        : miniMessage().deserialize(msg.notifyStateOff);
                Component buttonLabel = stateBadge
                        .append(Component.space())
                        .append(channel.displayName())
                        .append(Component.text(" (" + channel.id() + ")", NamedTextColor.GRAY));

                actions.add(DialogBuilderHelper.button(
                        buttonLabel,
                        BUTTON_WIDTH,
                        (_, _) -> {
                            if (status.enabled()) {
                                handleDisable(channel, msg);
                            } else {
                                handleEnable(channel, msg);
                            }
                        }));
            }

            ActionButton backButton = DialogBuilderHelper.button(
                    miniMessage().deserialize(msg.backButton),
                    (_, _) -> navigator.pop());

            return Dialog.create(factory -> factory.empty()
                    .base(DialogBuilderHelper.base(miniMessage().deserialize(msg.notifySettingsTitle), true)
                            .body(body)
                            .build())
                    .type(DialogBuilderHelper.multiActionOrNotice(actions, backButton, 2)));
        });
    }

    private void handleDisable(NotificationChannel channel, Messages msg) {
        notificationService.disableChannel(viewer.getUniqueId(), channel.id())
                .whenComplete((disabled, err) -> ThreadUtils.runSync(viewer, () -> {
                    if (err != null) {
                        statusBanner = Component.text(UiManager.describeError(err), NamedTextColor.RED);
                    } else if (Boolean.TRUE.equals(disabled)) {
                        statusBanner = miniMessage().deserialize(
                                msg.notifyChannelDisabled,
                                Placeholder.component("channel", channel.displayName()));
                    } else {
                        statusBanner = miniMessage().deserialize(
                                msg.notifyUnknownChannel,
                                Placeholder.unparsed("channel", channel.id()));
                    }
                    if (navigator.current().orElse(null) == this) {
                        refresh();
                    }
                }));
    }

    private void handleEnable(NotificationChannel channel, Messages msg) {
        notificationService.requestEnableChannel(viewer.getUniqueId(), channel.id(), navigator)
                .whenComplete((result, err) -> ThreadUtils.runSync(viewer, () -> {
                    if (err != null) {
                        statusBanner = Component.text(UiManager.describeError(err), NamedTextColor.RED);
                    } else if (result != null) {
                        statusBanner = switch (result.status()) {
                            case ACTIVATED -> result.message() != null
                                    ? result.message()
                                    : miniMessage().deserialize(
                                            msg.notifyChannelEnabled,
                                            Placeholder.component("channel", channel.displayName()));
                            case PENDING -> result.message() != null
                                    ? result.message()
                                    : miniMessage().deserialize(
                                            msg.notifyChannelPending,
                                            Placeholder.component("channel", channel.displayName()));
                            case DENIED -> result.message() != null
                                    ? result.message()
                                    : miniMessage().deserialize(
                                            msg.notifyChannelDenied,
                                            Placeholder.component("channel", channel.displayName()));
                        };
                    }
                    if (navigator.current().orElse(null) == this) {
                        refresh();
                    }
                }));
    }
}
