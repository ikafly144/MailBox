package net.sabafly.mailbox.common.storage.mysql;

import net.sabafly.mailbox.common.configuration.LegacyConfigMigrator;
import net.sabafly.mailbox.common.storage.jdbc.JdbcPoolConfig;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.objectmapping.ConfigSerializable;
import org.spongepowered.configurate.yaml.NodeStyle;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Module-scoped configuration for the built-in MySQL datastore module
 * ({@code modules/mysql-datastore/config.yml}).
 */
@NullMarked
@ConfigSerializable
public class MySqlDataStoreConfig {

    private static final Logger LOGGER = LoggerFactory.getLogger(MySqlDataStoreConfig.class);
    private static final List<String> LEGACY_DATABASE_PATH = List.of("database");

    public static final String DEFAULT_SSL_MODE = "REQUIRED";
    public static final List<String> ALLOWED_SSL_MODES = List.of(
            "DISABLED",
            "PREFERRED",
            "REQUIRED",
            "VERIFY_CA",
            "VERIFY_IDENTITY"
    );
    private static final Set<String> ALLOWED_SSL_MODE_SET = Set.copyOf(ALLOWED_SSL_MODES);

    public String host = "localhost";
    public int port = 3306;
    public String database = "mailBox";
    public String username = "root";
    public String password = "password";
    public String sslMode = DEFAULT_SSL_MODE;
    public JdbcPoolConfig pool = new JdbcPoolConfig();

