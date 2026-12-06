package net.sabafly.mailBox.database.impl;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import net.sabafly.mailBox.MailBox;
import net.sabafly.mailBox.configuration.Config;
import net.sabafly.mailBox.database.Database;
import net.sabafly.mailbox.api.exception.MailException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.sql.Connection;
import java.sql.SQLException;

@NullMarked
public class MySQL extends Base implements Database {

    private volatile @Nullable HikariDataSource dataSource;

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
        Config.DatabaseConfig dbConfig = MailBox.config().database;
        Config.DatabaseConfig.PoolConfig pool = dbConfig.pool != null
                ? dbConfig.pool
                : new Config.DatabaseConfig.PoolConfig();

        HikariConfig config = new HikariConfig();
        config.setPoolName("MailBox-Pool");
        applyPoolConfig(config, pool);

        config.setDriverClassName("com.mysql.cj.jdbc.Driver");
        config.setJdbcUrl("jdbc:mysql://" + dbConfig.host + ":" + dbConfig.port + "/" + dbConfig.database);
        config.addDataSourceProperty("user", dbConfig.username);
        config.addDataSourceProperty("password", dbConfig.password);
        config.addDataSourceProperty("useSSL", String.valueOf(dbConfig.useSsl));

        // HikariCP recommended MySQL Connector/J optimizations
        config.addDataSourceProperty("cachePrepStmts", "true");
        config.addDataSourceProperty("prepStmtCacheSize", "250");
        config.addDataSourceProperty("prepStmtCacheSqlLimit", "2048");
        config.addDataSourceProperty("useServerPrepStmts", "true");
        config.addDataSourceProperty("useLocalSessionState", "true");
        config.addDataSourceProperty("rewriteBatchedStatements", "true");
        config.addDataSourceProperty("cacheResultSetMetadata", "true");
        config.addDataSourceProperty("cacheServerConfiguration", "true");
        config.addDataSourceProperty("elideSetAutoCommits", "true");
        config.addDataSourceProperty("maintainTimeStats", "false");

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
