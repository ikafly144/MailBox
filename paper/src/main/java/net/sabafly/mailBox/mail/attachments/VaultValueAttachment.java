package net.sabafly.mailBox.mail.attachments;

import net.kyori.adventure.text.Component;
import net.sabafly.mailBox.MailBox;
import net.sabafly.mailBox.utils.EconomyUtils;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.VaultValueContent;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.nio.ByteBuffer;
import java.text.DecimalFormat;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.regex.Matcher;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.sabafly.mailBox.MailBox.messages;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public class VaultValueAttachment extends BaseAttachment<VaultValueAttachment, VaultValueContent> {

    private final VaultValueContent value;

    public VaultValueAttachment(
            String name,
            boolean received,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            double value) {
        super(name, AttachmentType.VAULT_VALUE, received, previewItem, receivedTime, expireDuration);
        this.value = new VaultValueContent(value);
    }

    private VaultValueAttachment(@Nullable LocalDateTime receivedTime, @Nullable Duration expireDuration,
            double value) {
        this(formatAmountSafe(value), false, ItemType.EMERALD.createItemStack(), receivedTime, expireDuration, value);
    }

    protected VaultValueAttachment(UUID id, boolean received, @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration, double value) {
        super(id, formatAmountSafe(value), AttachmentType.VAULT_VALUE, received, ItemType.EMERALD.createItemStack(),
                receivedTime, expireDuration);
        this.value = new VaultValueContent(value);
    }

    private static String formatAmountSafe(double amount) {
        if (MailBox.isVaultEnabled()) {
            try {
                return EconomyUtils.getEconomy().format(amount);
            } catch (Exception ignored) {
            }
        }
        return new DecimalFormat("#.##").format(amount);
    }

    @Override
    public void apply(Player player) {
        EconomyUtils.getEconomy().depositPlayer(player, content().amount());
        player.sendMessage(miniMessage().deserialize(messages().deposit
                .replaceAll("\\{value}",
                        Matcher.quoteReplacement(EconomyUtils.getEconomy().format(content().amount())))));
    }

    @Override
    public boolean checkRequirement(Player player) {
        return EconomyUtils.getEconomy().has(player, content().amount());
    }

    @Override
    public boolean consumeRequirement(Player player) {
        return EconomyUtils.getEconomy().withdrawPlayer(player, content().amount()).transactionSuccess();
    }

    @Override
    public byte[] serialize() {
        return ByteBuffer.allocate(8).putDouble(content().amount()).array();
    }

    public static VaultValueAttachment deserialize(
            UUID id,
            String ignoredName,
            boolean received,
            byte[] data,
            ItemStack ignoredPreviewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        return new VaultValueAttachment(id, received, receivedTime, expireDuration, ByteBuffer.wrap(data).getDouble());
    }

    @Override
    public VaultValueAttachment create(boolean opened) {
        return new VaultValueAttachment(
                getPlainName(),
                opened,
                getPreviewItem().clone(),
                LocalDateTime.now(),
                defaultExpiration(expireDuration()),
                content().amount());
    }

    @Override
    public VaultValueAttachment createTemplateCopy() {
        return new VaultValueAttachment(
                getPlainName(),
                false,
                getPreviewItem().clone(),
                null,
                expireDuration(),
                content().amount());
    }

    public static VaultValueAttachment createNew(double value) {
        return new VaultValueAttachment(null, defaultExpiration(null), value);
    }

    @Override
    public Component format() {
        return format(content())
                .append(Component.text(": "))
                .append(getName());
    }

    private static Component format(VaultValueContent content) {
        return Component.text("VAULT_VALUE[")
                .append(Component.text(formatAmountSafe(content.amount())))
                .append(Component.text("]"));
    }

    @Override
    public VaultValueContent content() {
        return value;
    }

    public static final class Builder extends BaseBuilder<VaultValueContent> {

        private final VaultValueContent content;

        public static Builder of(double value) {
            return new Builder(formatAmountSafe(value), ItemType.EMERALD.createItemStack(), null,
                    new VaultValueContent(value));
        }

        private Builder(String name, ItemStack icon, @Nullable Duration expireDuration, VaultValueContent content) {
            super(name, icon, expireDuration);
            this.content = content;
        }

        @Override
        public Attachment<VaultValueContent> build() {
            return new VaultValueAttachment(name, false, icon.clone(), null, expireDuration, content.amount());
        }
    }
}
