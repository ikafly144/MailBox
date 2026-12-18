package net.sabafly.mailbox.paper.mail.attachments;

import net.kyori.adventure.nbt.BinaryTag;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.nbt.StringBinaryTag;
import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.api.attachment.AttachmentNbt;
import net.sabafly.mailbox.api.extension.ResolvedCurrency;
import net.sabafly.mailbox.paper.utils.EconomyUtils;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.CurrencyContent;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.regex.Matcher;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.sabafly.mailbox.paper.MailBoxPaper.messages;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public class CurrencyAttachment extends BaseAttachment<CurrencyAttachment, CurrencyContent> {

    private static final int LEGACY_BINARY_LENGTH = 8;
    private static final byte[] V1_MAGIC = { 'M', 'B', 'C', 1 };
    /** Maximum allowed UTF-8/ASCII character length of {@link BigDecimal#toPlainString()}. */
    public static final int MAX_PLAIN_AMOUNT_LENGTH = 1024;

    private final CurrencyContent value;

    public CurrencyAttachment(
            String name,
            boolean received,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            BigDecimal amount) {
        this(name, received, previewItem, receivedTime, expireDuration, amount, null);
    }

    public CurrencyAttachment(
            String name,
            boolean received,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            BigDecimal amount,
            @Nullable CurrencyId currency) {
        super(name, AttachmentType.CURRENCY, received, previewItem, receivedTime, expireDuration);
        this.value = new CurrencyContent(amount, currency);
    }

    public CurrencyAttachment(
            UUID id,
            String name,
            boolean received,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            BigDecimal amount,
            @Nullable CurrencyId currency) {
        super(id, name, AttachmentType.CURRENCY, received, previewItem, receivedTime, expireDuration);
        this.value = new CurrencyContent(amount, currency);
    }

    private CurrencyAttachment(@Nullable LocalDateTime receivedTime, @Nullable Duration expireDuration,
            BigDecimal amount, @Nullable CurrencyId currency) {
        this(EconomyUtils.formatSafe(amount, currency), false, ItemType.EMERALD.createItemStack(),
                receivedTime, expireDuration, amount, currency);
    }

    protected CurrencyAttachment(UUID id, boolean received, @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration, BigDecimal amount, @Nullable CurrencyId currency) {
        super(id, EconomyUtils.formatSafe(amount, currency), AttachmentType.CURRENCY, received,
                ItemType.EMERALD.createItemStack(), receivedTime, expireDuration);
        this.value = new CurrencyContent(amount, currency);
    }

    @Override
    public void apply(Player player) {
        ResolvedCurrency resolved = EconomyUtils.resolve(content().currency())
                .orElseThrow(() -> new IllegalStateException(
                        "Economy provider is not available for currency: "
                                + (content().currency() != null ? content().currency().asString() : "default")));
        if (!resolved.deposit(player.getUniqueId(), content().amount())) {
            throw new IllegalStateException("Failed to deposit currency to player " + player.getUniqueId());
        }
        player.sendMessage(miniMessage().deserialize(messages().deposit
                .replaceAll("\\{value}",
                        Matcher.quoteReplacement(resolved.format(content().amount())))));
    }

    @Override
    public boolean checkRequirement(Player player) {
        return EconomyUtils.resolve(content().currency())
                .map(resolved -> resolved.has(player.getUniqueId(), content().amount()))
                .orElse(false);
    }

    @Override
    public boolean consumeRequirement(Player player) {
        return EconomyUtils.resolve(content().currency())
                .map(resolved -> resolved.withdraw(player.getUniqueId(), content().amount()))
                .orElse(false);
    }

    public static CompoundBinaryTag encodeNbt(BigDecimal amount, @Nullable CurrencyId currency) {
        if (!isValidPlainLength(amount)) {
            throw new IllegalArgumentException(
                    "Currency amount plain representation exceeds maximum length of " + MAX_PLAIN_AMOUNT_LENGTH);
        }
        CompoundBinaryTag.Builder builder = CompoundBinaryTag.builder()
                .putString("amount", amount.toPlainString());
        if (currency != null) {
            builder.putString("currency", currency.asString());
        }
        return builder.build();
    }

    @Override
    public CompoundBinaryTag toNbt() {
        return encodeNbt(content().amount(), content().currency());
    }

    @Override
    public byte[] serialize() {
        return AttachmentNbt.toGzipBytes(toNbt());
    }

    /**
     * Encodes currency payload using MailBox Currency v1 format:
     * {@code ['M','B','C',1][uint16 amountLen][UTF-8 plain BigDecimal][uint16 currencyLen][UTF-8 CurrencyId or empty]}.
     */
    /**
     * Computes the exact character length of {@link BigDecimal#toPlainString()} without
     * allocating the expanded string, preventing OOM on extreme scientific-notation inputs.
     */
    public static long plainStringLength(BigDecimal amount) {
        long sign = amount.signum() < 0 ? 1L : 0L;
        long prec = amount.precision();
        long scale = amount.scale();
        if (scale == 0L) {
            return sign + prec;
        }
        if (scale < 0L) {
            return sign + prec - scale;
        }
        if (scale < prec) {
            return sign + prec + 1L;
        }
        return sign + scale + 2L;
    }

    public static boolean isValidPlainLength(BigDecimal amount) {
        return plainStringLength(amount) <= MAX_PLAIN_AMOUNT_LENGTH;
    }

    public static byte[] encodePayload(BigDecimal amount, @Nullable CurrencyId currency) {
        if (!isValidPlainLength(amount)) {
            throw new IllegalArgumentException(
                    "Currency amount plain representation exceeds maximum length of " + MAX_PLAIN_AMOUNT_LENGTH);
        }
        byte[] amountBytes = amount.toPlainString().getBytes(StandardCharsets.UTF_8);
        byte[] currencyBytes = currency != null
                ? currency.asString().getBytes(StandardCharsets.UTF_8)
                : new byte[0];
        if (amountBytes.length > 0xFFFF || currencyBytes.length > 0xFFFF) {
            throw new IllegalStateException("Currency payload exceeds maximum length");
        }
        ByteBuffer buffer = ByteBuffer.allocate(
                V1_MAGIC.length + 2 + amountBytes.length + 2 + currencyBytes.length);
        buffer.put(V1_MAGIC);
        buffer.putShort((short) amountBytes.length);
        buffer.put(amountBytes);
        buffer.putShort((short) currencyBytes.length);
        buffer.put(currencyBytes);
        return buffer.array();
    }

    /**
     * Decodes both MailBox Currency v1 ({@link BigDecimal} + optional {@link CurrencyId})
     * and legacy 8-byte IEEE-754 {@code double} payloads.
     */
    public static CurrencyContent decodePayload(byte[] data) {
        // Exact 8-byte payloads are always legacy IEEE-754 double values (v1 requires at least 9 bytes
        // and valid GZIP requires at least 18 bytes). Handle this before GZIP/V1_MAGIC checks because
        // finite doubles can begin with 0x1F 0x8B or 'M','B','C',1.
        if (data.length == LEGACY_BINARY_LENGTH) {
            return new CurrencyContent(ByteBuffer.wrap(data).getDouble(), null);
        }
        if (AttachmentNbt.looksLikeGzip(data)) {
            try {
                CompoundBinaryTag tag = AttachmentNbt.fromGzipBytes(data);
                return decodeNbtContent(tag);
            } catch (IllegalArgumentException ignored) {
                // Legacy double+currencyId payloads whose double begins with 0x1F 0x8B are not GZIP.
            }
        }
        if (data.length >= V1_MAGIC.length + 5
                && data[0] == V1_MAGIC[0]
                && data[1] == V1_MAGIC[1]
                && data[2] == V1_MAGIC[2]
                && data[3] == V1_MAGIC[3]) {
            ByteBuffer buffer = ByteBuffer.wrap(data, V1_MAGIC.length, data.length - V1_MAGIC.length);
            int amountLen = Short.toUnsignedInt(buffer.getShort());
            if (buffer.remaining() < amountLen + 2) {
                throw new IllegalArgumentException("Corrupted v1 currency attachment amount length: " + amountLen);
            }
            byte[] amountBytes = new byte[amountLen];
            buffer.get(amountBytes);
            BigDecimal amount = new BigDecimal(new String(amountBytes, StandardCharsets.UTF_8));
            int currencyLen = Short.toUnsignedInt(buffer.getShort());
            if (buffer.remaining() != currencyLen) {
                throw new IllegalArgumentException(
                        "Corrupted v1 currency attachment currency length: expected " + currencyLen
                                + ", actual " + buffer.remaining());
            }
            @Nullable CurrencyId currency = null;
            if (currencyLen > 0) {
                byte[] currencyBytes = new byte[currencyLen];
                buffer.get(currencyBytes);
                currency = CurrencyId.parse(new String(currencyBytes, StandardCharsets.UTF_8));
            }
            return new CurrencyContent(amount, currency);
        }

        // Legacy 8-byte double (+ optional uint16 UTF-8 currency)
        if (data.length < LEGACY_BINARY_LENGTH) {
            throw new IllegalArgumentException("Corrupted currency attachment payload: length " + data.length);
        }
        ByteBuffer buffer = ByteBuffer.wrap(data);
        double amount = buffer.getDouble();
        @Nullable CurrencyId currency = null;
        if (data.length > LEGACY_BINARY_LENGTH) {
            if (data.length < LEGACY_BINARY_LENGTH + 2) {
                throw new IllegalArgumentException("Corrupted currency attachment header: length " + data.length);
            }
            int len = Short.toUnsignedInt(buffer.getShort());
            if (buffer.remaining() != len) {
                throw new IllegalArgumentException(
                        "Corrupted currency attachment currency length: expected " + len + ", actual " + buffer.remaining());
            }
            byte[] strBytes = new byte[len];
            buffer.get(strBytes);
            currency = CurrencyId.parse(new String(strBytes, StandardCharsets.UTF_8));
        }
        return new CurrencyContent(amount, currency);
    }

    private static CurrencyContent decodeNbtContent(CompoundBinaryTag payload) {
        BinaryTag amountTag = payload.get("amount");
        if (!(amountTag instanceof StringBinaryTag amountStr)) {
            throw new IllegalArgumentException(
                    "Missing or unsupported 'amount' tag in CurrencyAttachment NBT: " + amountTag);
        }
        BigDecimal amount = new BigDecimal(amountStr.value());
        if (!isValidPlainLength(amount)) {
            throw new IllegalArgumentException(
                    "Currency amount plain representation exceeds maximum length of " + MAX_PLAIN_AMOUNT_LENGTH);
        }
        BinaryTag currencyTag = payload.get("currency");
        @Nullable CurrencyId currency;
        if (currencyTag == null) {
            currency = null;
        } else if (currencyTag instanceof StringBinaryTag currencyStr) {
            currency = currencyStr.value().isEmpty() ? null : CurrencyId.parse(currencyStr.value());
        } else {
            throw new IllegalArgumentException(
                    "Unsupported 'currency' tag in CurrencyAttachment NBT: " + currencyTag);
        }
        return new CurrencyContent(amount, currency);
    }

    public static CurrencyAttachment deserializeNbt(
            UUID id,
            String ignoredName,
            boolean received,
            CompoundBinaryTag payload,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        CurrencyContent decoded = decodeNbtContent(payload);
        return new CurrencyAttachment(
                id,
                EconomyUtils.formatSafe(decoded.amount(), decoded.currency()),
                received,
                previewItem,
                receivedTime,
                expireDuration,
                decoded.amount(),
                decoded.currency());
    }

    public static CurrencyAttachment deserialize(
            UUID id,
            String ignoredName,
            boolean received,
            byte[] data,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        if (data.length != LEGACY_BINARY_LENGTH && AttachmentNbt.looksLikeGzip(data)) {
            try {
                return deserializeNbt(id, ignoredName, received, AttachmentNbt.fromGzipBytes(data),
                        previewItem, receivedTime, expireDuration);
            } catch (IllegalArgumentException ignored) {
                // Fall through to legacy decoding (e.g., legacy double+currencyId starting with 0x1F 0x8B).
            }
        }
        CurrencyContent decoded = decodePayload(data);
        return new CurrencyAttachment(
                id,
                EconomyUtils.formatSafe(decoded.amount(), decoded.currency()),
                received,
                previewItem,
                receivedTime,
                expireDuration,
                decoded.amount(),
                decoded.currency());
    }

    @Override
    public CurrencyAttachment create(boolean opened) {
        return new CurrencyAttachment(
                getPlainName(),
                opened,
                getPreviewItem().clone(),
                LocalDateTime.now(),
                defaultExpiration(expireDuration()),
                content().amount(),
                content().currency());
    }

    @Override
    public CurrencyAttachment createTemplateCopy() {
        return new CurrencyAttachment(
                getPlainName(),
                false,
                getPreviewItem().clone(),
                null,
                expireDuration(),
                content().amount(),
                content().currency());
    }

    /**
     * Returns a copy of this attachment pinned to {@code currency} (or {@code this}
     * if it already carries the same currency).
     */
    public CurrencyAttachment withCurrency(CurrencyId currency) {
        java.util.Objects.requireNonNull(currency, "currency");
        if (currency.equals(this.value.currency())) {
            return this;
        }
        return new CurrencyAttachment(
                getPlainName(),
                opened(),
                getPreviewItem().clone(),
                getReceivedTime(),
                expireDuration(),
                content().amount(),
                currency);
    }

    public static CurrencyAttachment createNew(BigDecimal amount) {
        return createNew(amount, null);
    }

    public static CurrencyAttachment createNew(BigDecimal amount, @Nullable CurrencyId currency) {
        return new CurrencyAttachment(null, defaultExpiration(null), amount, currency);
    }

    public static CurrencyAttachment createNew(double amount) {
        return createNew(BigDecimal.valueOf(amount), null);
    }

    @Override
    public Component format() {
        return format(content());
    }

    private static Component format(CurrencyContent content) {
        return Component.text("CURRENCY[")
                .append(Component.text(EconomyUtils.formatSafe(content.amount(), content.currency())))
                .append(Component.text("]"));
    }

    @Override
    public CurrencyContent content() {
        return value;
    }

    public static final class Builder extends BaseBuilder<CurrencyContent> {

        private final CurrencyContent content;

        public static Builder of(BigDecimal amount) {
            return of(amount, null);
        }

        public static Builder of(BigDecimal amount, @Nullable CurrencyId currency) {
            return new Builder(
                    EconomyUtils.formatSafe(amount, currency),
                    ItemType.EMERALD.createItemStack(),
                    defaultExpiration(null),
                    new CurrencyContent(amount, currency));
        }

        private Builder(String name, ItemStack icon, @Nullable Duration expireDuration, CurrencyContent content) {
            super(name, icon, expireDuration);
            this.content = content;
        }

        @Override
        public Attachment<CurrencyContent> build() {
            return new CurrencyAttachment(
                    name,
                    false,
                    icon,
                    null,
                    expireDuration,
                    content.amount(),
                    content.currency());
        }
    }
}
