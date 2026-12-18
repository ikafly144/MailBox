package net.sabafly.mailbox.common.storage.h2;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import net.sabafly.mailbox.common.storage.jdbc.JdbcDataStore;
import net.sabafly.mailbox.common.storage.jdbc.JdbcPoolConfig;
import net.sabafly.mailbox.common.storage.UserCodec;
import net.sabafly.mailbox.api.exception.MailException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * H2-backed {@link net.sabafly.mailbox.api.storage.DataStore} implementation.
 */
@NullMarked
public class H2DataStore extends JdbcDataStore {

    public static final String PROVIDER_ID = "h2";

    private final @Nullable Path moduleDataDirectory;
    private final @Nullable Supplier<H2DataStoreConfig> configSupplier;
    private final @Nullable String explicitJdbcUrl;
    private final @Nullable Integer explicitMaxPoolSize;
    private volatile @Nullable HikariDataSource dataSource;

    public H2DataStore(
            Path moduleDataDirectory,
            Supplier<H2DataStoreConfig> configSupplier,
            Executor ioExecutor) {
        this(moduleDataDirectory, configSupplier, ioExecutor, UserCodec.platformIndependent(), () -> new byte[0]);
    }

    public H2DataStore(
            Path moduleDataDirectory,
            Supplier<H2DataStoreConfig> configSupplier,
            Executor ioExecutor,
            UserCodec userCodec,
            Supplier<byte[]> fallbackPreviewBytesSupplier) {
        super(ioExecutor, userCodec, fallbackPreviewBytesSupplier);
        this.moduleDataDirectory = Objects.requireNonNull(moduleDataDirectory, "moduleDataDirectory");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.explicitJdbcUrl = null;
        this.explicitMaxPoolSize = null;
    }

    public H2DataStore(String explicitJdbcUrl, Executor ioExecutor) {
        this(explicitJdbcUrl, ioExecutor, 4);
    }

    public H2DataStore(String explicitJdbcUrl, Executor ioExecutor, int maxPoolSize) {
        this(explicitJdbcUrl, ioExecutor, maxPoolSize, UserCodec.platformIndependent(), () -> new byte[0]);
    }

    public H2DataStore(
            String explicitJdbcUrl,
            Executor ioExecutor,
            int maxPoolSize,
            UserCodec userCodec,
            Supplier<byte[]> fallbackPreviewBytesSupplier) {
        super(ioExecutor, userCodec, fallbackPreviewBytesSupplier);
        this.moduleDataDirectory = null;
        this.configSupplier = null;
        this.explicitJdbcUrl = Objects.requireNonNull(explicitJdbcUrl, "explicitJdbcUrl");
        this.explicitMaxPoolSize = maxPoolSize;
    }

    @Override
    public String id() {
        return PROVIDER_ID;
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
    protected void setupSync() {
        HikariConfig config = new HikariConfig();
        config.setPoolName("MailBox-H2-Pool");
        config.setDriverClassName("org.h2.Driver");

        String jdbcUrl = this.explicitJdbcUrl;
        if (jdbcUrl == null) {
            H2DataStoreConfig h2Config = Objects.requireNonNull(configSupplier).get();
            Path dbPath = h2Config.resolveDatabasePath(Objects.requireNonNull(moduleDataDirectory));
            Path parent = dbPath.getParent();
            if (parent != null) {
                try {
                    Files.createDirectories(parent);
                } catch (Exception e) {
                    throw MailException.databaseError("Failed to create H2 database directory: " + parent, e);
                }
            }
            jdbcUrl = "jdbc:h2:file:" + dbPath.toAbsolutePath() + ";mode=MySQL";
            JdbcPoolConfig pool = h2Config.pool != null ? h2Config.pool : new JdbcPoolConfig();
            applyPoolConfig(config, pool);
        } else {
            int maxPool = Math.max(1, explicitMaxPoolSize != null ? explicitMaxPoolSize : 4);
            config.setMaximumPoolSize(maxPool);
            config.setMinimumIdle(1);
            config.setConnectionTimeout(5000L);
        }
        config.setJdbcUrl(jdbcUrl);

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
