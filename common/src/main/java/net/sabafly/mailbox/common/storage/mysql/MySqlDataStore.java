package net.sabafly.mailbox.common.storage.mysql;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import net.sabafly.mailbox.common.storage.jdbc.JdbcDataStore;
import net.sabafly.mailbox.common.storage.jdbc.JdbcPoolConfig;
import net.sabafly.mailbox.common.storage.UserCodec;
import net.sabafly.mailbox.api.exception.MailException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * MySQL-backed {@link net.sabafly.mailbox.api.storage.DataStore} implementation.
 */
@NullMarked
public class MySqlDataStore extends JdbcDataStore {

    public static final String PROVIDER_ID = "mysql";

    private final Supplier<MySqlDataStoreConfig> configSupplier;
    private volatile @Nullable HikariDataSource dataSource;

    public MySqlDataStore(Supplier<MySqlDataStoreConfig> configSupplier, Executor ioExecutor) {
        this(configSupplier, ioExecutor, UserCodec.platformIndependent(), () -> new byte[0]);
    }

    public MySqlDataStore(
            Supplier<MySqlDataStoreConfig> configSupplier,
            Executor ioExecutor,
            UserCodec userCodec,
            Supplier<byte[]> fallbackPreviewBytesSupplier) {
        super(ioExecutor, userCodec, fallbackPreviewBytesSupplier);
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
    }

    @Override
    public String id() {
        return PROVIDER_ID;
    }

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
    protected void setupSync() {
        MySqlDataStoreConfig dbConfig = configSupplier.get();
        JdbcPoolConfig pool = dbConfig.pool != null ? dbConfig.pool : new JdbcPoolConfig();

        HikariConfig config = new HikariConfig();
        config.setPoolName("MailBox-MySQL-Pool");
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
        super.setupSync();
    }

    @Override
    protected void closeSync() {
        HikariDataSource ds = this.dataSource;
        this.dataSource = null;
        if (ds != null) {
            ds.close();
        }
    }
}
