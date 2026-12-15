package net.sabafly.mailBox.module.builtin.packetevents;

import net.sabafly.mailBox.notification.ToastFrame;
import net.sabafly.mailBox.notification.ToastNotifier;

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
import net.sabafly.mailBox.MailBox;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.jspecify.annotations.NullMarked;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * PacketEvents-backed {@link ToastNotifier} that displays transient advancement
 * toast popups without persisting entries in the player's advancement tree.
 *
 * <p>Only instantiate this class after verifying the {@code packetevents} plugin
 * is enabled.
 */
@NullMarked
public final class PacketEventsToastNotifier implements ToastNotifier {

    private static final String CRITERION_ID = "trigger";

    @Override
    public boolean isAvailable() {
        var api = PacketEvents.getAPI();
        return api != null && api.isInitialized();
    }

    @Override
    public boolean sendToast(Player player, Component title, String iconKey, ToastFrame frame) {
        if (!isAvailable() || !player.isOnline()) {
            return false;
        }
        try {
            ItemStack bukkitIcon = resolveIcon(iconKey);
            var peIcon = SpigotConversionUtil.fromBukkitItemStack(bukkitIcon);
            AdvancementType advancementType = mapFrame(frame);

            ResourceLocation id = new ResourceLocation("mailbox", "toast/" + UUID.randomUUID());
            AdvancementDisplay display = new AdvancementDisplay(
                    title,
                    Component.empty(),
                    peIcon,
                    advancementType,
                    null,
                    true,
                    true);
            Advancement advancement = new Advancement(
                    null,
                    display,
                    List.of(CRITERION_ID),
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
            WrapperPlayServerUpdateAdvancements removePacket = new WrapperPlayServerUpdateAdvancements(
                    false,
                    List.of(),
                    Set.of(id),
                    Map.of(),
                    false);

            var playerManager = PacketEvents.getAPI().getPlayerManager();
            playerManager.sendPacket(player, grantPacket);
            playerManager.sendPacket(player, removePacket);
            return true;
        } catch (Throwable t) {
            MailBox.logger().warn("Failed to send toast notification to {}", player.getName(), t);
            return false;
        }
    }

    private static AdvancementType mapFrame(ToastFrame frame) {
        return switch (frame) {
            case TASK -> AdvancementType.TASK;
            case GOAL -> AdvancementType.GOAL;
            case CHALLENGE -> AdvancementType.CHALLENGE;
        };
    }

    private static ItemStack resolveIcon(String iconKey) {
        if (iconKey != null && !iconKey.isBlank()) {
            String trimmed = iconKey.trim();
            NamespacedKey key = NamespacedKey.fromString(trimmed.toLowerCase(Locale.ROOT));
            if (key != null) {
                ItemType itemType = RegistryAccess.registryAccess().getRegistry(RegistryKey.ITEM).get(key);
                if (itemType != null && itemType != ItemType.AIR) {
                    return itemType.createItemStack();
                }
            }
            Material matched = Material.matchMaterial(trimmed);
            if (matched != null && matched.isItem() && !matched.isAir()) {
                return ItemStack.of(matched);
            }
            MailBox.logger().warn("Invalid toast icon '{}', falling back to writable_book", iconKey);
        }
        return ItemType.WRITABLE_BOOK.createItemStack();
    }
}
