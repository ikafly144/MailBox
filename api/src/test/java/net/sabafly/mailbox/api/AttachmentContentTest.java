package net.sabafly.mailbox.api;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.sabafly.mailbox.api.attachment.CommandContent;
import net.sabafly.mailbox.api.attachment.CurrencyId;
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
    void vaultValueContentValidatesPositiveFiniteAmountAndOptionalCurrency() {
        VaultValueContent legacy = new VaultValueContent(12.5);
        assertEquals(12.5, legacy.value());
        assertNull(legacy.currency());

        CurrencyId gems = CurrencyId.parse("CoinsEngine:Gems");
        assertEquals("coinsengine", gems.namespace());
        assertEquals("gems", gems.currency());
        assertEquals("coinsengine:gems", gems.asString());

        VaultValueContent custom = new VaultValueContent(25.0, gems);
        assertEquals(25.0, custom.amount());
        assertEquals(gems, custom.currency());

        assertThrows(IllegalArgumentException.class, () -> new VaultValueContent(0.0));
        assertThrows(IllegalArgumentException.class, () -> new VaultValueContent(-5.0));
        assertThrows(IllegalArgumentException.class, () -> new VaultValueContent(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> new VaultValueContent(Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> CurrencyId.parse("missing-colon"));
        assertThrows(IllegalArgumentException.class, () -> CurrencyId.parse(":currency"));
        assertThrows(IllegalArgumentException.class, () -> CurrencyId.parse("ns:"));
        assertThrows(IllegalArgumentException.class, () -> CurrencyId.parse("a:b:c"));
        assertThrows(IllegalArgumentException.class, () -> CurrencyId.parse("bad ns:gold"));
    }
}
