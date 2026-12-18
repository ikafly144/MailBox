package net.sabafly.mailbox.paper.module.builtin.placeholderapi;

import me.clip.placeholderapi.PlaceholderAPI;
import net.sabafly.mailbox.paper.module.extension.PlaceholderResolver;
import org.bukkit.OfflinePlayer;
import org.jspecify.annotations.NullMarked;

/**
 * {@link PlaceholderResolver} backed by PlaceholderAPI.
 */
@NullMarked
public final class PlaceholderApiResolver implements PlaceholderResolver {

    public static final String ID = "placeholderapi";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public int priority() {
        return 0;
    }

    @Override
    public String resolve(OfflinePlayer player, String text) {
        return PlaceholderAPI.setPlaceholders(player, text);
    }
}
