package net.sabafly.mailbox.common.storage.mysql;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import net.sabafly.mailbox.common.storage.jdbc.JdbcDataStore;
import net.sabafly.mailbox.common.storage.jdbc.JdbcPoolConfig;
import net.sabafly.mailbox.common.storage.UserCodec;
import net.sabafly.mailbox.api.exception.MailException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * MySQL-backed {@link net.sabafly.mailbox.api.storage.DataStore} implementation.
 */
@NullMarked
public class MySqlDataStore extends JdbcDataStore {

    public static final String PROVIDER_ID = "mysql";
    private static final Logger LOGGER = LoggerFactory.getLogger(MySqlDataStore.class);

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
        HikariConfig config = createHikariConfig(dbConfig, pool);
        this.dataSource = new HikariDataSource(config);
        super.setupSync();
    }

    static HikariConfig createHikariConfig(MySqlDataStoreConfig dbConfig, @Nullable JdbcPoolConfig pool) {
        return createHikariConfig(dbConfig, pool, LOGGER);
    }

    static HikariConfig createHikariConfig(
            @Nullable MySqlDataStoreConfig dbConfig,
            @Nullable JdbcPoolConfig pool,
            @Nullable Logger logger) {
        if (dbConfig == null) {
            throw new IllegalArgumentException("MySQL datastore configuration must not be null");
        }
        String normalizedSslMode = MySqlDataStoreConfig.normalizeAndValidateSslMode(dbConfig.sslMode);
        if (logger != null && "DISABLED".equals(normalizedSslMode) && !isLoopbackHost(dbConfig.host)) {
            logger.warn(
                    "MySQL connection to non-loopback host '{}' has ssl-mode=DISABLED; database traffic will not be encrypted.",
                    dbConfig.host);
        }

        HikariConfig config = new HikariConfig();
        config.setPoolName("MailBox-MySQL-Pool");
        applyPoolConfig(config, pool != null ? pool : new JdbcPoolConfig());

        config.setDriverClassName("com.mysql.cj.jdbc.Driver");
        config.setJdbcUrl("jdbc:mysql://" + dbConfig.host + ":" + dbConfig.port + "/" + dbConfig.database);
        config.addDataSourceProperty("user", dbConfig.username);
        config.addDataSourceProperty("password", dbConfig.password);
        config.addDataSourceProperty("sslMode", normalizedSslMode);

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

        return config;
    }

    static boolean isLoopbackHost(@Nullable String host) {
        if (host == null) {
            return false;
        }
        String normalized = host.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return false;
        }
        if (normalized.startsWith("[") && normalized.endsWith("]") && normalized.length() > 2) {
            normalized = normalized.substring(1, normalized.length() - 1);
        }
        if ("localhost".equals(normalized) || "localhost.".equals(normalized)
                || "::1".equals(normalized) || "0:0:0:0:0:0:0:1".equals(normalized)) {
            return true;
        }
        String[] parts = normalized.split("\\.", -1);
        if (parts.length == 4) {
            try {
                int first = Integer.parseInt(parts[0]);
                int second = Integer.parseInt(parts[1]);
                int third = Integer.parseInt(parts[2]);
                int fourth = Integer.parseInt(parts[3]);
                return first == 127
                        && second >= 0 && second <= 255
                        && third >= 0 && third <= 255
                        && fourth >= 0 && fourth <= 255;
            } catch (NumberFormatException ignored) {
                return false;
            }
        }
        return false;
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
