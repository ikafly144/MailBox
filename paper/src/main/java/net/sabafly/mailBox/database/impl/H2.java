package net.sabafly.mailBox.database.impl;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import net.sabafly.mailBox.MailBox;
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
    private @Nullable HikariDataSource dataSource;

    public H2() {
        super(ItemCodec.BUKKIT);
        this.explicitJdbcUrl = null;
    }

    public H2(String jdbcUrl, ItemCodec itemCodec) {
        super(itemCodec);
        this.explicitJdbcUrl = Objects.requireNonNull(jdbcUrl, "jdbcUrl");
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
        String jdbcUrl = this.explicitJdbcUrl;
        if (jdbcUrl == null) {
            // noinspection ResultOfMethodCallIgnored
            MailBox.getInstance().getDataFolder().mkdirs();
            jdbcUrl = "jdbc:h2:./" + MailBox.getInstance().getDataFolder() + "/data;mode=MySQL";
        }

        HikariConfig config = new HikariConfig();
        config.setPoolName("MailBox-H2-Pool");
        config.setMaximumPoolSize(4);
        config.setMinimumIdle(1);
        config.setDriverClassName("org.h2.Driver");
        config.setJdbcUrl(jdbcUrl);

        this.dataSource = new HikariDataSource(config);
        super.setup();
    }

    @Override
    public void close() {
        HikariDataSource ds = this.dataSource;
        if (ds != null) {
            ds.close();
            this.dataSource = null;
        }
    }
}
