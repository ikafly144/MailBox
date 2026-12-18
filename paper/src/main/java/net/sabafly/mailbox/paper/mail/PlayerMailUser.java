package net.sabafly.mailbox.paper.mail;

import com.google.common.base.Preconditions;
import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.UserStatus;
import org.bukkit.OfflinePlayer;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Objects;
import java.util.UUID;

@NullMarked
public record PlayerMailUser(
        OfflinePlayer player,
        Key key,
        UserStatus status,
        @Nullable String persistedName) implements PlayerUser {

    public PlayerMailUser(OfflinePlayer player, Key key) {
        this(player, key, UserStatus.ACTIVE, null);
    }

    public PlayerMailUser(OfflinePlayer player, Key key, UserStatus status) {
        this(player, key, status, null);
    }

    public PlayerMailUser {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(status, "status");
        Preconditions.checkArgument(key.namespace().equals("minecraft"),
                "Key namespace must be 'minecraft' for PlayerMailUser");
        persistedName = (persistedName != null && !persistedName.isBlank()) ? persistedName : null;
    }

    public PlayerMailUser withStatus(UserStatus newStatus) {
        return new PlayerMailUser(player, key, newStatus, persistedName);
    }

    @SuppressWarnings("PatternValidation")
    public static Key keyOf(OfflinePlayer offlinePlayer) {
        var name = offlinePlayer.getName();
        Preconditions.checkArgument(name != null && !name.isBlank(),
                "OfflinePlayer must have a name to generate a key");
        return Key.key("minecraft", MailUser.sanitizeName(name));
    }

    @Override
    public UUID id() {
        return player.getUniqueId();
    }

    @Override
    public String name() {
        if (persistedName != null && !persistedName.isBlank()) {
            return persistedName;
        }
        return Objects.requireNonNullElse(player.getName(), player.getUniqueId().toString());
    }

    @Override
    public @Nullable URI skinUrl() {
        var url = player.getPlayerProfile().getTextures().getSkin();
        if (url == null) {
            return null;
        }
        try {
            return url.toURI();
        } catch (URISyntaxException e) {
            return null;
        }
    }

    @Override
    public String toString() {
        return player.toString();
    }
}
