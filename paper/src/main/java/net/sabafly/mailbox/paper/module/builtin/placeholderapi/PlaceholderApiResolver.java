package net.sabafly.mailbox.paper.module.builtin.placeholderapi;

import me.clip.placeholderapi.PlaceholderAPI;
import net.sabafly.mailbox.api.extension.PlaceholderResolver;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.jspecify.annotations.NullMarked;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/**
 * {@link PlaceholderResolver} backed by PlaceholderAPI.
 */
@NullMarked
public final class PlaceholderApiResolver implements PlaceholderResolver {

    public static final String ID = "placeholderapi";

    private final Function<UUID, OfflinePlayer> offlinePlayerLookup;

    public PlaceholderApiResolver() {
        this(Bukkit::getOfflinePlayer);
    }

    public PlaceholderApiResolver(Function<UUID, OfflinePlayer> offlinePlayerLookup) {
        this.offlinePlayerLookup = Objects.requireNonNull(offlinePlayerLookup, "offlinePlayerLookup");
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public int priority() {
        return 0;
    }

    @Override
    public String resolve(UUID playerId, String text) {
        OfflinePlayer player = offlinePlayerLookup.apply(playerId);
        return PlaceholderAPI.setPlaceholders(player, text);
    }
}
