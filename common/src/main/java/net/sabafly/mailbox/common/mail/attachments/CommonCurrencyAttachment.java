package net.sabafly.mailbox.common.mail.attachments;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.BinaryTag;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.nbt.StringBinaryTag;
import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentIcon;
import net.sabafly.mailbox.api.attachment.AttachmentNbt;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.CurrencyContent;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import net.sabafly.mailbox.api.extension.ResolvedCurrency;
import net.sabafly.mailbox.common.MailBox;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;

/**
 * Platform-independent currency attachment backed by {@link net.sabafly.mailbox.common.module.extension.ModuleExtensions}
 * and {@link net.sabafly.mailbox.common.service.PlayerRuntime}.
 */
@NullMarked
public class CommonCurrencyAttachment extends BaseCommonAttachment<CommonCurrencyAttachment, CurrencyContent> {

    public static final AttachmentIcon DEFAULT_ICON = AttachmentIcon.of(Key.key("minecraft:emerald"));
    public static final int LEGACY_BINARY_LENGTH = 8;
    public static final String NBT_KEY_AMOUNT = "amount";
    public static final String NBT_KEY_CURRENCY = "currency";
    private static final byte[] V1_MAGIC = { 'M', 'B', 'C', 1 };
    public static final int MAX_PLAIN_AMOUNT_LENGTH = 1024;

    private final CurrencyContent value;

    public CommonCurrencyAttachment(
            String name,
            boolean received,
            AttachmentIcon icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            BigDecimal amount,
            @Nullable CurrencyId currency) {
        super(name, AttachmentType.CURRENCY, received, icon, receivedTime, expireDuration);
        this.value = new CurrencyContent(amount, currency);
    }

    public CommonCurrencyAttachment(
            UUID id,
            String name,
            boolean received,
            AttachmentIcon icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            BigDecimal amount,
            @Nullable CurrencyId currency) {
        super(id, name, AttachmentType.CURRENCY, received, icon, receivedTime, expireDuration);
        this.value = new CurrencyContent(amount, currency);
    }

    public static CommonCurrencyAttachment createNew(BigDecimal amount, @Nullable CurrencyId currency) {
        return new CommonCurrencyAttachment(
                formatSafe(amount, currency),
                false,
                DEFAULT_ICON,
                LocalDateTime.now(),
                defaultExpiration(null),
                amount,
                currency);
    }

    public static Optional<ResolvedCurrency> resolveCurrency(@Nullable CurrencyId currency) {
        return MailBox.tryExtensions().flatMap(ext -> ext.resolveCurrency(currency));
    }

    public static String formatSafe(BigDecimal amount, @Nullable CurrencyId currency) {
        return resolveCurrency(currency)
                .map(rc -> rc.format(amount))
                .orElseGet(() -> currency != null
                        ? amount.toPlainString() + " (" + currency.asString() + ")"
                        : amount.toPlainString());
    }

    @Override
    public void apply(UUID playerId) {
        ResolvedCurrency resolved = resolveCurrency(content().currency())
                .orElseThrow(() -> new IllegalStateException(
                        "Economy provider is not available for currency: "
                                + (content().currency() != null ? content().currency().asString() : "default")));
        if (!resolved.deposit(playerId, content().amount())) {
            throw new IllegalStateException("Failed to deposit currency to player " + playerId);
        }
        MailBox.tryInstance().ifPresent(core -> {
            try {
                String depositTemplate = MailBox.tryMessages().map(m -> m.deposit).orElse("Deposited {value}");
                Component msg = miniMessage().deserialize(depositTemplate.replaceAll(
                        "\\{value}", Matcher.quoteReplacement(resolved.format(content().amount()))));
                core.playerRuntime().sendMessage(playerId, msg);
            } catch (RuntimeException ignored) {
                // Deposit already succeeded; do not propagate notification/format errors
                // or MailServiceImpl would roll back the claimed flag and allow duplicate deposits.
            }
        });
    }

    @Override
    public boolean checkRequirement(UUID playerId) {
        return resolveCurrency(content().currency())
                .map(resolved -> resolved.has(playerId, content().amount()))
                .orElse(false);
    }

    @Override
    public boolean consumeRequirement(UUID playerId) {
        return resolveCurrency(content().currency())
                .map(resolved -> resolved.withdraw(playerId, content().amount()))
                .orElse(false);
    }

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

