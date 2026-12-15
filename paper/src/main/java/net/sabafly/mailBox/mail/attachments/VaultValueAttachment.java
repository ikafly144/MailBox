package net.sabafly.mailBox.mail.attachments;

import net.kyori.adventure.text.Component;
import net.sabafly.mailBox.module.extension.ResolvedCurrency;
import net.sabafly.mailBox.utils.EconomyUtils;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import net.sabafly.mailbox.api.attachment.VaultValueContent;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.regex.Matcher;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.sabafly.mailBox.MailBox.messages;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public class VaultValueAttachment extends BaseAttachment<VaultValueAttachment, VaultValueContent> {

    private static final int LEGACY_BINARY_LENGTH = 8;

    private final VaultValueContent value;

    public VaultValueAttachment(
            String name,
            boolean received,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            double value) {
        this(name, received, previewItem, receivedTime, expireDuration, value, null);
    }

    public VaultValueAttachment(
            String name,
            boolean received,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            double value,
            @Nullable CurrencyId currency) {
        super(name, AttachmentType.VAULT_VALUE, received, previewItem, receivedTime, expireDuration);
        this.value = new VaultValueContent(value, currency);
    }

    private VaultValueAttachment(@Nullable LocalDateTime receivedTime, @Nullable Duration expireDuration,
            double value, @Nullable CurrencyId currency) {
        this(EconomyUtils.formatSafe(value, currency), false, ItemType.EMERALD.createItemStack(),
                receivedTime, expireDuration, value, currency);
    }

    protected VaultValueAttachment(UUID id, boolean received, @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration, double value, @Nullable CurrencyId currency) {
        super(id, EconomyUtils.formatSafe(value, currency), AttachmentType.VAULT_VALUE, received,
                ItemType.EMERALD.createItemStack(), receivedTime, expireDuration);
        this.value = new VaultValueContent(value, currency);
    }

    @Override
    public void apply(Player player) {
        ResolvedCurrency resolved = EconomyUtils.resolve(content().currency())
                .orElseThrow(() -> new IllegalStateException(
                        "Economy provider is not available for currency: "
                                + (content().currency() != null ? content().currency().asString() : "default")));
        if (!resolved.deposit(player, content().amount())) {
            throw new IllegalStateException("Failed to deposit currency to player " + player.getUniqueId());
        }
        player.sendMessage(miniMessage().deserialize(messages().deposit
                .replaceAll("\\{value}",
                        Matcher.quoteReplacement(resolved.format(content().amount())))));
    }

    @Override
    public boolean checkRequirement(Player player) {
        return EconomyUtils.resolve(content().currency())
                .map(resolved -> resolved.has(player, content().amount()))
                .orElse(false);
    }

    @Override
    public boolean consumeRequirement(Player player) {
        return EconomyUtils.resolve(content().currency())
                .map(resolved -> resolved.withdraw(player, content().amount()))
                .orElse(false);
    }

    @Override
    public byte[] serialize() {
        return encodePayload(content().amount(), content().currency());
    }

    public static byte[] encodePayload(double amount, @Nullable CurrencyId currency) {
        if (currency == null) {
            return ByteBuffer.allocate(LEGACY_BINARY_LENGTH).putDouble(amount).array();
        }
        byte[] currencyBytes = currency.asString().getBytes(StandardCharsets.UTF_8);
        if (currencyBytes.length > 0xFFFF) {
            throw new IllegalStateException("Currency identifier exceeds maximum length");
        }
        ByteBuffer buffer = ByteBuffer.allocate(LEGACY_BINARY_LENGTH + 2 + currencyBytes.length);
        buffer.putDouble(amount);
        buffer.putShort((short) currencyBytes.length);
        buffer.put(currencyBytes);
        return buffer.array();
    }

    public static VaultValueContent decodePayload(byte[] data) {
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
        return new VaultValueContent(amount, currency);
    }

    public static VaultValueAttachment deserialize(
            UUID id,
            String ignoredName,
            boolean received,
            byte[] data,
            ItemStack ignoredPreviewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        VaultValueContent decoded = decodePayload(data);
        return new VaultValueAttachment(id, received, receivedTime, expireDuration, decoded.amount(), decoded.currency());
    }

    @Override
    public VaultValueAttachment create(boolean opened) {
        return new VaultValueAttachment(
                getPlainName(),
                opened,
                getPreviewItem().clone(),
                LocalDateTime.now(),
                defaultExpiration(expireDuration()),
                content().amount(),
                content().currency());
    }

    @Override
    public VaultValueAttachment createTemplateCopy() {
        return new VaultValueAttachment(
                getPlainName(),
                false,
                getPreviewItem().clone(),
                null,
                expireDuration(),
                content().amount(),
                content().currency());
    }

    public static VaultValueAttachment createNew(double value) {
        return createNew(value, null);
    }

    public static VaultValueAttachment createNew(double value, @Nullable CurrencyId currency) {
        return new VaultValueAttachment(null, defaultExpiration(null), value, currency);
    }

    @Override
    public Component format() {
        return format(content())
                .append(Component.text(": "))
                .append(getName());
    }

    private static Component format(VaultValueContent content) {
        return Component.text("VAULT_VALUE[")
                .append(Component.text(EconomyUtils.formatSafe(content.amount(), content.currency())))
                .append(Component.text("]"));
    }

    @Override
    public VaultValueContent content() {
        return value;
    }

    public static final class Builder extends BaseBuilder<VaultValueContent> {

        private final VaultValueContent content;

        public static Builder of(double value) {
            return of(value, null);
        }

        public static Builder of(double value, @Nullable CurrencyId currency) {
            return new Builder(
                    EconomyUtils.formatSafe(value, currency),
                    ItemType.EMERALD.createItemStack(),
                    null,
                    new VaultValueContent(value, currency));
        }

        private Builder(String name, ItemStack icon, @Nullable Duration expireDuration, VaultValueContent content) {
            super(name, icon, expireDuration);
            this.content = content;
        }

        @Override
        public Attachment<VaultValueContent> build() {
            return new VaultValueAttachment(
                    name, false, icon.clone(), null, expireDuration, content.amount(), content.currency());
        }
    }
}
