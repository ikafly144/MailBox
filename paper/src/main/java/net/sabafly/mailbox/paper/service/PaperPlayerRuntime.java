package net.sabafly.mailbox.paper.service;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.util.TriState;
import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import net.sabafly.mailbox.common.service.PlayerRuntime;
import net.sabafly.mailbox.paper.mail.IAttachment;
import net.sabafly.mailbox.paper.mail.attachments.ItemAttachment;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Paper/Folia implementation of {@link PlayerRuntime}.
 */
@NullMarked
public final class PaperPlayerRuntime implements PlayerRuntime {

    public static final PaperPlayerRuntime INSTANCE = new PaperPlayerRuntime();

    private static @Nullable Player findOnlinePlayer(UUID playerId) {
        return Bukkit.getServer() != null ? Bukkit.getPlayer(playerId) : null;
    }

    @Override
    public boolean isOnline(UUID playerId) {
        return findOnlinePlayer(playerId) != null;
    }

    @Override
    public Collection<UUID> onlinePlayerIds() {
        if (Bukkit.getServer() == null) {
            return List.of();
        }
        return Bukkit.getOnlinePlayers().stream().map(Player::getUniqueId).toList();
    }

    @Override
    public String playerName(UUID playerId) {
        Player player = findOnlinePlayer(playerId);
        return player != null ? player.getName() : playerId.toString();
    }

    @Override
    public @Nullable String worldName(UUID playerId) {
        Player player = findOnlinePlayer(playerId);
        if (player == null) {
            return null;
        }
        World world = player.getWorld();
        return world != null ? world.getName() : null;
    }

    @Override
    public TriState permissionValue(UUID playerId, String node) {
        Player player = findOnlinePlayer(playerId);
        return player != null ? player.permissionValue(node) : TriState.NOT_SET;
    }

    @Override
    public boolean hasPermission(UUID playerId, String node) {
        Player player = findOnlinePlayer(playerId);
        return player != null && player.hasPermission(node);
    }

    @Override
    public Optional<Audience> audience(UUID playerId) {
        return Optional.ofNullable(findOnlinePlayer(playerId));
    }

    @Override
    public boolean showNotice(UUID playerId, Component title, Component body) {
        return scheduleSync(playerId, () -> {
            Player player = findOnlinePlayer(playerId);
            if (player != null) {
                MailBoxPaper.uiManager().openNotice(player, title, body);
            }
        }, () -> {});
    }

    @Override
    public boolean dispatchConsoleCommand(String command) {
        if (Bukkit.getServer() == null) {
            return false;
        }
        ThreadUtils.runSync(() -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command));
        return true;
    }

    @Override
    public boolean dispatchPlayerCommand(UUID playerId, String command) {
        return scheduleSync(playerId, () -> {
            Player player = findOnlinePlayer(playerId);
            if (player != null) {
                Bukkit.dispatchCommand(player, command);
            }
        }, () -> {});
    }

    @Override
    public boolean scheduleSync(UUID playerId, Runnable task, Runnable retired) {
        Player player = findOnlinePlayer(playerId);
        if (player == null) {
            retired.run();
            return false;
        }
        return ThreadUtils.runSync(player, task, retired);
    }

    @Override
    public boolean checkAttachmentRequirement(UUID playerId, CommonAttachment<?> attachment) {
        Player player = findOnlinePlayer(playerId);
        if (player == null) {
            return false;
        }
        if (attachment instanceof IAttachment<?, ?> paper) {
            return paper.checkRequirement(player);
        }
        return attachment.checkRequirement(playerId);
    }

    @Override
    public boolean consumeAttachmentRequirement(UUID playerId, CommonAttachment<?> attachment) {
        Player player = findOnlinePlayer(playerId);
        if (player == null) {
            return false;
        }
        if (attachment instanceof IAttachment<?, ?> paper) {
            return paper.consumeRequirement(player);
        }
        return attachment.consumeRequirement(playerId);
    }

    @Override
    public void applyAttachment(UUID playerId, CommonAttachment<?> attachment) {
        Player player = findOnlinePlayer(playerId);
        if (player == null) {
            throw new IllegalStateException("Player is not online: " + playerId);
        }
        if (attachment instanceof IAttachment<?, ?> paper) {
            paper.apply(player);
        } else {
            attachment.apply(playerId);
        }
    }

    @Override
    public void refundConsumedAttachment(UUID playerId, CommonAttachment<?> attachment) {
        Player player = findOnlinePlayer(playerId);
        if (player != null && attachment instanceof ItemAttachment itemAttachment) {
            player.give(itemAttachment.itemStack().clone());
        }
    }

    public static String actorLabel(CommandSender sender) {
        if (sender instanceof Player player) {
            return "player:" + player.getName() + "(" + player.getUniqueId() + ")";
        }
        return "sender:" + sender.getName();
    }
}
