package net.sabafly.mailbox.paper.ui.inventory;

import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.paper.ui.core.ScreenNavigator;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ItemPickerScreenTest {

    private Player viewer;
    private ScreenNavigator navigator;
    private Inventory topInventory;
    private InventoryView view;
    private ItemStack picked;
    private ItemStack returnedCopy;
    private ItemStack callbackCopy;
    private List<ItemStack> pickedItems;
    private List<Runnable> queuedTasks;
    private ItemPickerScreen screen;

    @BeforeEach
    void setUp() {
        viewer = Mockito.mock(Player.class);
        when(viewer.isOnline()).thenReturn(true);

        navigator = new ScreenNavigator(viewer);
        topInventory = Mockito.mock(Inventory.class);
        view = Mockito.mock(InventoryView.class);
        when(view.getTopInventory()).thenReturn(topInventory);
        when(viewer.getOpenInventory()).thenReturn(view);

        picked = Mockito.mock(ItemStack.class);
        returnedCopy = Mockito.mock(ItemStack.class);
        callbackCopy = Mockito.mock(ItemStack.class);
        Material nonAirMaterial = Mockito.mock(Material.class);
        when(nonAirMaterial.isAir()).thenReturn(false);
        when(picked.getType()).thenReturn(nonAirMaterial);
        when(picked.clone()).thenReturn(returnedCopy);
        when(returnedCopy.clone()).thenReturn(callbackCopy);
        when(topInventory.getItem(4)).thenReturn(picked);

        pickedItems = new ArrayList<>();
        queuedTasks = new ArrayList<>();
        screen = new ItemPickerScreen(
                viewer,
                navigator,
                ItemPickerScreen.PickMode.SLOT_ITEM_RETURN,
                Component.text("Pick Item"),
                null,
                pickedItems::add,
                queuedTasks::add);
    }

    @Test
    void onClosedByPlayerReturnsItemAndDefersInventorySync() {
        screen.onClosedByPlayer(view);

        verify(topInventory).setItem(4, null);
        verify(viewer).give(returnedCopy);
        verify(viewer, never()).updateInventory();
        assertEquals(List.of(callbackCopy), pickedItems);
        assertEquals(1, queuedTasks.size());

        queuedTasks.getFirst().run();

        verify(viewer).updateInventory();
    }

    @Test
    void onClosedByPlayerSkipsUpdateInventoryWhenPlayerOfflineBeforeSyncTask() {
        screen.onClosedByPlayer(view);

        verify(viewer).give(returnedCopy);
        assertEquals(1, queuedTasks.size());

        when(viewer.isOnline()).thenReturn(false);
        queuedTasks.getFirst().run();

        verify(viewer, never()).updateInventory();
    }

    @Test
    void onClosedByPlayerGuardsAgainstDuplicateHandling() {
        screen.onClosedByPlayer(view);
        screen.onClosedByPlayer(view);

        verify(topInventory, times(1)).setItem(4, null);
        verify(viewer, times(1)).give(any(ItemStack.class));
        assertEquals(1, pickedItems.size());
        assertEquals(1, queuedTasks.size());
    }

    @Test
    void closeReturnsSlotItemAndSyncsInventoryWithoutInvokingOnPick() {
        InventoryScreen.Holder holder = Mockito.mock(InventoryScreen.Holder.class);
        when(holder.screen()).thenReturn(screen);
        when(topInventory.getHolder()).thenReturn(holder);

        screen.close();

        assertEquals(1, queuedTasks.size());
        queuedTasks.getFirst().run();

        InOrder order = inOrder(topInventory, viewer);
        order.verify(topInventory).setItem(4, null);
        order.verify(viewer).closeInventory();
        order.verify(viewer).give(returnedCopy);
        order.verify(viewer).updateInventory();
        assertTrue(pickedItems.isEmpty());
    }
}
