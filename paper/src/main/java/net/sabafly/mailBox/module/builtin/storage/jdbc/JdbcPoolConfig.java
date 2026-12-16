package net.sabafly.mailBox.module.builtin.storage.jdbc;

import com.zaxxer.hikari.HikariConfig;
import org.jspecify.annotations.NullMarked;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.objectmapping.ConfigSerializable;

/**
 * HikariCP connection pool configuration shared by JDBC datastore modules.
 */
@NullMarked
@ConfigSerializable
public class JdbcPoolConfig {

    public int maximumPoolSize = 10;
    public int minimumIdle = 10;
    public long connectionTimeoutMs = 5000L;
    public long maxLifetimeMs = 1_800_000L;
    public long keepaliveTimeMs = 60_000L;
    public long leakDetectionThresholdMs = 0L;

    public void applyTo(HikariConfig config) {
        int maxPool = Math.max(1, maximumPoolSize);
        int minIdle = Math.max(0, Math.min(minimumIdle, maxPool));
        config.setMaximumPoolSize(maxPool);
        config.setMinimumIdle(minIdle);
        config.setConnectionTimeout(Math.max(250L, connectionTimeoutMs));
        if (maxLifetimeMs > 0L) {
            config.setMaxLifetime(Math.max(30_000L, maxLifetimeMs));
        }
        if (keepaliveTimeMs > 0L) {
            config.setKeepaliveTime(keepaliveTimeMs);
        }
        if (leakDetectionThresholdMs > 0L) {
            config.setLeakDetectionThreshold(leakDetectionThresholdMs);
        }
    }

    public static JdbcPoolConfig fromLegacyNode(CommentedConfigurationNode poolNode) {
        JdbcPoolConfig pool = new JdbcPoolConfig();
        if (poolNode.virtual()) {
            return pool;
        }
        pool.maximumPoolSize = poolNode.node("maximum-pool-size").getInt(
                poolNode.node("maximumPoolSize").getInt(pool.maximumPoolSize));
        pool.minimumIdle = poolNode.node("minimum-idle").getInt(
                poolNode.node("minimumIdle").getInt(pool.minimumIdle));
        pool.connectionTimeoutMs = poolNode.node("connection-timeout-ms").getLong(
                poolNode.node("connectionTimeoutMs").getLong(pool.connectionTimeoutMs));
        pool.maxLifetimeMs = poolNode.node("max-lifetime-ms").getLong(
                poolNode.node("maxLifetimeMs").getLong(pool.maxLifetimeMs));
        pool.keepaliveTimeMs = poolNode.node("keepalive-time-ms").getLong(
                poolNode.node("keepaliveTimeMs").getLong(pool.keepaliveTimeMs));
        pool.leakDetectionThresholdMs = poolNode.node("leak-detection-threshold-ms").getLong(
                poolNode.node("leakDetectionThresholdMs").getLong(pool.leakDetectionThresholdMs));
        return pool;
    }
}
