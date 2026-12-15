package net.sabafly.mailBox.module.builtin.packetevents;

import net.sabafly.mailBox.notification.NotificationKind;
import org.jspecify.annotations.NullMarked;
import org.spongepowered.configurate.objectmapping.ConfigSerializable;
import org.spongepowered.configurate.yaml.NodeStyle;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Module-scoped configuration for PacketEvents toast notifications, stored in
 * the {@code packetevents} module data directory.
 */
@NullMarked
@ConfigSerializable
public class ToastChannelConfig {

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
        try {
            Files.createDirectories(file.getParent());
            YamlConfigurationLoader loader = YamlConfigurationLoader.builder()
                    .path(file)
                    .nodeStyle(NodeStyle.BLOCK)
                    .build();
            if (!Files.exists(file)) {
                ToastChannelConfig defaults = new ToastChannelConfig();
                var node = loader.createNode();
                node.set(ToastChannelConfig.class, defaults);
                loader.save(node);
                return defaults;
            }
            var node = loader.load();
            ToastChannelConfig loaded = node.get(ToastChannelConfig.class);
            return loaded != null ? loaded : new ToastChannelConfig();
        } catch (Exception e) {
            return new ToastChannelConfig();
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
