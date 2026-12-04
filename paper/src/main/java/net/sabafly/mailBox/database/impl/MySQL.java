package net.sabafly.mailBox.database.impl;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import net.sabafly.mailBox.MailBox;
import net.sabafly.mailBox.database.Database;
import net.sabafly.mailbox.api.exception.MailException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.sql.Connection;
import java.sql.SQLException;

@NullMarked
public class MySQL extends Base implements Database {

    private final HikariConfig config = new HikariConfig();
    private @Nullable HikariDataSource dataSource;

    @Override
    public Connection getConnection() {
        HikariDataSource ds = this.dataSource;
        if (ds == null) {
            throw new IllegalStateException("MySQL datasource is not initialized");
        }
        try {
            return ds.getConnection();
        } catch (SQLException e) {
            throw MailException.databaseError("Failed to obtain MySQL connection", e);
        }
    }

    @Override
    public void setup() {
        config.setPoolName("MailBox-Pool");

        config.setMaximumPoolSize(10);
        config.setMinimumIdle(5);
        config.setMaxLifetime(1800000);
        config.setKeepaliveTime(60000);
        config.setConnectionTimeout(5000);

        config.setDriverClassName("com.mysql.cj.jdbc.Driver");
        config.setJdbcUrl("jdbc:mysql://" + MailBox.config().database.host + ":" + MailBox.config().database.port + "/"
                + MailBox.config().database.database + "?useSSL=false");
        config.addDataSourceProperty("user", MailBox.config().database.username);
        config.addDataSourceProperty("password", MailBox.config().database.password);

        dataSource = new HikariDataSource(config);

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
