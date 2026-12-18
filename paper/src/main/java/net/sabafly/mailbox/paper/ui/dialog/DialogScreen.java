package net.sabafly.mailbox.paper.ui.dialog;

import io.papermc.paper.dialog.Dialog;
import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.paper.ui.core.DialogClickScope;
import net.sabafly.mailbox.paper.ui.core.Screen;
import net.sabafly.mailbox.paper.ui.core.ScreenNavigator;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public abstract class DialogScreen implements Screen {

    protected final Player viewer;
    protected final ScreenNavigator navigator;
    private final AtomicLong renderSequence = new AtomicLong();

    protected DialogScreen(Player viewer, ScreenNavigator navigator) {
        this.viewer = Objects.requireNonNull(viewer, "viewer");
        this.navigator = Objects.requireNonNull(navigator, "navigator");
    }

    @Override
    public Player viewer() {
        return viewer;
    }

    protected CompletableFuture<Dialog> buildDialog() {
        throw new UnsupportedOperationException(getClass().getSimpleName() + " must override buildDialog");
    }

    protected CompletableFuture<Dialog> buildDialog(DialogClickScope clicks) {
        return buildDialog();
    }

    @Override
    public void open() {
        long renderToken = renderSequence.incrementAndGet();
        DialogClickScope clicks = new DialogClickScope();
        buildDialog(clicks).whenComplete((dialog, error) -> {
            if (error != null) {
                clicks.invalidate();
                MailBoxPaper.logger().error("Failed to build dialog {}", getClass().getSimpleName(), error);
                ThreadUtils.runSync(viewer, () -> {
                    if (navigator.current().orElse(null) == this) {
                        navigator.closeAll();
                    }
                    MailBoxPaper.tryMessages()
                            .ifPresent(m -> viewer.sendMessage(miniMessage().deserialize(m.uiErrorGeneric)));
                });
                return;
            }
            ThreadUtils.runSync(viewer, () -> {
                if (!viewer.isOnline()
                        || renderSequence.get() != renderToken
                        || navigator.current().orElse(null) != this) {
                    clicks.invalidate();
                    return;
                }
                navigator.activateDialogClicks(clicks);
                viewer.showDialog(dialog);
            });
        });
    }

    @Override
    public void close() {
        renderSequence.incrementAndGet();
    }

    public void dismiss() {
        close();
        ThreadUtils.runSync(viewer, () -> {
            if (viewer.isOnline()) {
                viewer.closeDialog();
            }
        });
    }
}
