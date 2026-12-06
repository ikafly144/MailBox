package net.sabafly.mailBox.ui.core;

import net.sabafly.mailBox.ui.inventory.InventoryScreen;
import org.bukkit.entity.Player;
import org.bukkit.inventory.InventoryView;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.Optional;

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
        closeAll();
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
        while (popped < count && !stack.isEmpty()) {
            Screen top = stack.pop();
            if (top instanceof InventoryScreen inv) {
                inv.markNavigating();
            }
            top.close();
            popped++;
        }
        Screen previous = stack.peek();
        if (previous != null) {
            previous.refresh();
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
        while (!stack.isEmpty()) {
            Screen top = stack.pop();
            if (top instanceof InventoryScreen inv) {
                inv.markNavigating();
            }
            top.close();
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

    public int depth() {
        return stack.size();
    }
}