    public static String normalizeAndValidateSslMode(@Nullable String rawSslMode) {
        String normalized = rawSslMode == null ? "" : rawSslMode.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_SSL_MODE_SET.contains(normalized)) {
            throw new IllegalArgumentException(
                    "Invalid MySQL ssl-mode '" + rawSslMode + "'. Allowed values: "
                            + String.join(", ", ALLOWED_SSL_MODES));
        }
        return normalized;
    }

    public static MySqlDataStoreConfig loadOrCreate(Path configFile) {
        return loadOrMigrate(configFile, LegacyConfigMigrator.NO_OP);
    }

    public static MySqlDataStoreConfig loadOrMigrate(Path configFile, LegacyConfigMigrator migrator) {
        try {
            Path parent = configFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            YamlConfigurationLoader loader = YamlConfigurationLoader.builder()
                    .path(configFile)
                    .nodeStyle(NodeStyle.BLOCK)
                    .indent(2)
                    .build();
            Path migratedMarker = configFile.resolveSibling(".mysql_migrated");
            if (Files.notExists(configFile)) {
                MySqlDataStoreConfig initial = new MySqlDataStoreConfig();
                LegacyConfigMigrator.MigrationResult result = migrator.migrateSectionWithResult(
                        LEGACY_DATABASE_PATH, legacyNode -> {
                            String type = legacyNode.node("type").getString("H2");
                            if (!"mysql".equals(LegacyConfigMigrator.normalizeLegacyDatabaseType(type))) {
                                return false;
                            }
                            applyLegacyNode(initial, legacyNode);
                            saveOrThrow(loader, initial);
                            writeMarker(migratedMarker);
                            return true;
                        });
                if (result == LegacyConfigMigrator.MigrationResult.FAILED) {
                    throw new IllegalStateException(
                            "Failed to read or migrate legacy database configuration from core config.yml");
                }
                if (result == LegacyConfigMigrator.MigrationResult.MIGRATED) {
                    deleteMarkerQuietly(migratedMarker);
                    LOGGER.info("Migrated legacy MySQL 'database' settings to {}", configFile.getFileName());
                } else if (Files.notExists(migratedMarker)) {
                    saveOrThrow(loader, initial);
                }
                return initial;
            }
            if (!Files.exists(configFile)) {
                throw new IllegalStateException("Cannot verify accessibility of MySQL datastore config " + configFile);
            }
            var node = loader.load();
            String resolvedSslMode = resolveSslMode(node, DEFAULT_SSL_MODE);
            MySqlDataStoreConfig loaded = node.get(MySqlDataStoreConfig.class);
            if (Files.exists(migratedMarker) && migrator.migrateSection(LEGACY_DATABASE_PATH, legacyNode -> {
                String type = legacyNode.node("type").getString("H2");
                return "mysql".equals(LegacyConfigMigrator.normalizeLegacyDatabaseType(type));
            })) {
                deleteMarkerQuietly(migratedMarker);
            }
            if (loaded == null) {
                loaded = new MySqlDataStoreConfig();
            }
            loaded.sslMode = resolvedSslMode;
            if (loaded.pool == null) {
                loaded.pool = new JdbcPoolConfig();
            }
            return loaded;
        } catch (IllegalArgumentException e) {
            LOGGER.error("Invalid MySQL datastore config in {}: {}", configFile, e.getMessage());
            throw e;
        } catch (Exception e) {
            LOGGER.error("Failed to load MySQL datastore config from {}", configFile, e);
            throw new IllegalStateException("Failed to load MySQL datastore config from " + configFile, e);
        }
    }

    private static void applyLegacyNode(MySqlDataStoreConfig target, CommentedConfigurationNode legacyNode) {
        target.host = legacyNode.node("host").getString(target.host);
        target.port = legacyNode.node("port").getInt(target.port);
        target.database = legacyNode.node("database").getString(target.database);
        target.username = legacyNode.node("username").getString(target.username);
        target.password = legacyNode.node("password").getString(target.password);
        target.sslMode = resolveSslMode(legacyNode, target.sslMode);
        target.pool = JdbcPoolConfig.fromLegacyNode(legacyNode.node("pool"));
    }

    private static String resolveSslMode(CommentedConfigurationNode node, String fallbackSslMode) {
        CommentedConfigurationNode kebabSslMode = node.node("ssl-mode");
        if (!kebabSslMode.virtual()) {
            return normalizeAndValidateSslMode(kebabSslMode.getString());
        }
        CommentedConfigurationNode camelSslMode = node.node("sslMode");
        if (!camelSslMode.virtual()) {
            return normalizeAndValidateSslMode(camelSslMode.getString());
        }
        CommentedConfigurationNode kebabUseSsl = node.node("use-ssl");
        if (!kebabUseSsl.virtual()) {
            return migrateLegacyUseSsl(kebabUseSsl.getBoolean(false));
        }
        CommentedConfigurationNode camelUseSsl = node.node("useSsl");
        if (!camelUseSsl.virtual()) {
            return migrateLegacyUseSsl(camelUseSsl.getBoolean(false));
        }
        return normalizeAndValidateSslMode(fallbackSslMode);
    }

    private static String migrateLegacyUseSsl(boolean useSsl) {
        if (useSsl) {
            return "REQUIRED";
        }
        LOGGER.warn("Legacy MySQL 'use-ssl: false' setting mapped to 'ssl-mode: DISABLED'; "
                + "please migrate to explicit 'ssl-mode' (e.g., REQUIRED or VERIFY_IDENTITY).");
        return "DISABLED";
    }

    private static void saveOrThrow(YamlConfigurationLoader loader, MySqlDataStoreConfig config) {
        try {
            var root = loader.createNode();
            root.set(MySqlDataStoreConfig.class, config);
            loader.save(root);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to save MySQL datastore config", e);
        }
    }

    private static void writeMarker(Path marker) {
        try {
            Files.writeString(marker, "migrated");
        } catch (Exception e) {
            LOGGER.warn("Failed to write migration marker {}", marker, e);
        }
    }

    private static void deleteMarkerQuietly(Path marker) {
        try {
            Files.deleteIfExists(marker);
        } catch (Exception e) {
            LOGGER.warn("Failed to delete migration marker {}", marker, e);
        }
    }
}
