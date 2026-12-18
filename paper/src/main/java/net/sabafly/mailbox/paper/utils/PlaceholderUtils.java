package net.sabafly.mailbox.paper.utils;

import net.kyori.adventure.text.ComponentLike;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.sabafly.mailbox.paper.MailBoxPaper;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;

public final class PlaceholderUtils {

    private PlaceholderUtils() {
    }

    public static ComponentLike deserialize(@NotNull OfflinePlayer player, @NotNull String string,
            @NotNull TagResolver... resolvers) {
        String resolved = setPlaceholder(player, string);
        return MiniMessage.miniMessage().deserialize(resolved, resolvers);
    }

    public static @NotNull String setPlaceholder(OfflinePlayer player, @NotNull String message) {
        return MailBoxPaper.tryExtensions()
                .map(ext -> ext.resolvePlaceholders(player.getUniqueId(), message))
                .orElse(message);
    }
}
