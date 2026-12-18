package net.sabafly.mailbox.paper.ui.core;

import net.kyori.adventure.text.event.ClickEvent;
import net.sabafly.mailbox.paper.ui.dialog.DialogScreen;
import net.sabafly.mailbox.paper.ui.inventory.InventoryScreen;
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

    @Test
    void activateAndTransitionsInvalidatePreviousDialogClickScope() {
        Player player = Mockito.mock(Player.class);
        ScreenNavigator navigator = new ScreenNavigator(player);
        Screen root = Mockito.mock(Screen.class);
        Screen child = Mockito.mock(Screen.class);
        Screen replacement = Mockito.mock(Screen.class);
        InventoryScreen inv = Mockito.mock(InventoryScreen.class);
        InventoryView view = Mockito.mock(InventoryView.class);

        navigator.openRoot(root);
        DialogClickScope first = new DialogClickScope(_ -> ClickEvent.copyToClipboard("1"));
        DialogClickScope second = new DialogClickScope(_ -> ClickEvent.copyToClipboard("2"));
        navigator.activateDialogClicks(first);
        navigator.activateDialogClicks(second);
        assertTrue(first.isInvalidated());
        assertFalse(second.isInvalidated());

        navigator.push(child);
        assertTrue(second.isInvalidated());

        DialogClickScope third = new DialogClickScope(_ -> ClickEvent.copyToClipboard("3"));
        navigator.activateDialogClicks(third);
        navigator.pop();
        assertTrue(third.isInvalidated());

        DialogClickScope fourth = new DialogClickScope(_ -> ClickEvent.copyToClipboard("4"));
        navigator.activateDialogClicks(fourth);
        navigator.replace(replacement);
        assertTrue(fourth.isInvalidated());

        DialogClickScope fifth = new DialogClickScope(_ -> ClickEvent.copyToClipboard("5"));
        navigator.activateDialogClicks(fifth);
        navigator.closeAll();
        assertTrue(fifth.isInvalidated());

        navigator.openRoot(inv);
        DialogClickScope sixth = new DialogClickScope(_ -> ClickEvent.copyToClipboard("6"));
        navigator.activateDialogClicks(sixth);
        navigator.onInventoryClosedByPlayer(inv, view);
        assertTrue(sixth.isInvalidated());

        DialogClickScope seventh = new DialogClickScope(_ -> ClickEvent.copyToClipboard("7"));
        navigator.activateDialogClicks(seventh);
        navigator.clearWithoutClosing();
        assertTrue(seventh.isInvalidated());
    }

    @Test
    void dialogDismissesOnlyWhenExitingStackWithoutNextScreen() {
        Player player = Mockito.mock(Player.class);
        ScreenNavigator navigator = new ScreenNavigator(player);

        DialogScreen root = Mockito.mock(DialogScreen.class);
        DialogScreen child = Mockito.mock(DialogScreen.class);
        DialogScreen grandchild = Mockito.mock(DialogScreen.class);
        DialogScreen replacement = Mockito.mock(DialogScreen.class);
        DialogScreen newRoot = Mockito.mock(DialogScreen.class);

        // Pop to parent: child only closes, never dismisses
        navigator.openRoot(root);
        navigator.push(child);
        assertTrue(navigator.pop());
        verify(child).close();
        verify(child, never()).dismiss();
        verify(root).refresh();

        // Replace: old top only closes, never dismisses
        navigator.replace(replacement);
        verify(root).close();
        verify(root, never()).dismiss();

        // openRoot over active dialog: old top only closes, never dismisses
        navigator.openRoot(newRoot);
        verify(replacement).close();
        verify(replacement, never()).dismiss();

        // closeAll: top dismisses, lower screens only close
        DialogScreen nested = Mockito.mock(DialogScreen.class);
        navigator.push(nested);
        navigator.closeAll();
        verify(nested).dismiss();
        verify(newRoot).close();
        verify(newRoot, never()).dismiss();

        // pop(2) emptying the stack: top dismisses, lower screen only closes
        navigator.openRoot(root);
        navigator.push(grandchild);
        assertTrue(navigator.pop(2));
        verify(grandchild).dismiss();
        verify(root, times(2)).close();
        verify(root, never()).dismiss();

        // Single pop emptying the stack: dismisses
        DialogScreen solo = Mockito.mock(DialogScreen.class);
        navigator.push(solo);
        assertTrue(navigator.pop());
        verify(solo).dismiss();
    }
}
