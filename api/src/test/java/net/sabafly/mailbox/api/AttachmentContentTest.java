package net.sabafly.mailbox.api;

import net.sabafly.mailbox.api.attachment.CommandContent;
import net.sabafly.mailbox.api.attachment.ItemContent;
import net.sabafly.mailbox.api.attachment.VaultValueContent;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AttachmentContentTest {

    @Test
    void itemContentClonesOnConstructionAndAccess() {
        ItemStack original = Mockito.mock(ItemStack.class);
        ItemStack copy1 = Mockito.mock(ItemStack.class);
        ItemStack copy2 = Mockito.mock(ItemStack.class);
        when(original.clone()).thenReturn(copy1);
        when(copy1.clone()).thenReturn(copy2);

        ItemContent content = new ItemContent(original);
        assertSame(copy2, content.value());
        verify(original).clone();
        verify(copy1).clone();
    }

    @Test
    void vaultValueContentValidatesPositiveFiniteAmount() {
        assertThrows(IllegalArgumentException.class, () -> new VaultValueContent(0.0));
        assertThrows(IllegalArgumentException.class, () -> new VaultValueContent(-10.5));
        assertThrows(IllegalArgumentException.class, () -> new VaultValueContent(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> new VaultValueContent(Double.POSITIVE_INFINITY));

        VaultValueContent valid = new VaultValueContent(125.5);
        assertEquals(125.5, valid.amount());
        assertEquals(125.5, valid.value());
    }

    @Test
    void commandContentRejectsBlankCommand() {
        assertThrows(IllegalArgumentException.class, () -> new CommandContent("   "));
        assertEquals("give {player} diamond 1", new CommandContent("give {player} diamond 1").value());
    }
}
