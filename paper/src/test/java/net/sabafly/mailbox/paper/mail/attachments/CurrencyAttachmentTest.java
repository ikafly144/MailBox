package net.sabafly.mailbox.paper.mail.attachments;

import net.sabafly.mailbox.api.attachment.CurrencyId;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.*;

class CurrencyAttachmentTest {

    @Test
    void currencyAttachmentRoundTripsLegacyAndV1BigDecimalBinaryFormats() {
        ItemStack icon = Mockito.mock(ItemStack.class);

        // Legacy 8-byte double payload (null currency) decodes cleanly to BigDecimal
        byte[] legacyBytes = ByteBuffer.allocate(8).putDouble(42.5).array();
        var legacy = CurrencyAttachment.decodePayload(legacyBytes);
        assertEquals(0, new BigDecimal("42.5").compareTo(legacy.amount()));
        assertNull(legacy.currency());

        // High-precision v1 BigDecimal + namespaced currency round-trip
        CurrencyId gems = CurrencyId.parse("coinsengine:gems");
        BigDecimal precise = new BigDecimal("12345678901234567890.123456");
        CurrencyAttachment custom = new CurrencyAttachment("precise", false, icon, null, null, precise, gems);
        byte[] encoded = custom.serialize();
        assertTrue(encoded.length > 8);

        var decoded = CurrencyAttachment.decodePayload(encoded);
        assertEquals(0, precise.compareTo(decoded.amount()));
        assertEquals(gems, decoded.currency());

        // v1 BigDecimal with null currency
        byte[] defaultEncoded = CurrencyAttachment.encodePayload(new BigDecimal("100"), null);
        var defaultDecoded = CurrencyAttachment.decodePayload(defaultEncoded);
        assertEquals(0, new BigDecimal("100").compareTo(defaultDecoded.amount()));
        assertNull(defaultDecoded.currency());

        // Legacy 8-byte double whose leading 4 bytes match V1_MAGIC ('M','B','C',1)
        byte[] magicCollidingLegacy = new byte[] { 'M', 'B', 'C', 1, 0, 0, 0, 0 };
        double expectedDouble = ByteBuffer.wrap(magicCollidingLegacy).getDouble();
        var magicDecoded = CurrencyAttachment.decodePayload(magicCollidingLegacy);
        assertEquals(0, BigDecimal.valueOf(expectedDouble).compareTo(magicDecoded.amount()));
        assertNull(magicDecoded.currency());

        // Extreme scientific notation is rejected before calling toPlainString()
        assertTrue(CurrencyAttachment.isValidPlainLength(new BigDecimal("1e2")));
        assertEquals(22L, CurrencyAttachment.plainStringLength(new BigDecimal("1e-20")));
        BigDecimal hugeNegExp = new BigDecimal("1e-100000000");
        assertFalse(CurrencyAttachment.isValidPlainLength(hugeNegExp));
        assertThrows(IllegalArgumentException.class,
                () -> CurrencyAttachment.encodePayload(hugeNegExp, null));
    }
}
