package net.sabafly.mailbox.paper.configuration;

import net.sabafly.mailbox.paper.configuration.type.Duration;
import net.sabafly.mailbox.paper.configuration.type.DurationOrDisabled;
import java.util.LinkedHashMap;
import java.util.Map;
import net.sabafly.mailbox.paper.notification.NotificationKind;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.Range;
import org.spongepowered.configurate.objectmapping.ConfigSerializable;

import java.util.Optional;

@ConfigSerializable
public class Config extends BaseConfig {

    public String locale = "en";

    public StorageConfig storage = new StorageConfig();

    @ConfigSerializable
    public static class StorageConfig extends BaseConfig {
        public String provider = "h2";
    }

    public RegistrationConfig registration = new RegistrationConfig();

    @ConfigSerializable
    public static class RegistrationConfig extends BaseConfig {
        public boolean autoRegisterOnJoin = true;
    }

    public boolean enableGameMenuShortcut = true;
    public boolean enableQuickAction = true;
    public String rightArrowItem = "arrow";
    public String leftArrowItem = "arrow";

    public MailConfig mail = new MailConfig();

    @ConfigSerializable
    public static class MailConfig extends BaseConfig {
        public static final String DEFAULT_DATE_FORMAT = "yyyy-MM-dd HH:mm:ss";

        public int zoneOffset = 0;
        public String dateFormat = DEFAULT_DATE_FORMAT;
        public int maxMailCount = 100;
        public int mailPrice = 0;
        public int attachmentPrice = 0;
        @Range(from = 1, to = 27)
        public int maxAttachmentCount = 27;
        @Range(from = 1, to = 20)
        public int inboxPageSize = 8;
        public DurationOrDisabled expirationTime = new DurationOrDisabled(Optional.of(Duration.of("7d")));

        public @Nullable java.time.Duration getExpirationDuration() {
            return expirationTime.value().map(Duration::seconds).map(java.time.Duration::ofSeconds).orElse(null);
        }
    }

    public CodConfig cod = new CodConfig();

    @ConfigSerializable
    public static class CodConfig extends BaseConfig {
        public boolean enabled = true;
        public double minPrice = 1.0;
        public double maxPrice = 0.0;
        public double sendFee = 0.0;
        @Range(from = 0, to = 100)
        public double taxRate = 0.0;
        public DurationOrDisabled expirationTime = new DurationOrDisabled(Optional.of(Duration.of("3d")));
        public DurationOrDisabled returnExpirationTime = new DurationOrDisabled(Optional.of(Duration.of("7d")));

        public @Nullable java.time.Duration getExpirationDuration() {
            return expirationTime.value().map(Duration::seconds).map(java.time.Duration::ofSeconds).orElse(null);
        }

        public @Nullable java.time.Duration getReturnExpirationDuration() {
            return returnExpirationTime.value().map(Duration::seconds).map(java.time.Duration::ofSeconds).orElse(null);
        }
    }

    public NotificationConfig notification = new NotificationConfig();

    @ConfigSerializable
    public static class NotificationConfig extends BaseConfig {
        public Map<String, ChannelConfig> channels = defaultChannels();

        private static Map<String, ChannelConfig> defaultChannels() {
            Map<String, ChannelConfig> map = new LinkedHashMap<>();
            map.put("chat", new ChannelConfig(true));
            map.put("toast", new ChannelConfig(true));
            return map;
        }

        public ChannelConfig channel(String channelId) {
            if (channels == null || channelId == null) {
                return new ChannelConfig(true);
            }
            ChannelConfig exact = channels.get(channelId);
            if (exact != null) {
                return exact;
            }
            for (Map.Entry<String, ChannelConfig> entry : channels.entrySet()) {
                if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(channelId)) {
                    return entry.getValue() != null ? entry.getValue() : new ChannelConfig(true);
                }
            }
            return new ChannelConfig(true);
        }
    }

    @ConfigSerializable
    public static class ChannelConfig extends BaseConfig {
        public boolean enabled = true;
        public boolean newMail = true;
        public boolean unreadMail = true;
        public boolean unreceivedAttachment = true;
        public boolean pendingCodMail = true;

        public ChannelConfig() {
        }

        public ChannelConfig(boolean enabled) {
            this.enabled = enabled;
        }

        public boolean isKindEnabled(NotificationKind kind) {
            return switch (kind) {
                case NEW_MAIL -> newMail;
                case UNREAD_MAIL -> unreadMail;
                case UNRECEIVED_ATTACHMENT -> unreceivedAttachment;
                case PENDING_COD_MAIL -> pendingCodMail;
            };
        }
    }

    public PlaceholderConfig placeholder = new PlaceholderConfig();

    @ConfigSerializable
    public static class PlaceholderConfig extends BaseConfig {
        @Range(from = 1, to = 3600)
        public int cacheTtlSeconds = 10;
        public String unlimitedSymbol = "∞";
    }
}
