package net.sabafly.mailbox.api;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.sabafly.mailbox.api.attachment.CommandContent;
import net.sabafly.mailbox.api.attachment.ItemContent;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.api.attachment.VaultValueContent;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AttachmentContentTest {

    @Test
    void itemContentHoldsImmutableMailItem() {
        MailItem item = MailItem.of(CompoundBinaryTag.builder()
                .putString(MailItem.KEY_ID, "minecraft:diamond")
                .putInt(MailItem.KEY_COUNT, 3)
                .build());

        ItemContent content = new ItemContent(item);
        assertEquals(item, content.value());
        assertThrows(NullPointerException.class, () -> new ItemContent(null));
    }

    @Test
    void commandContentRejectsBlankCommand() {
        assertEquals("say hello", new CommandContent("say hello").value());
        assertThrows(IllegalArgumentException.class, () -> new CommandContent("   "));
        assertThrows(NullPointerException.class, () -> new CommandContent(null));
    }

    @Test
    void vaultValueContentValidatesPositiveFiniteAmount() {
        assertEquals(12.5, new VaultValueContent(12.5).value());
        assertThrows(IllegalArgumentException.class, () -> new VaultValueContent(0.0));
        assertThrows(IllegalArgumentException.class, () -> new VaultValueContent(-5.0));
        assertThrows(IllegalArgumentException.class, () -> new VaultValueContent(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> new VaultValueContent(Double.POSITIVE_INFINITY));
    }
}
