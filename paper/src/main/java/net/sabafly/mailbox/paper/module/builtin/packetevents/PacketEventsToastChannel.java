package net.sabafly.mailbox.paper.module.builtin.packetevents;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.advancements.Advancement;
import com.github.retrooper.packetevents.protocol.advancements.AdvancementDisplay;
import com.github.retrooper.packetevents.protocol.advancements.AdvancementHolder;
import com.github.retrooper.packetevents.protocol.advancements.AdvancementProgress;
import com.github.retrooper.packetevents.protocol.advancements.AdvancementType;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAdvancements;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.sabafly.mailbox.api.extension.MailNotification;
import net.sabafly.mailbox.api.extension.NotificationChannel;
import net.sabafly.mailbox.api.extension.NotificationKind;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.paper.utils.PlaceholderUtils;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.Supplier;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;

/**
 * PacketEvents-backed {@link NotificationChannel} that displays transient
 * advancement toast popups without persisting entries in the player's
 * advancement tree.
 */
@NullMarked
public final class PacketEventsToastChannel implements NotificationChannel {

    public static final String ID = "toast";
    private static final String CRITERION_ID = "trigger";

    private final Plugin plugin;
    private final Supplier<Messages> messagesSupplier;
    private final Function<UUID, @Nullable Player> onlinePlayerLookup;
    private volatile ToastChannelConfig channelConfig;
    private final ConcurrentHashMap<UUID, AtomicLong> playerGenerations = new ConcurrentHashMap<>();

    public PacketEventsToastChannel(
            Plugin plugin,
            Supplier<Messages> messagesSupplier,
            ToastChannelConfig channelConfig) {
        this(plugin, messagesSupplier, channelConfig, Bukkit::getPlayer);
    }

