package net.sabafly.mailbox.paper.ui.inventory;

import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.NullMarked;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BiConsumer;

@NullMarked
public final class SlotRegistry {

    private final Inventory inventory;
    private final Map<Integer, BiConsumer<Player, InventoryScreen.ClickKind>> clickHandlers = new HashMap<>();

    public SlotRegistry(Inventory inventory) {
        this.inventory = inventory;
    }

    public void setItem(int slot, ItemStack item, BiConsumer<Player, InventoryScreen.ClickKind> onClick) {
        inventory.setItem(slot, item);
        clickHandlers.put(slot, onClick);
    }

    public void setItem(int slot, ItemStack item) {
        inventory.setItem(slot, item);
    }

    public boolean hasHandler(int slot) {
        return clickHandlers.containsKey(slot);
    }

    public void dispatch(Player player, InventoryScreen.ClickKind clickKind, int slot) {
        var handler = clickHandlers.get(slot);
        if (handler != null) {
            handler.accept(player, clickKind);
        }
    }

    public void clear() {
        clickHandlers.clear();
        inventory.clear();
    }
}
