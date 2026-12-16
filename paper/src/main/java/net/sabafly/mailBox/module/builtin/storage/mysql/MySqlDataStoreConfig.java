package net.sabafly.mailBox.module.builtin.storage.mysql;

import net.sabafly.mailBox.configuration.ConfigLoader;
import net.sabafly.mailBox.configuration.LegacyConfigMigrator;
import net.sabafly.mailBox.module.builtin.storage.jdbc.JdbcPoolConfig;
import org.jspecify.annotations.NullMarked;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.objectmapping.ConfigSerializable;
import org.spongepowered.configurate.yaml.NodeStyle;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Module-scoped configuration for the built-in MySQL datastore module
 * ({@code modules/mysql-datastore/config.yml}).
 */
@NullMarked
@ConfigSerializable
public class MySqlDataStoreConfig {

    private static final Logger LOGGER = LoggerFactory.getLogger(MySqlDataStoreConfig.class);
    private static final List<String> LEGACY_DATABASE_PATH = List.of("database");

    public String host = "localhost";
    public int port = 3306;
    public String database = "mailBox";
    public String username = "root";
    public String password = "password";
    public boolean useSsl = false;
    public JdbcPoolConfig pool = new JdbcPoolConfig();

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
                            if (!"mysql".equals(ConfigLoader.normalizeLegacyDatabaseType(type))) {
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
            MySqlDataStoreConfig loaded = node.get(MySqlDataStoreConfig.class);
            if (Files.exists(migratedMarker) && migrator.migrateSection(LEGACY_DATABASE_PATH, legacyNode -> {
                String type = legacyNode.node("type").getString("H2");
                return "mysql".equals(ConfigLoader.normalizeLegacyDatabaseType(type));
            })) {
                deleteMarkerQuietly(migratedMarker);
            }
            if (loaded == null) {
                return new MySqlDataStoreConfig();
            }
            if (loaded.pool == null) {
                loaded.pool = new JdbcPoolConfig();
            }
            return loaded;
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
        target.useSsl = legacyNode.node("use-ssl").getBoolean(
                legacyNode.node("useSsl").getBoolean(target.useSsl));
        target.pool = JdbcPoolConfig.fromLegacyNode(legacyNode.node("pool"));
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
