package net.sabafly.mailbox.paper.ui.inventory;

import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.paper.ui.core.ScreenNavigator;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.sabafly.mailbox.paper.MailBoxPaper.messages;

@NullMarked
public final class ItemPickerScreen extends InventoryScreen {

    public enum PickMode {
        SLOT_ITEM_RETURN,
        INVENTORY_CLICK_COPY
    }

    private final PickMode mode;
    private final Component title;
    private final @Nullable ItemStack currentPreview;
    private final Consumer<ItemStack> onPick;
    private final Consumer<Runnable> syncRunner;
    private boolean handled = false;

    private ItemPickerScreen(
            Player viewer,
            ScreenNavigator navigator,
            PickMode mode,
            Component title,
            @Nullable ItemStack currentPreview,
            Consumer<ItemStack> onPick) {
        this(viewer, navigator, mode, title, currentPreview, onPick, runnable -> ThreadUtils.runSync(viewer, runnable));
    }

    ItemPickerScreen(
            Player viewer,
            ScreenNavigator navigator,
            PickMode mode,
            Component title,
            @Nullable ItemStack currentPreview,
            Consumer<ItemStack> onPick,
            Consumer<Runnable> syncRunner) {
        super(viewer, navigator);
        this.mode = mode;
        this.title = Objects.requireNonNull(title, "title");
        this.currentPreview = currentPreview;
        this.onPick = Objects.requireNonNull(onPick, "onPick");
        this.syncRunner = Objects.requireNonNull(syncRunner, "syncRunner");
    }

    public static ItemPickerScreen forAttachmentItem(
            Player viewer,
            ScreenNavigator navigator,
            Component title,
            Consumer<ItemStack> onPick) {
        return new ItemPickerScreen(viewer, navigator, PickMode.SLOT_ITEM_RETURN, title, null, onPick);
    }

    public static ItemPickerScreen forIcon(
            Player viewer,
            ScreenNavigator navigator,
            Component title,
            @Nullable ItemStack currentIcon,
            Consumer<ItemStack> onPick) {
        return new ItemPickerScreen(viewer, navigator, PickMode.INVENTORY_CLICK_COPY, title, currentIcon, onPick);
    }

    @Override
    protected boolean isMoveable() {
        return mode == PickMode.SLOT_ITEM_RETURN;
    }

    @Override
    protected Inventory createInventory(InventoryHolder owner) {
        return createTyped(owner, InventoryType.DROPPER, title);
    }

    @Override
    protected void populate(SlotRegistry slots) {
        ItemStack pane = ItemStack.of(Material.BLACK_STAINED_GLASS_PANE);
        pane.editMeta(meta -> meta.setHideTooltip(true));
        for (int i = 0; i < 9; i++) {
            if (i != 4) {
                slots.setItem(i, pane, (_, _) -> {
                });
            }
        }
        if (mode == PickMode.INVENTORY_CLICK_COPY) {
            ItemStack hint = currentPreview != null ? currentPreview.clone() : ItemStack.of(Material.SPYGLASS);
            hint.editMeta(meta -> meta.lore(List.of(miniMessage().deserialize(messages().composePickIconHint))));
            slots.setItem(4, hint, (_, _) -> {
            });
        }
    }

    @Override
    public void handleBottomClick(InventoryClickEvent event) {
        if (mode == PickMode.SLOT_ITEM_RETURN) {
            super.handleBottomClick(event);
            return;
        }
        event.setCancelled(true);
        ItemStack clicked = event.getCurrentItem();
        if (clicked == null || clicked.getType().isAir() || handled) {
            return;
        }
        handled = true;
        ItemStack copy = clicked.asOne();
        syncRunner.accept(() -> {
            onPick.accept(copy);
            navigator.pop();
        });
    }

    @Override
    public void onClosedByPlayer(InventoryView view) {
        if (mode != PickMode.SLOT_ITEM_RETURN || handled) {
            return;
        }
        ItemStack picked = view.getTopInventory().getItem(4);
        if (picked != null && !picked.getType().isAir()) {
            handled = true;
            ItemStack copy = picked.clone();
            view.getTopInventory().setItem(4, null);
            viewer.give(copy);
            syncRunner.accept(() -> {
                if (viewer.isOnline()) {
                    viewer.updateInventory();
                }
            });
            onPick.accept(copy.clone());
        }
    }

    @Override
    public void close() {
        syncRunner.accept(() -> {
            if (!viewer.isOnline()) {
                return;
            }
            Inventory top = viewer.getOpenInventory().getTopInventory();
            if (!(top.getHolder() instanceof Holder h) || h.screen() != this) {
                return;
            }
            @Nullable
            ItemStack toReturn = null;
            if (mode == PickMode.SLOT_ITEM_RETURN && !handled) {
                ItemStack picked = top.getItem(4);
                if (picked != null && !picked.getType().isAir()) {
                    handled = true;
                    toReturn = picked.clone();
                    top.setItem(4, null);
                }
            }
            viewer.closeInventory();
            if (toReturn != null) {
                viewer.give(toReturn);
                viewer.updateInventory();
            }
        });
    }
}