    public static CurrencyContent decodeNbtContent(CompoundBinaryTag payload) {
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

    public static CurrencyContent decodePayload(byte[] data) {
        if (data.length == LEGACY_BINARY_LENGTH) {
            return new CurrencyContent(ByteBuffer.wrap(data).getDouble(), null);
        }
        if (AttachmentNbt.looksLikeGzip(data)) {
            try {
                CompoundBinaryTag tag = AttachmentNbt.fromGzipBytes(data);
                return decodeNbtContent(tag);
            } catch (IllegalArgumentException ignored) {
                // Fall through to legacy double+currencyId decoding.
            }
        }
        if (data.length >= V1_MAGIC.length + 5
                && data[0] == V1_MAGIC[0]
                && data[1] == V1_MAGIC[1]
                && data[2] == V1_MAGIC[2]
                && data[3] == V1_MAGIC[3]) {
            try {
                ByteBuffer buffer = ByteBuffer.wrap(data, V1_MAGIC.length, data.length - V1_MAGIC.length);
                int amountLen = Short.toUnsignedInt(buffer.getShort());
                if (amountLen <= 0 || buffer.remaining() < amountLen + 2) {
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
            } catch (IllegalArgumentException v1Failure) {
                // Fall through in case a legacy double+currency payload starts with V1_MAGIC bytes.
                try {
                    return decodeLegacyDoublePayload(data);
                } catch (IllegalArgumentException ignored) {
                    throw v1Failure;
                }
            }
        }

        return decodeLegacyDoublePayload(data);
    }

    private static CurrencyContent decodeLegacyDoublePayload(byte[] data) {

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

    public static CommonCurrencyAttachment deserializeNbt(
            UUID id,
            @Nullable String name,
            boolean received,
            CompoundBinaryTag payload,
            AttachmentIcon icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        CurrencyContent decoded = decodeNbtContent(payload);
        String resolvedName = (name != null && !name.isBlank())
                ? name
                : formatSafe(decoded.amount(), decoded.currency());
        return new CommonCurrencyAttachment(
                id,
                resolvedName,
                received,
                icon,
                receivedTime,
                expireDuration,
                decoded.amount(),
                decoded.currency());
    }

    public static CommonCurrencyAttachment deserialize(
            UUID id,
            @Nullable String name,
            boolean received,
            byte[] data,
            AttachmentIcon icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        if (data.length != LEGACY_BINARY_LENGTH && AttachmentNbt.looksLikeGzip(data)) {
            try {
                return deserializeNbt(id, name, received, AttachmentNbt.fromGzipBytes(data),
                        icon, receivedTime, expireDuration);
            } catch (IllegalArgumentException ignored) {
                // Fall through to legacy decoding.
            }
        }
        CurrencyContent decoded = decodePayload(data);
        String resolvedName = (name != null && !name.isBlank())
                ? name
                : formatSafe(decoded.amount(), decoded.currency());
        return new CommonCurrencyAttachment(
                id,
                resolvedName,
                received,
                icon,
                receivedTime,
                expireDuration,
                decoded.amount(),
                decoded.currency());
    }

    @Override
    public CompoundBinaryTag toNbt() {
        return encodeNbt(content().amount(), content().currency());
    }

    @Override
    public byte[] serialize() {
        return AttachmentNbt.toGzipBytes(toNbt());
    }

    @Override
    public CommonCurrencyAttachment withCurrency(CurrencyId currencyId) {
        Objects.requireNonNull(currencyId, "currencyId");
        String currentName = getPlainName();
        String resolvedName = !currentName.isBlank()
                ? currentName
                : formatSafe(content().amount(), currencyId);
        return new CommonCurrencyAttachment(
                getId(),
                resolvedName,
                opened(),
                attachmentIcon(),
                getReceivedTime(),
                expireDuration(),
                content().amount(),
                currencyId);
    }

    @Override
    public CommonCurrencyAttachment create(boolean opened) {
        return new CommonCurrencyAttachment(
                getPlainName(),
                opened,
                attachmentIcon(),
                LocalDateTime.now(),
                defaultExpiration(expireDuration()),
                content().amount(),
                content().currency());
    }

    @Override
    public CommonCurrencyAttachment createTemplateCopy() {
        return new CommonCurrencyAttachment(
                getPlainName(),
                false,
                attachmentIcon(),
                null,
                expireDuration(),
                content().amount(),
                content().currency());
    }

    @Override
    public CurrencyContent content() {
        return value;
    }

    @Override
    public Component format() {
        return Component.text(formatSafe(content().amount(), content().currency()));
    }

    public static final class Builder extends BaseBuilder<CurrencyContent> {

        private final BigDecimal amount;
        private final @Nullable CurrencyId currency;

        private Builder(BigDecimal amount, @Nullable CurrencyId currency) {
            super(formatSafe(amount, currency), DEFAULT_ICON, defaultExpiration(null));
            this.amount = Objects.requireNonNull(amount, "amount");
            this.currency = currency;
        }

        public static Builder of(BigDecimal amount, @Nullable CurrencyId currency) {
            return new Builder(amount, currency);
        }

        @Override
        public Attachment<CurrencyContent> build() {
            return new CommonCurrencyAttachment(name, false, icon, null, expireDuration, amount, currency);
        }
    }
}
