package net.sabafly.mailbox.paper.ui.core;

import net.sabafly.mailbox.paper.ui.dialog.DialogScreen;
import net.sabafly.mailbox.paper.ui.inventory.InventoryScreen;
import org.bukkit.entity.Player;
import org.bukkit.inventory.InventoryView;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

@NullMarked
public final class ScreenNavigator {

    private final Player viewer;
    private final Deque<Screen> stack = new ArrayDeque<>();
    private @Nullable DialogClickScope activeClickScope;

    public ScreenNavigator(Player viewer) {
        this.viewer = Objects.requireNonNull(viewer, "viewer");
    }

    public Player viewer() {
        return viewer;
    }

    public void openRoot(Screen screen) {
        Objects.requireNonNull(screen, "screen");
        clearDialogClicks();
        closeStack(false);
        stack.push(screen);
        screen.open();
    }

    public void push(Screen screen) {
        Objects.requireNonNull(screen, "screen");
        clearDialogClicks();
        if (stack.peek() instanceof InventoryScreen inv) {
            inv.markNavigating();
        }
        stack.push(screen);
        screen.open();
    }

    public boolean pop() {
        return pop(1);
    }

    public boolean pop(int count) {
        if (count <= 0 || stack.isEmpty()) {
            return false;
        }
        clearDialogClicks();
        int popped = 0;
        DialogScreen topDialogToDismiss = null;
        boolean isTop = true;
        while (popped < count && !stack.isEmpty()) {
            Screen top = stack.pop();
            if (top instanceof InventoryScreen inv) {
                inv.markNavigating();
            }
            if (isTop && top instanceof DialogScreen dialog) {
                topDialogToDismiss = dialog;
            } else {
                top.close();
            }
            isTop = false;
            popped++;
        }
        Screen previous = stack.peek();
        if (previous != null) {
            if (topDialogToDismiss != null) {
                topDialogToDismiss.close();
            }
            previous.refresh();
        } else if (topDialogToDismiss != null) {
            topDialogToDismiss.dismiss();
        }
        return popped > 0;
    }

    public void replace(Screen screen) {
        Objects.requireNonNull(screen, "screen");
        clearDialogClicks();
        if (!stack.isEmpty()) {
            Screen top = stack.pop();
            if (top instanceof InventoryScreen inv) {
                inv.markNavigating();
            }
            top.close();
        }
        stack.push(screen);
        screen.open();
    }

    public void closeAll() {
        clearDialogClicks();
        closeStack(true);
    }

    private void closeStack(boolean dismissTopDialog) {
        boolean isTop = true;
        while (!stack.isEmpty()) {
            Screen top = stack.pop();
            if (top instanceof InventoryScreen inv) {
                inv.markNavigating();
            }
            if (isTop && dismissTopDialog && top instanceof DialogScreen dialog) {
                dialog.dismiss();
            } else {
                top.close();
            }
            isTop = false;
        }
    }

    public void clearWithoutClosing() {
        clearDialogClicks();
        stack.clear();
    }

    public void onInventoryClosedByPlayer(InventoryScreen closed, InventoryView view) {
        clearDialogClicks();
        closed.onClosedByPlayer(view);
        if (!stack.isEmpty() && stack.peek() == closed) {
            stack.pop();
            Screen previous = stack.peek();
            if (previous != null) {
                previous.refresh();
            }
        }
    }

    public void activateDialogClicks(DialogClickScope scope) {
        Objects.requireNonNull(scope, "scope");
        DialogClickScope previous = this.activeClickScope;
        if (previous != null && previous != scope) {
            previous.invalidate();
        }
        this.activeClickScope = scope;
    }

    public void clearDialogClicks() {
        DialogClickScope previous = this.activeClickScope;
        this.activeClickScope = null;
        if (previous != null) {
            previous.invalidate();
        }
    }

    public Optional<Screen> current() {
        return Optional.ofNullable(stack.peek());
    }

    public boolean hasScreen(Predicate<Screen> predicate) {
        Objects.requireNonNull(predicate, "predicate");
        return stack.stream().anyMatch(predicate);
    }

    public int depth() {
        return stack.size();
    }
}
