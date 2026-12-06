package net.sabafly.mailBox.configuration;

import net.sabafly.mailBox.configuration.type.Duration;
import net.sabafly.mailBox.configuration.type.DurationOrDisabled;
import net.sabafly.mailBox.database.Database;
import net.sabafly.mailBox.database.impl.H2;
import net.sabafly.mailBox.database.impl.MySQL;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.Range;
import org.spongepowered.configurate.objectmapping.ConfigSerializable;

import java.util.Optional;

@ConfigSerializable
public class Config extends BaseConfig {

    public String locale = "en";

    public DatabaseConfig database = new DatabaseConfig();

    @ConfigSerializable
    public static class DatabaseConfig extends BaseConfig {

        public Type type = Type.H2;

        public enum Type {
            MYSQL,
            H2
        }

        public String host = "localhost";
        public int port = 3306;
        public String database = "mailBox";
        public String username = "root";
        public String password = "password";
        public boolean useSsl = false;
        public PoolConfig pool = new PoolConfig();

        @ConfigSerializable
        public static class PoolConfig extends BaseConfig {
            public int maximumPoolSize = 10;
            public int minimumIdle = 10;
            public long connectionTimeoutMs = 5000L;
            public long maxLifetimeMs = 1_800_000L;
            public long keepaliveTimeMs = 60_000L;
            public long leakDetectionThresholdMs = 0L;
        }

        public Database loadDatabase() {
            return switch (type) {
                case MYSQL -> new MySQL();
                case H2 -> new H2();
            };
        }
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
}
