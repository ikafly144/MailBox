package net.sabafly.mailbox.paper.service;

import net.kyori.adventure.util.TriState;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import net.sabafly.mailbox.common.service.PlayerRuntime;
import net.sabafly.mailbox.paper.mail.attachments.ItemAttachment;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/**
 * In-memory {@link PlayerRuntime} for Paper unit tests using Mockito-mocked {@link Player}s.
 */
@NullMarked
final class TestPlayerRuntime implements PlayerRuntime {

    private final Map<UUID, Player> players;
    private final BiConsumer<UUID, Runnable> syncRunner;

    TestPlayerRuntime() {
        this(new ConcurrentHashMap<>(), (_, task) -> task.run());
    }

    private TestPlayerRuntime(Map<UUID, Player> players, BiConsumer<UUID, Runnable> syncRunner) {
        this.players = players;
        this.syncRunner = syncRunner;
    }

    TestPlayerRuntime withSyncRunner(BiConsumer<UUID, Runnable> syncRunner) {
        return new TestPlayerRuntime(this.players, syncRunner);
    }

    Player register(Player player) {
        players.put(player.getUniqueId(), player);
        return player;
    }

    void unregister(UUID playerId) {
        players.remove(playerId);
    }

    private @Nullable Player find(UUID playerId) {
        return players.get(playerId);
    }

    @Override
    public boolean isOnline(UUID playerId) {
        return find(playerId) != null;
    }

    @Override
    public Collection<UUID> onlinePlayerIds() {
        return List.copyOf(players.keySet());
    }

    @Override
    public String playerName(UUID playerId) {
        Player p = find(playerId);
        return p != null ? p.getName() : playerId.toString();
    }

    @Override
    public @Nullable String worldName(UUID playerId) {
        Player p = find(playerId);
        if (p == null) {
            return null;
        }
        World world = p.getWorld();
        return world != null ? world.getName() : null;
    }

    @Override
    public TriState permissionValue(UUID playerId, String node) {
        Player p = find(playerId);
        return p != null ? p.permissionValue(node) : TriState.NOT_SET;
    }

    @Override
    public boolean hasPermission(UUID playerId, String node) {
        Player p = find(playerId);
        return p != null && p.hasPermission(node);
    }

    @Override
    public boolean scheduleSync(UUID playerId, Runnable task, Runnable retired) {
        syncRunner.accept(playerId, task);
        return true;
    }

    @Override
    public boolean checkAttachmentRequirement(UUID playerId, CommonAttachment<?> attachment) {
        Player p = find(playerId);
        if (p == null) {
            return false;
        }
        if (attachment instanceof ItemAttachment item) {
            return item.checkRequirement(p);
        }
        return attachment.checkRequirement(playerId);
    }

    @Override
    public boolean consumeAttachmentRequirement(UUID playerId, CommonAttachment<?> attachment) {
        Player p = find(playerId);
        if (p == null) {
            return false;
        }
        if (attachment instanceof ItemAttachment item) {
            return item.consumeRequirement(p);
        }
        return attachment.consumeRequirement(playerId);
    }

    @Override
    public void applyAttachment(UUID playerId, CommonAttachment<?> attachment) {
        Player p = find(playerId);
        if (p == null) {
            throw new IllegalStateException("Test player is not registered as online: " + playerId);
        }
        if (attachment instanceof ItemAttachment item) {
            item.apply(p);
        } else {
            attachment.apply(playerId);
        }
    }

    @Override
    public void refundConsumedAttachment(UUID playerId, CommonAttachment<?> attachment) {
        Player p = find(playerId);
        if (p != null && attachment instanceof ItemAttachment itemAttachment) {
            p.give(itemAttachment.itemStack().clone());
        }
    }
}
