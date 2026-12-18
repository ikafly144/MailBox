package net.sabafly.mailbox.paper.ui.inventory;

import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.paper.ui.core.Screen;
import net.sabafly.mailbox.paper.ui.core.ScreenNavigator;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.jspecify.annotations.NullMarked;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;

@NullMarked
public abstract class InventoryScreen implements Screen {

    protected final Player viewer;
    protected final ScreenNavigator navigator;
    private final Holder holder = new Holder(this);
    private boolean navigating = false;

    protected InventoryScreen(Player viewer, ScreenNavigator navigator) {
        this.viewer = Objects.requireNonNull(viewer, "viewer");
        this.navigator = Objects.requireNonNull(navigator, "navigator");
    }

    @Override
    public Player viewer() {
        return viewer;
    }

    public void markNavigating() {
        this.navigating = true;
    }

    public boolean consumeNavigating() {
        boolean was = this.navigating;
        this.navigating = false;
        return was;
    }

    protected boolean isMoveable() {
        return false;
    }

    protected CompletableFuture<Inventory> buildInventory() {
        Inventory inventory = createInventory(holder);
        SlotRegistry registry = new SlotRegistry(inventory);
        populate(registry);
        holder.bind(inventory, registry);
        return CompletableFuture.completedFuture(inventory);
    }

    protected abstract Inventory createInventory(InventoryHolder owner);

    protected abstract void populate(SlotRegistry slots);

    @Override
    public void open() {
        buildInventory().whenComplete((inventory, error) -> {
            if (error != null) {
                MailBoxPaper.logger().error("Failed to open inventory screen {}", getClass().getSimpleName(), error);
                return;
            }
            ThreadUtils.runSync(viewer, () -> {
                if (!viewer.isOnline()) {
                    return;
                }
                if (viewer.getOpenInventory().getTopInventory().getHolder() instanceof Holder h && h.screen() == this) {
                    markNavigating();
                }
                viewer.openInventory(inventory);
            });
        });
    }

    @Override
    public void refresh() {
        open();
    }

    @Override
    public void close() {
        ThreadUtils.runSync(viewer, () -> {
            if (viewer.isOnline() && viewer.getOpenInventory().getTopInventory().getHolder() instanceof Holder h
                    && h.screen() == this) {
                viewer.closeInventory();
            }
        });
    }

    public void handleTopClick(InventoryClickEvent event) {
        SlotRegistry registry = holder.registry();
        int slot = event.getSlot();
        boolean registered = registry != null && registry.hasHandler(slot);
        event.setCancelled(!isMoveable() || registered);
        if (registered && event.getWhoClicked() instanceof Player player) {
            ClickKind kind = ClickKind.from(event.getClick());
            ThreadUtils.runSync(player, () -> registry.dispatch(player, kind, slot));
        }
    }

    public void handleBottomClick(InventoryClickEvent event) {
        if (!isMoveable()) {
            event.setCancelled(true);
        }
    }

    public void handleDrag(InventoryDragEvent event) {
        if (!isMoveable()) {
            event.setCancelled(true);
            return;
        }
        SlotRegistry registry = holder.registry();
        int topSize = event.getInventory().getSize();
        for (int rawSlot : event.getRawSlots()) {
            if (rawSlot < topSize && registry != null && registry.hasHandler(rawSlot)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    public void onClosedByPlayer(InventoryView view) {
    }

    protected static Inventory createSized(InventoryHolder owner, int size, Component title) {
        return Bukkit.createInventory(owner, size, title);
    }

    protected static Inventory createTyped(InventoryHolder owner, InventoryType type, Component title) {
        return Bukkit.createInventory(owner, type, title);
    }

    public enum ClickKind {
        LEFT,
        RIGHT,
        SHIFT_LEFT,
        SHIFT_RIGHT,
        UNKNOWN;

        public boolean isLeftClick() {
            return this == LEFT || this == SHIFT_LEFT;
        }

        public boolean isRightClick() {
            return this == RIGHT || this == SHIFT_RIGHT;
        }

        public boolean isShiftClick() {
            return this == SHIFT_LEFT || this == SHIFT_RIGHT;
        }

        public static ClickKind from(org.bukkit.event.inventory.ClickType clickType) {
            return switch (clickType) {
                case LEFT -> LEFT;
                case RIGHT -> RIGHT;
                case SHIFT_LEFT -> SHIFT_LEFT;
                case SHIFT_RIGHT -> SHIFT_RIGHT;
                default -> UNKNOWN;
            };
        }
    }

    public static final class Holder implements InventoryHolder {
        private final InventoryScreen screen;
        private Inventory inventory;
        private SlotRegistry registry;

        private Holder(InventoryScreen screen) {
            this.screen = screen;
        }

        private void bind(Inventory inventory, SlotRegistry registry) {
            this.inventory = inventory;
            this.registry = registry;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }

        public InventoryScreen screen() {
            return screen;
        }

        public SlotRegistry registry() {
            return registry;
        }
    }
}
