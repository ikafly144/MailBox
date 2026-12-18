package net.sabafly.mailbox.paper.module.builtin.packetevents;

import net.sabafly.mailbox.common.configuration.LegacyConfigMigrator;
import net.sabafly.mailbox.paper.notification.NotificationKind;
import org.jspecify.annotations.NullMarked;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.objectmapping.ConfigSerializable;
import org.spongepowered.configurate.yaml.NodeStyle;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * Module-scoped configuration for PacketEvents toast notifications, stored in
 * the {@code packetevents} module data directory.
 */
@NullMarked
@ConfigSerializable
public class ToastChannelConfig {

    private static final Logger LOGGER = LoggerFactory.getLogger(ToastChannelConfig.class);
    private static final List<String> LEGACY_TOAST_PATH = List.of("notification", "toast");

    public int loginDelayTicks = 20;
    public Entry newMail = new Entry("writable_book", ToastFrame.TASK);
    public Entry unreadMail = new Entry("book", ToastFrame.TASK);
    public Entry unreceivedAttachment = new Entry("chest", ToastFrame.GOAL);
    public Entry pendingCodMail = new Entry("gold_ingot", ToastFrame.GOAL);

    public Entry entryFor(NotificationKind kind) {
        return switch (kind) {
            case NEW_MAIL -> newMail != null ? newMail : new Entry("writable_book", ToastFrame.TASK);
            case UNREAD_MAIL -> unreadMail != null ? unreadMail : new Entry("book", ToastFrame.TASK);
            case UNRECEIVED_ATTACHMENT -> unreceivedAttachment != null ? unreceivedAttachment : new Entry("chest", ToastFrame.GOAL);
            case PENDING_COD_MAIL -> pendingCodMail != null ? pendingCodMail : new Entry("gold_ingot", ToastFrame.GOAL);
        };
    }

    public static ToastChannelConfig loadOrCreate(Path file) {
        return loadOrMigrate(file, LegacyConfigMigrator.NO_OP);
    }

    /**
     * Loads the module config from {@code file} if it already exists; otherwise
     * attempts to claim legacy {@code notification.toast} display settings via
     * {@code migrator} before persisting the new file.
     */
    public static ToastChannelConfig loadOrMigrate(Path file, LegacyConfigMigrator migrator) {
        try {
            Files.createDirectories(file.getParent());
            YamlConfigurationLoader loader = YamlConfigurationLoader.builder()
                    .path(file)
                    .nodeStyle(NodeStyle.BLOCK)
                    .build();
            Path migratedMarker = file.resolveSibling(".toast_migrated");
            if (!Files.exists(file)) {
                ToastChannelConfig initial = new ToastChannelConfig();
                boolean migrated = migrator.migrateSection(LEGACY_TOAST_PATH, legacyNode -> {
                    applyLegacyNode(initial, legacyNode);
                    if (!save(loader, initial)) {
                        return false;
                    }
                    writeMarker(migratedMarker);
                    return true;
                });
                if (migrated) {
                    deleteMarkerQuietly(migratedMarker);
                    LOGGER.info("Migrated legacy 'notification.toast' settings to {}", file.getFileName());
                } else if (!Files.exists(migratedMarker)) {
                    save(loader, initial);
                }
                return initial;
            }
            var node = loader.load();
            ToastChannelConfig loaded = node.get(ToastChannelConfig.class);
            // Only retry removing core notification.toast if this module config was previously
            // saved from legacy settings (tracked by .toast_migrated), without overwriting file.
            if (Files.exists(migratedMarker) && migrator.migrateSection(LEGACY_TOAST_PATH, _ -> true)) {
                deleteMarkerQuietly(migratedMarker);
            }
            return loaded != null ? loaded : new ToastChannelConfig();
        } catch (Exception e) {
            LOGGER.warn("Failed to load toast channel config from {}", file, e);
            return new ToastChannelConfig();
        }
    }

    private static void writeMarker(Path marker) {
        try {
            Files.writeString(marker, "migrated");
        } catch (Exception e) {
            LOGGER.warn("Failed to write migration marker {}", marker, e);
        }
    }

    private static void deleteMarkerQuietly(Path marker) {
        try {
            Files.deleteIfExists(marker);
        } catch (Exception e) {
            LOGGER.warn("Failed to delete migration marker {}", marker, e);
        }
    }

    private static boolean save(YamlConfigurationLoader loader, ToastChannelConfig config) {
        try {
            var node = loader.createNode();
            node.set(ToastChannelConfig.class, config);
            loader.save(node);
            return true;
        } catch (Exception e) {
            LOGGER.error("Failed to save toast channel config", e);
            return false;
        }
    }

    private static void applyLegacyNode(ToastChannelConfig target, CommentedConfigurationNode legacyToast) {
        if (!legacyToast.node("login-delay-ticks").virtual()) {
            target.loginDelayTicks = legacyToast.node("login-delay-ticks").getInt(target.loginDelayTicks);
        }
        applyLegacyEntry(target.newMail, legacyToast.node("new-mail"));
        applyLegacyEntry(target.unreadMail, legacyToast.node("unread-mail"));
        applyLegacyEntry(target.unreceivedAttachment, legacyToast.node("unreceived-attachment"));
        applyLegacyEntry(target.pendingCodMail, legacyToast.node("pending-cod-mail"));
    }

    private static void applyLegacyEntry(Entry target, CommentedConfigurationNode entryNode) {
        if (entryNode.virtual()) {
            return;
        }
        String icon = entryNode.node("icon").getString();
        if (icon != null && !icon.isBlank()) {
            target.icon = icon;
        }
        String rawFrame = entryNode.node("frame").getString();
        if (rawFrame != null && !rawFrame.isBlank()) {
            try {
                target.frame = ToastFrame.valueOf(rawFrame.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                // Keep default frame if legacy value is unrecognized
            }
        }
    }

    @ConfigSerializable
    public static class Entry {
        public String icon = "writable_book";
        public ToastFrame frame = ToastFrame.TASK;

        public Entry() {
        }

        public Entry(String icon, ToastFrame frame) {
            this.icon = icon;
            this.frame = frame;
        }
    }
}
