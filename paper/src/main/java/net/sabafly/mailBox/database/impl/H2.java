package net.sabafly.mailBox.database.impl;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import net.sabafly.mailBox.MailBox;
import net.sabafly.mailBox.configuration.Config;
import net.sabafly.mailBox.database.ItemCodec;
import net.sabafly.mailbox.api.exception.MailException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;

@NullMarked
public class H2 extends Base {

    private final @Nullable String explicitJdbcUrl;
    private final @Nullable Integer explicitMaxPoolSize;
    private volatile @Nullable HikariDataSource dataSource;

    public H2() {
        super(ItemCodec.BUKKIT);
        this.explicitJdbcUrl = null;
        this.explicitMaxPoolSize = null;
    }

    public H2(String jdbcUrl, ItemCodec itemCodec) {
        this(jdbcUrl, itemCodec, 4);
    }

    public H2(String jdbcUrl, ItemCodec itemCodec, int maxPoolSize) {
        super(itemCodec);
        this.explicitJdbcUrl = Objects.requireNonNull(jdbcUrl, "jdbcUrl");
        this.explicitMaxPoolSize = maxPoolSize;
    }

    @Override
    public Connection getConnection() {
        HikariDataSource ds = this.dataSource;
        if (ds == null) {
            throw new IllegalStateException("H2 datasource is not initialized");
        }
        try {
            return ds.getConnection();
        } catch (SQLException e) {
            throw MailException.databaseError("Failed to obtain H2 connection", e);
        }
    }

    @Override
    public void setup() {
        HikariConfig config = new HikariConfig();
        config.setPoolName("MailBox-H2-Pool");
        config.setDriverClassName("org.h2.Driver");

        String jdbcUrl = this.explicitJdbcUrl;
        if (jdbcUrl == null) {
            // noinspection ResultOfMethodCallIgnored
            MailBox.getInstance().getDataFolder().mkdirs();
            jdbcUrl = "jdbc:h2:./" + MailBox.getInstance().getDataFolder() + "/data;mode=MySQL";
            Config.DatabaseConfig.PoolConfig pool = MailBox.tryConfig()
                    .map(c -> c.database.pool)
                    .orElseGet(Config.DatabaseConfig.PoolConfig::new);
            applyPoolConfig(config, pool);
        } else {
            int maxPool = Math.max(1, explicitMaxPoolSize != null ? explicitMaxPoolSize : 4);
            config.setMaximumPoolSize(maxPool);
            config.setMinimumIdle(1);
            config.setConnectionTimeout(5000L);
        }
        config.setJdbcUrl(jdbcUrl);

        this.dataSource = new HikariDataSource(config);
        super.setup();
    }

    @Override
    public void close() {
        HikariDataSource ds = this.dataSource;
        this.dataSource = null;
        if (ds != null) {
            ds.close();
        }
    }
}
