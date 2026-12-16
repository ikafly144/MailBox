package net.sabafly.mailbox.api;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.sabafly.mailbox.api.attachment.CommandContent;
import net.sabafly.mailbox.api.attachment.CurrencyContent;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import net.sabafly.mailbox.api.attachment.ItemContent;
import net.sabafly.mailbox.api.attachment.MailItem;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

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
    void currencyContentValidatesPositiveAmountAndOptionalCurrency() {
        CurrencyContent defaultCur = new CurrencyContent(new BigDecimal("12.50"));
        assertEquals(0, new BigDecimal("12.50").compareTo(defaultCur.value()));
        assertEquals(0, new BigDecimal("12.50").compareTo(defaultCur.amount()));
        assertNull(defaultCur.currency());

        CurrencyId gems = CurrencyId.parse("CoinsEngine:Gems");
        assertEquals("coinsengine", gems.namespace());
        assertEquals("gems", gems.currency());
        assertEquals("coinsengine:gems", gems.asString());

        CurrencyContent custom = new CurrencyContent(25.0, gems);
        assertEquals(0, new BigDecimal("25.0").compareTo(custom.amount()));
        assertEquals(gems, custom.currency());

        assertThrows(IllegalArgumentException.class, () -> new CurrencyContent(BigDecimal.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new CurrencyContent(new BigDecimal("-5.0")));
        assertThrows(IllegalArgumentException.class, () -> new CurrencyContent(0.0));
        assertThrows(IllegalArgumentException.class, () -> new CurrencyContent(-5.0));
        assertThrows(IllegalArgumentException.class, () -> new CurrencyContent(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> new CurrencyContent(Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> CurrencyId.parse("missing-colon"));
        assertThrows(IllegalArgumentException.class, () -> CurrencyId.parse(":currency"));
        assertThrows(IllegalArgumentException.class, () -> CurrencyId.parse("ns:"));
        assertThrows(IllegalArgumentException.class, () -> CurrencyId.parse("a:b:c"));
        assertThrows(IllegalArgumentException.class, () -> CurrencyId.parse("bad ns:gold"));
    }
}
