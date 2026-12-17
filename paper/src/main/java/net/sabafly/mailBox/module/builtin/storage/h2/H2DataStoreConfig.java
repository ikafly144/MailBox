package net.sabafly.mailBox.module.builtin.storage.h2;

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
 * Module-scoped configuration for the built-in H2 datastore module
 * ({@code modules/h2-datastore/config.yml}).
 *
 * <p>Fresh v2+ installs default {@link #file} to {@code "data"} inside the
 * module data directory ({@code modules/h2-datastore/data.mv.db}). When
 * automatically migrated from a legacy v1 {@code database:} section in
 * {@code config.yml}, {@link #file} is explicitly set to {@value #LEGACY_FILE}
 * so existing {@code plugins/MailBox/data.mv.db} files continue to be used.
 */
@NullMarked
@ConfigSerializable
public class H2DataStoreConfig {

    private static final Logger LOGGER = LoggerFactory.getLogger(H2DataStoreConfig.class);
    private static final List<String> LEGACY_DATABASE_PATH = List.of("database");
    public static final String DEFAULT_FILE = "data";
    public static final String LEGACY_FILE = "../../data";

    public String file = DEFAULT_FILE;
    public JdbcPoolConfig pool = new JdbcPoolConfig();

    public Path resolveDatabasePath(Path moduleDataDirectory) {
        String configured = (file == null || file.isBlank()) ? DEFAULT_FILE : file.trim();
        Path path = Path.of(configured);
        if (path.isAbsolute()) {
            return path.normalize();
        }
        return moduleDataDirectory.resolve(path).normalize();
    }

    public static H2DataStoreConfig loadOrCreate(Path configFile) {
        return loadOrMigrate(configFile, LegacyConfigMigrator.NO_OP);
    }

    public static H2DataStoreConfig loadOrMigrate(Path configFile, LegacyConfigMigrator migrator) {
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
            Path migratedMarker = configFile.resolveSibling(".h2_migrated");
            if (Files.notExists(configFile)) {
                H2DataStoreConfig initial = new H2DataStoreConfig();
                LegacyConfigMigrator.MigrationResult result = migrator.migrateSectionWithResult(
                        LEGACY_DATABASE_PATH, legacyNode -> {
                            String type = legacyNode.node("type").getString("H2");
                            if (!"h2".equals(ConfigLoader.normalizeLegacyDatabaseType(type))) {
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
                    LOGGER.info("Migrated legacy H2 'database' settings to {} (file={})",
                            configFile.getFileName(), initial.file);
                } else {
                    boolean markerExists = !Files.notExists(migratedMarker);
                    boolean legacyExists = detectLegacyDatabaseFile(configFile);
                    if (legacyExists) {
                        initial.file = LEGACY_FILE;
                        LOGGER.info("Detected existing legacy H2 database file; configuring {} with file={}",
                                configFile.getFileName(), initial.file);
                        saveOrThrow(loader, initial);
                        if (markerExists) {
                            deleteMarkerQuietly(migratedMarker);
                        }
                    } else if (markerExists) {
                        throw new IllegalStateException(
                                "Migration marker " + migratedMarker.getFileName()
                                        + " exists without module config " + configFile.getFileName()
                                        + " or legacy database file; refusing to open default H2 database");
                    } else {
                        saveOrThrow(loader, initial);
                    }
                }
                return initial;
            }
            if (!Files.exists(configFile)) {
                throw new IllegalStateException("Cannot verify accessibility of H2 datastore config " + configFile);
            }
            var node = loader.load();
            H2DataStoreConfig loaded = node.get(H2DataStoreConfig.class);
            if (Files.exists(migratedMarker) && migrator.migrateSection(LEGACY_DATABASE_PATH, legacyNode -> {
                String type = legacyNode.node("type").getString("H2");
                return "h2".equals(ConfigLoader.normalizeLegacyDatabaseType(type));
            })) {
                deleteMarkerQuietly(migratedMarker);
            }
            if (loaded == null) {
                return new H2DataStoreConfig();
            }
            if (loaded.pool == null) {
                loaded.pool = new JdbcPoolConfig();
            }
            return loaded;
        } catch (Exception e) {
            LOGGER.error("Failed to load H2 datastore config from {}", configFile, e);
            throw new IllegalStateException("Failed to load H2 datastore config from " + configFile, e);
        }
    }

    private static void applyLegacyNode(H2DataStoreConfig target, CommentedConfigurationNode legacyNode) {
        target.file = LEGACY_FILE;
        target.pool = JdbcPoolConfig.fromLegacyNode(legacyNode.node("pool"));
    }

    private static boolean detectLegacyDatabaseFile(Path configFile) {
        Path parent = configFile.getParent();
        if (parent == null) {
            return false;
        }
        Path legacyDb = parent.resolve(LEGACY_FILE + ".mv.db").normalize();
        if (Files.exists(legacyDb)) {
            return true;
        }
        if (Files.notExists(legacyDb)) {
            return false;
        }
        throw new IllegalStateException(
                "Cannot verify accessibility of legacy H2 database file " + legacyDb
                        + "; refusing to write default H2 datastore config");
    }

    private static void saveOrThrow(YamlConfigurationLoader loader, H2DataStoreConfig config) {
        try {
            var root = loader.createNode();
            root.set(H2DataStoreConfig.class, config);
            loader.save(root);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to save H2 datastore config", e);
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
