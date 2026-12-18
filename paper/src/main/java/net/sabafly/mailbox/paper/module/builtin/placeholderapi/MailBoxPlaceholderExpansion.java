package net.sabafly.mailbox.paper.module.builtin.placeholderapi;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.api.storage.PlayerMailStats;
import net.sabafly.mailbox.common.service.PlayerMailStatsCache;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * PlaceholderAPI expansion exposing {@code %mailbox_*%} placeholders backed by
 * {@link PlayerMailStatsCache}.
 *
 * <p>Only instantiate this class after verifying the {@code PlaceholderAPI}
 * plugin is enabled.
 */
public final class MailBoxPlaceholderExpansion extends PlaceholderExpansion {

    private static final List<String> PLACEHOLDERS = List.of(
            "%mailbox_unread%",
            "%mailbox_total%",
            "%mailbox_read%",
            "%mailbox_unclaimed_attachments%",
            "%mailbox_pending_cod%",
            "%mailbox_max%",
            "%mailbox_remaining%",
            "%mailbox_has_unread%",
            "%mailbox_has_unclaimed_attachments%",
            "%mailbox_has_pending_cod%",
            "%mailbox_is_full%",
            "%mailbox_latest_subject%",
            "%mailbox_latest_subject_raw%",
            "%mailbox_latest_sender%");

    private final String author;
    private final String version;
    private final PlayerMailStatsCache statsCache;
    private final Supplier<Config> configSupplier;
    private final Supplier<Messages> messagesSupplier;

    public MailBoxPlaceholderExpansion(
            @NotNull String author,
            @NotNull String version,
            @NotNull PlayerMailStatsCache statsCache,
            @NotNull Supplier<Config> configSupplier,
            @NotNull Supplier<Messages> messagesSupplier) {
        this.author = Objects.requireNonNull(author, "author");
        this.version = Objects.requireNonNull(version, "version");
        this.statsCache = Objects.requireNonNull(statsCache, "statsCache");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.messagesSupplier = Objects.requireNonNull(messagesSupplier, "messagesSupplier");
    }

    @Override
    public @NotNull String getIdentifier() {
        return "mailbox";
    }

    @Override
    public @NotNull String getAuthor() {
        return author;
    }

    @Override
    public @NotNull String getVersion() {
        return version;
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public boolean canRegister() {
        return true;
    }

    @Override
    public @NotNull List<String> getPlaceholders() {
        return PLACEHOLDERS;
    }

    @Override
    public @Nullable String onRequest(@Nullable OfflinePlayer player, @NotNull String params) {
        if (player == null) {
            return null;
        }
        PlayerMailStats stats = statsCache.getOrTriggerRefresh(player.getUniqueId());
        Config cfg = configSupplier.get();
        int maxMailCount = cfg.mail.maxMailCount;
        String unlimitedSymbol = cfg.placeholder != null && cfg.placeholder.unlimitedSymbol != null
                ? cfg.placeholder.unlimitedSymbol
                : "∞";

        return switch (params.toLowerCase(Locale.ROOT)) {
            case "unread" -> String.valueOf(stats.unreadMails());
            case "total" -> String.valueOf(stats.totalMails());
            case "read" -> String.valueOf(stats.readMails());
            case "unclaimed_attachments" -> String.valueOf(stats.unclaimedAttachments());
            case "pending_cod" -> String.valueOf(stats.pendingCodMails());
            case "max" -> maxMailCount > 0 ? String.valueOf(maxMailCount) : unlimitedSymbol;
            case "remaining" -> maxMailCount > 0
                    ? String.valueOf(Math.max(0, maxMailCount - stats.totalMails()))
                    : unlimitedSymbol;
            case "has_unread" -> String.valueOf(stats.unreadMails() > 0);
            case "has_unclaimed_attachments" -> String.valueOf(stats.unclaimedAttachments() > 0);
            case "has_pending_cod" -> String.valueOf(stats.pendingCodMails() > 0);
            case "is_full" -> String.valueOf(maxMailCount > 0 && stats.totalMails() >= maxMailCount);
            case "latest_subject" -> resolveLatestSubjectPlain(stats);
            case "latest_subject_raw" ->
                stats.totalMails() > 0 && stats.latestSubject() != null ? stats.latestSubject() : "";
            case "latest_sender" ->
                stats.totalMails() > 0 && stats.latestSenderName() != null ? stats.latestSenderName() : "";
            default -> null;
        };
    }

    private String resolveLatestSubjectPlain(PlayerMailStats stats) {
        if (stats.totalMails() <= 0 || stats.latestSubject() == null) {
            return "";
        }
        String raw = stats.latestSubject();
        if (raw.isBlank()) {
            String empty = messagesSupplier.get().emptySubject;
            return PlainTextComponentSerializer.plainText().serialize(MiniMessage.miniMessage().deserialize(empty));
        }
        return PlainTextComponentSerializer.plainText().serialize(MiniMessage.miniMessage().deserialize(raw));
    }
}