    public PacketEventsToastChannel(
            Plugin plugin,
            Supplier<Messages> messagesSupplier,
            ToastChannelConfig channelConfig,
            Function<UUID, @Nullable Player> onlinePlayerLookup) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.messagesSupplier = Objects.requireNonNull(messagesSupplier, "messagesSupplier");
        this.channelConfig = Objects.requireNonNull(channelConfig, "channelConfig");
        this.onlinePlayerLookup = Objects.requireNonNull(onlinePlayerLookup, "onlinePlayerLookup");
    }

    public void updateConfig(ToastChannelConfig channelConfig) {
        this.channelConfig = Objects.requireNonNull(channelConfig, "channelConfig");
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Component displayName() {
        return miniMessage().deserialize(messagesSupplier.get().notifyChannelToastName);
    }

    @Override
    public int priority() {
        return 50;
    }

    @Override
    public boolean isAvailable() {
        var api = PacketEvents.getAPI();
        return api != null && api.isInitialized();
    }

    @Override
    public boolean defaultEnabled() {
        return true;
    }

    @Override
    public void onDisableForPlayer(UUID playerId) {
        invalidateScheduledFor(playerId);
    }

    long currentGeneration(UUID playerId) {
        AtomicLong counter = playerGenerations.get(playerId);
        return counter != null ? counter.get() : 0L;
    }

    void invalidateScheduledFor(UUID playerId) {
        playerGenerations.computeIfAbsent(playerId, _ -> new AtomicLong()).incrementAndGet();
    }

    @Override
    public void send(UUID playerId, MailNotification notification) {
        Player player = onlinePlayerLookup.apply(playerId);
        if (player == null) {
            return;
        }
        long scheduledGeneration = currentGeneration(playerId);
        ThreadUtils.runSync(player, () -> {
            if (!player.isOnline() || currentGeneration(playerId) != scheduledGeneration) {
                return;
            }
            sendSingleToast(player, notification);
        });
    }

    @Override
    public void sendBatch(UUID playerId, List<MailNotification> notifications) {
        if (notifications.isEmpty()) {
            return;
        }
        Player player = onlinePlayerLookup.apply(playerId);
        if (player == null) {
            return;
        }
        long scheduledGeneration = currentGeneration(playerId);
        int delayTicks = Math.max(0, channelConfig.loginDelayTicks);
        Runnable task = () -> {
            if (!player.isOnline() || currentGeneration(playerId) != scheduledGeneration) {
                return;
            }
            for (MailNotification notification : notifications) {
                if (currentGeneration(playerId) != scheduledGeneration) {
                    return;
                }
                sendSingleToast(player, notification);
            }
        };
        if (delayTicks > 0) {
            player.getScheduler().runDelayed(plugin, _ -> task.run(), null, delayTicks);
        } else {
            ThreadUtils.runSync(player, task);
        }
    }

    private void sendSingleToast(Player player, MailNotification notification) {
        if (!isAvailable() || !player.isOnline()) {
            return;
        }
        Messages msg = messagesSupplier.get();
        ToastChannelConfig.Entry entry = channelConfig.entryFor(notification.kind());
        String template = templateFor(notification.kind(), msg);
        Component title = PlaceholderUtils.deserialize(
                player,
                template,
                TagResolver.builder().tag("count", Tag.inserting(Component.text(notification.count()))).build())
                .asComponent();

        try {
            var playerManager = PacketEvents.getAPI().getPlayerManager();
            var user = playerManager.getUser(player);
            if (user == null) {
                return;
            }

            ResourceLocation id = new ResourceLocation(
                    "mailbox",
                    "toast_" + UUID.randomUUID().toString().replace("-", ""));
            ItemStack bukkitIcon = resolveIcon(entry.icon);
            var peIcon = SpigotConversionUtil.fromBukkitItemStack(bukkitIcon);

            AdvancementDisplay display = new AdvancementDisplay(
                    title,
                    Component.empty(),
                    peIcon,
                    mapFrame(entry.frame),
                    null,
                    true,
                    false);

            Advancement advancement = new Advancement(
                    null,
                    display,
                    List.of(List.of(CRITERION_ID)),
                    false);

            AdvancementHolder holder = new AdvancementHolder(id, advancement);
            AdvancementProgress progress = new AdvancementProgress(
                    Map.of(CRITERION_ID, new AdvancementProgress.CriterionProgress(System.currentTimeMillis())));

            WrapperPlayServerUpdateAdvancements grantPacket = new WrapperPlayServerUpdateAdvancements(
                    false,
                    List.of(holder),
                    Set.of(),
                    Map.of(id, progress),
                    true);
            WrapperPlayServerUpdateAdvancements revokePacket = new WrapperPlayServerUpdateAdvancements(
                    false,
                    List.of(),
                    Set.of(id),
                    Map.of(),
                    false);

            user.sendPacket(grantPacket);
            user.sendPacket(revokePacket);
        } catch (Throwable t) {
            MailBoxPaper.logger().warn("Failed to send PacketEvents toast notification to {}", player.getName(), t);
        }
    }

    private static String templateFor(NotificationKind kind, Messages msg) {
        return switch (kind) {
            case NEW_MAIL -> msg.toastNewMail;
            case UNREAD_MAIL -> msg.toastUnreadMail;
            case UNRECEIVED_ATTACHMENT -> msg.toastUnreceivedAttachment;
            case PENDING_COD_MAIL -> msg.toastPendingCodMail;
        };
    }

    private static AdvancementType mapFrame(ToastFrame frame) {
        return switch (frame) {
            case TASK -> AdvancementType.TASK;
            case GOAL -> AdvancementType.GOAL;
            case CHALLENGE -> AdvancementType.CHALLENGE;
        };
    }

    private static ItemStack resolveIcon(String rawIcon) {
        if (rawIcon != null && !rawIcon.isBlank()) {
            String trimmed = rawIcon.trim().toLowerCase(Locale.ROOT);
            NamespacedKey key = trimmed.contains(":")
                    ? NamespacedKey.fromString(trimmed)
                    : NamespacedKey.minecraft(trimmed);
            if (key != null) {
                ItemType itemType = RegistryAccess.registryAccess().getRegistry(RegistryKey.ITEM).get(key);
                if (itemType != null) {
                    return itemType.createItemStack();
                }
            }
            Material mat = Material.matchMaterial(rawIcon.trim());
            if (mat != null && mat.isItem()) {
                return ItemStack.of(mat);
            }
        }
        return ItemStack.of(Material.WRITABLE_BOOK);
    }
}
