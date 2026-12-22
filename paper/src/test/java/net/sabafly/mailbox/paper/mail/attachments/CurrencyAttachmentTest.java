package net.sabafly.mailbox.paper.mail.attachments;

import net.sabafly.mailbox.api.attachment.AttachmentIcon;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import net.sabafly.mailbox.common.mail.attachments.CommonCurrencyAttachment;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.*;

class CurrencyAttachmentTest {

    @Test
    void currencyAttachmentRoundTripsLegacyAndV1BigDecimalBinaryFormats() {
        // Legacy 8-byte double payload (null currency) decodes cleanly to BigDecimal
        byte[] legacyBytes = ByteBuffer.allocate(8).putDouble(42.5).array();
        var legacy = CommonCurrencyAttachment.decodePayload(legacyBytes);
        assertEquals(0, new BigDecimal("42.5").compareTo(legacy.amount()));
        assertNull(legacy.currency());

        // High-precision v1 BigDecimal + namespaced currency round-trip
        CurrencyId gems = CurrencyId.parse("coinsengine:gems");
        BigDecimal precise = new BigDecimal("12345678901234567890.123456");
        CommonCurrencyAttachment custom = new CommonCurrencyAttachment(
                "precise", false, AttachmentIcon.defaultIcon(), null, null, precise, gems);
        byte[] encoded = custom.serialize();
        assertTrue(encoded.length > 8);

        var decoded = CommonCurrencyAttachment.decodePayload(encoded);
        assertEquals(0, precise.compareTo(decoded.amount()));
        assertEquals(gems, decoded.currency());

        // v1 BigDecimal with null currency
        byte[] defaultEncoded = CommonCurrencyAttachment.encodePayload(new BigDecimal("100"), null);
        var defaultDecoded = CommonCurrencyAttachment.decodePayload(defaultEncoded);
        assertEquals(0, new BigDecimal("100").compareTo(defaultDecoded.amount()));
        assertNull(defaultDecoded.currency());

        // Legacy 8-byte double whose leading 4 bytes match V1_MAGIC ('M','B','C',1)
        byte[] magicCollidingLegacy = new byte[] { 'M', 'B', 'C', 1, 0, 0, 0, 0 };
        double expectedDouble = ByteBuffer.wrap(magicCollidingLegacy).getDouble();
        var magicDecoded = CommonCurrencyAttachment.decodePayload(magicCollidingLegacy);
        assertEquals(0, BigDecimal.valueOf(expectedDouble).compareTo(magicDecoded.amount()));
        assertNull(magicDecoded.currency());

        // Extreme scientific notation is rejected before calling toPlainString()
        assertTrue(CommonCurrencyAttachment.isValidPlainLength(new BigDecimal("1e2")));
        assertEquals(22L, CommonCurrencyAttachment.plainStringLength(new BigDecimal("1e-20")));
        BigDecimal hugeNegExp = new BigDecimal("1e-100000000");
        assertFalse(CommonCurrencyAttachment.isValidPlainLength(hugeNegExp));
        assertThrows(IllegalArgumentException.class,
                () -> CommonCurrencyAttachment.encodePayload(hugeNegExp, null));
    }
}
