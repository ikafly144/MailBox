package net.sabafly.mailBox.configuration;

import net.sabafly.mailBox.configuration.type.DurationOrDisabledSerializer;
import net.sabafly.mailBox.configuration.type.DurationSerializer;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.util.MapFactories;
import org.spongepowered.configurate.yaml.NodeStyle;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

@NullMarked
public class ConfigLoader implements LegacyConfigMigrator {

    private static final Logger logger = LoggerFactory.getLogger(ConfigLoader.class);

    private final Object configFileLock = new Object();
    private volatile Config config;
    private final Path dataDir;
    private final LocaleManager localeManager;

    public ConfigLoader(Path dataDir) {
        this.config = new Config();
        this.dataDir = dataDir;
        this.localeManager = new LocaleManager(dataDir);
    }

    public Config config() {
        return this.config;
    }

    public LocaleManager localeManager() {
        return this.localeManager;
    }

    private YamlConfigurationLoader createLoader() {
        return YamlConfigurationLoader.builder()
                .path(this.dataDir.resolve("config.yml"))
                .nodeStyle(NodeStyle.BLOCK)
                .indent(2)
                .defaultOptions(options -> options
                        .shouldCopyDefaults(true)
                        .mapFactory(MapFactories.insertionOrdered())
                        .serializers(builder -> builder
                                .register(DurationSerializer.SERIALIZER)
                                .register(DurationOrDisabledSerializer.SERIALIZER)
                                .build()))
                .build();
    }

    public void reload() {
        synchronized (configFileLock) {
            YamlConfigurationLoader loader = createLoader();
            Path configPath = this.dataDir.resolve("config.yml");
            try {
                if (!Files.notExists(configPath)) {
                    CommentedConfigurationNode root = loader.load();
                    boolean dirty = false;

                    // Legacy migration: remove deprecated messages block from config.yml
                    if (!root.node("messages").virtual()) {
                        logger.warn("The 'messages' block in config.yml is deprecated.");

                        final var messages = root.node("messages").get(Messages.class);

                        if (messages != null) {
                            this.localeManager.saveLocale(messages, Locale.CUSTOM);
                            logger.warn(
                                    "The 'messages' block in config.yml has been migrated to locales/custom.yml. Please remove the 'messages' block from config.yml.");
                        }

                        root.removeChild("messages");
                        root.node("locale").set(Locale.CUSTOM);
                        dirty = true;
                    }

                    // Legacy migration: convert database.type to storage.provider (keeping database for storage modules to claim)
                    if (migrateLegacyStorageProvider(root)) {
                        dirty = true;
                    }

                    // Legacy migration: convert notification.mode / notification.toast.* flags to notification.channels
                    if (migrateLegacyNotificationChannels(root)) {
                        dirty = true;
                    }

                    this.config = root.get(Config.class, new Config());
                    if (dirty) {
                        try {
                            saveConfigNode(loader, root);
                        } catch (Exception e) {
                            logger.error("Failed to save migrated config.yml", e);
                        }
                    }
                } else {
                    this.config = new Config();
                    try {
                        saveConfigNode(loader, loader.createNode().set(Config.class, this.config));
                    } catch (Exception e) {
                        logger.error("Failed to save default config.yml", e);
                    }
                }
                Locale locale = Locale.fromString(this.config.locale);
                localeManager.loadLocale(locale);
            } catch (Exception e) {
                logger.error("Failed to load config", e);
            }
        }
    }

    /**
     * Migrates legacy {@code notification.mode} and {@code notification.toast}
     * toggle flags into {@code notification.channels} when {@code channels} is
     * absent. Preserves {@code notification.toast} so the PacketEvents module
     * can subsequently claim toast display settings via
     * {@link #migrateSection(List, Predicate)}.
     */
    /**
     * Migrates legacy {@code database.type} into {@code storage.provider} when
     * {@code storage} is absent. Preserves {@code database} so the matching
     * datastore module can claim and migrate connection settings via
     * {@link #migrateSection(List, Predicate)}.
     */
    /**
     * Normalizes a legacy {@code database.type} value using Configurate enum
     * matching rules (case-insensitive, trimming whitespace, ignoring {@code _}
     * and {@code -}). Blank or missing values default to {@code "h2"}.
     */
    public static String normalizeLegacyDatabaseType(@Nullable String rawType) {
        if (rawType == null || rawType.isBlank()) {
            return "h2";
        }
        String trimmed = rawType.trim().toLowerCase(java.util.Locale.ROOT);
        String stripped = trimmed.replace("_", "").replace("-", "");
        return switch (stripped) {
            case "h2" -> "h2";
            case "mysql" -> "mysql";
            default -> trimmed;
        };
    }

