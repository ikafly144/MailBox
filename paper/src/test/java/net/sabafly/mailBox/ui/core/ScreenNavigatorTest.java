package net.sabafly.mailBox.ui.core;

import net.sabafly.mailBox.ui.inventory.InventoryScreen;
import org.bukkit.entity.Player;
import org.bukkit.inventory.InventoryView;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ScreenNavigatorTest {

    @Test
    void managesStackLifecycleCleanly() {
        Player player = Mockito.mock(Player.class);
        ScreenNavigator navigator = new ScreenNavigator(player);

        Screen root = Mockito.mock(Screen.class);
        Screen detail = Mockito.mock(Screen.class);
        Screen confirm = Mockito.mock(Screen.class);
        Screen replacement = Mockito.mock(Screen.class);

        navigator.openRoot(root);
        assertEquals(1, navigator.depth());
        assertSame(root, navigator.current().orElseThrow());

        navigator.push(detail);
        navigator.push(confirm);
        assertEquals(3, navigator.depth());

        assertTrue(navigator.pop(2));
        assertEquals(1, navigator.depth());
        assertSame(root, navigator.current().orElseThrow());

        navigator.replace(replacement);
        assertEquals(1, navigator.depth());
        assertSame(replacement, navigator.current().orElseThrow());

        navigator.closeAll();
        assertEquals(0, navigator.depth());
        assertFalse(navigator.pop());

        InOrder order = inOrder(root, detail, confirm, replacement);
        order.verify(root).open();
        order.verify(detail).open();
        order.verify(confirm).open();
        order.verify(confirm).close();
        order.verify(detail).close();
        order.verify(root).refresh();
        order.verify(root).close();
        order.verify(replacement).open();
        order.verify(replacement).close();
    }

    @Test
    void inventoryClosedByPlayerPopsAndRefreshesPreviousScreen() {
        Player player = Mockito.mock(Player.class);
        ScreenNavigator navigator = new ScreenNavigator(player);
        Screen parent = Mockito.mock(Screen.class);
        InventoryScreen picker = Mockito.mock(InventoryScreen.class);
        InventoryView view = Mockito.mock(InventoryView.class);

        navigator.openRoot(parent);
        navigator.push(picker);
        verify(picker).open();

        navigator.onInventoryClosedByPlayer(picker, view);

        assertEquals(1, navigator.depth());
        assertSame(parent, navigator.current().orElseThrow());
        verify(picker).onClosedByPlayer(view);
        verify(parent).refresh();
    }
}
