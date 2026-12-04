package net.sabafly.mailBox.ui.dialog;

import io.papermc.paper.dialog.Dialog;
import net.sabafly.mailBox.MailBox;
import net.sabafly.mailBox.ui.core.Screen;
import net.sabafly.mailBox.ui.core.ScreenNavigator;
import net.sabafly.mailBox.utils.ThreadUtils;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public abstract class DialogScreen implements Screen {

    protected final Player viewer;
    protected final ScreenNavigator navigator;

    protected DialogScreen(Player viewer, ScreenNavigator navigator) {
        this.viewer = Objects.requireNonNull(viewer, "viewer");
        this.navigator = Objects.requireNonNull(navigator, "navigator");
    }

    @Override
    public Player viewer() {
        return viewer;
    }

    protected abstract CompletableFuture<Dialog> buildDialog();

    @Override
    public void open() {
        buildDialog().whenComplete((dialog, error) -> {
            if (error != null) {
                MailBox.logger().error("Failed to build dialog {}", getClass().getSimpleName(), error);
                ThreadUtils.runSync(viewer, () ->
                        MailBox.tryMessages().ifPresent(m -> viewer.sendMessage(miniMessage().deserialize(m.uiErrorGeneric)))
                );
                return;
            }
            ThreadUtils.runSync(viewer, () -> {
                if (viewer.isOnline()) {
                    viewer.showDialog(dialog);
                }
            });
        });
    }
}
