package net.sabafly.mailbox.api.paper;

import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.MailBoxProvider;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentContent;
import net.sabafly.mailbox.api.attachment.ItemContent;
import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.PluginUser;
import net.sabafly.mailbox.api.query.BulkClaimResult;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Paper/Bukkit convenience facade wrapping the platform-independent
 * {@link MailBoxAPI}.
 */
public final class PaperMailBox {

    private final MailBoxAPI api;

    private PaperMailBox(MailBoxAPI api) {
        this.api = Objects.requireNonNull(api, "api");
    }

    public static PaperMailBox of(MailBoxAPI api) {
        return new PaperMailBox(api);
    }

    public static PaperMailBox get() {
        return new PaperMailBox(MailBoxProvider.get());
    }

    public static Optional<PaperMailBox> getOptional() {
        return MailBoxProvider.getOptional().map(PaperMailBox::new);
    }

    public MailBoxAPI api() {
        return api;
    }

    public CompletableFuture<PlayerUser> registerPlayer(OfflinePlayer player) {
        Objects.requireNonNull(player, "player");
        String name = player.getName() != null ? player.getName() : player.getUniqueId().toString();
        return api.users().registerPlayer(player.getUniqueId(), name);
    }

    public CompletableFuture<Boolean> isPlayerRegistered(OfflinePlayer player) {
        Objects.requireNonNull(player, "player");
        return api.users().isPlayerRegistered(player.getUniqueId());
    }

    public CompletableFuture<Optional<PlayerUser>> syncPlayerProfile(OfflinePlayer player) {
        Objects.requireNonNull(player, "player");
        String name = player.getName() != null ? player.getName() : player.getUniqueId().toString();
        return api.users().syncPlayerProfile(player.getUniqueId(), name);
    }

    public CompletableFuture<PluginUser> registerPluginUser(Plugin plugin, String name, @Nullable String skinId) {
        Objects.requireNonNull(plugin, "plugin");
        return api.users().registerPluginUser(plugin.namespace(), name, skinId);
    }

    public CompletableFuture<Optional<PluginUser>> findPluginUser(Plugin plugin, String name) {
        Objects.requireNonNull(plugin, "plugin");
        return api.users().findPluginUser(plugin.namespace(), name);
    }

    public Attachment.Builder<ItemContent> itemAttachment(ItemStack item) {
        return api.attachments().item(PaperMailItems.fromItemStack(item));
    }

    public <C extends AttachmentContent<?>> Attachment.Builder<C> withIcon(
            Attachment.Builder<C> builder,
            ItemStack icon) {
        Objects.requireNonNull(builder, "builder");
        return builder.icon(PaperMailItems.fromItemStack(icon));
    }

    public CompletableFuture<Boolean> claimAttachment(Player player, UUID mailId, UUID attachmentId) {
        Objects.requireNonNull(player, "player");
        return api.mails().claimAttachment(player.getUniqueId(), mailId, attachmentId);
    }

    public CompletableFuture<BulkClaimResult> claimAllAttachments(Player player, Collection<UUID> mailIds) {
        Objects.requireNonNull(player, "player");
        return api.mails().claimAllAttachments(player.getUniqueId(), mailIds);
    }

    public CompletableFuture<Mail> payCod(Player payer, UUID mailId) {
        Objects.requireNonNull(payer, "payer");
        return api.mails().payCod(payer.getUniqueId(), mailId);
    }

    public CompletableFuture<Mail> rejectCod(Player receiver, UUID mailId) {
        Objects.requireNonNull(receiver, "receiver");
        return api.mails().rejectCod(receiver.getUniqueId(), mailId);
    }

    public void openInbox(Player viewer) {
        Objects.requireNonNull(viewer, "viewer");
        api.ui().ifPresent(ui -> ui.openInbox(viewer.getUniqueId()));
    }

    public void openInbox(Player viewer, MailUser owner) {
        Objects.requireNonNull(viewer, "viewer");
        api.ui().ifPresent(ui -> ui.openInbox(viewer.getUniqueId(), owner));
    }

    public void openCompose(Player viewer, @Nullable MailUser recipient) {
        Objects.requireNonNull(viewer, "viewer");
        api.ui().ifPresent(ui -> ui.openCompose(viewer.getUniqueId(), recipient));
    }
}