    private static boolean migrateLegacyStorageProvider(CommentedConfigurationNode root) throws Exception {
        CommentedConfigurationNode databaseNode = root.node("database");
        if (databaseNode.virtual() || !root.node("storage").virtual()) {
            return false;
        }
        String rawType = databaseNode.node("type").getString("H2");
        String provider = normalizeLegacyDatabaseType(rawType);
        root.node("storage", "provider").set(provider);
        logger.info("Migrated legacy 'database.type' to 'storage.provider: {}'.", provider);
        return true;
    }

    private static boolean migrateLegacyNotificationChannels(CommentedConfigurationNode root) throws Exception {
        CommentedConfigurationNode notificationNode = root.node("notification");
        if (notificationNode.virtual() || !notificationNode.node("channels").virtual()) {
            return false;
        }
        CommentedConfigurationNode modeNode = notificationNode.node("mode");
        CommentedConfigurationNode toastNode = notificationNode.node("toast");
        if (modeNode.virtual() && toastNode.virtual()) {
            return false;
        }

        String mode = modeNode.getString("BOTH");
        boolean chatEnabled = !"TOAST".equalsIgnoreCase(mode);
        boolean toastEnabled = !"CHAT".equalsIgnoreCase(mode)
                && toastNode.node("enabled").getBoolean(true);

        Config.ChannelConfig chatCfg = new Config.ChannelConfig(chatEnabled);
        Config.ChannelConfig toastCfg = new Config.ChannelConfig(toastEnabled);
        if (!toastNode.virtual()) {
            if (!toastNode.node("new-mail", "enabled").virtual()) {
                toastCfg.newMail = toastNode.node("new-mail", "enabled").getBoolean(true);
            }
            if (!toastNode.node("unread-mail", "enabled").virtual()) {
                toastCfg.unreadMail = toastNode.node("unread-mail", "enabled").getBoolean(true);
            }
            if (!toastNode.node("unreceived-attachment", "enabled").virtual()) {
                toastCfg.unreceivedAttachment = toastNode.node("unreceived-attachment", "enabled").getBoolean(true);
            }
            if (!toastNode.node("pending-cod-mail", "enabled").virtual()) {
                toastCfg.pendingCodMail = toastNode.node("pending-cod-mail", "enabled").getBoolean(true);
            }
        }

        notificationNode.node("channels", "chat").set(Config.ChannelConfig.class, chatCfg);
        notificationNode.node("channels", "toast").set(Config.ChannelConfig.class, toastCfg);
        if (!modeNode.virtual()) {
            notificationNode.removeChild("mode");
        }
        logger.info("Migrated legacy notification settings to 'notification.channels'.");
        return true;
    }

    @Override
    public boolean migrateSection(List<String> path, Predicate<CommentedConfigurationNode> migrator) {
        return migrateSectionWithResult(path, migrator) == MigrationResult.MIGRATED;
    }

    @Override
    public MigrationResult migrateSectionWithResult(
            List<String> path, Predicate<CommentedConfigurationNode> migrator) {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(migrator, "migrator");
        if (path.isEmpty()) {
            throw new IllegalArgumentException("Migration path must not be empty");
        }
        synchronized (configFileLock) {
            Path configPath = this.dataDir.resolve("config.yml");
            if (Files.notExists(configPath)) {
                return MigrationResult.NOT_FOUND;
            }
            if (!Files.exists(configPath)) {
                logger.error("Cannot verify accessibility of config file {} while migrating {}",
                        configPath, String.join(".", path));
                return MigrationResult.FAILED;
            }
            YamlConfigurationLoader loader = createLoader();
            try {
                CommentedConfigurationNode root = loader.load();
                Object[] pathArr = path.toArray();
                CommentedConfigurationNode target = root.node(pathArr);
                if (target.virtual()) {
                    return MigrationResult.NOT_FOUND;
                }
                // Ensure core storage.provider and notification.channels migrations are committed before
                // any module claims and removes a legacy section (e.g. database or notification.toast).
                boolean coreMigrated = migrateLegacyStorageProvider(root)
                        | migrateLegacyNotificationChannels(root);
                if (!migrator.test(target)) {
                    if (coreMigrated) {
                        Config converted = root.get(Config.class, this.config);
                        saveConfigNode(loader, root);
                        this.config = converted;
                    }
                    return MigrationResult.NOT_FOUND;
                }
                if (path.size() == 1) {
                    root.removeChild(path.getFirst());
                } else {
                    Object[] parentPath = path.subList(0, path.size() - 1).toArray();
                    root.node(parentPath).removeChild(path.getLast());
                }
                Config converted = root.get(Config.class, this.config);
                saveConfigNode(loader, root);
                if (coreMigrated) {
                    this.config = converted;
                }
                return MigrationResult.MIGRATED;
            } catch (Exception e) {
                logger.error("Failed to migrate legacy config section {}", String.join(".", path), e);
                return MigrationResult.FAILED;
            }
        }
    }

    void saveConfigNode(YamlConfigurationLoader loader, CommentedConfigurationNode node) throws Exception {
        loader.save(node);
    }
}
