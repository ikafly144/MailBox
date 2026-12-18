package net.sabafly.mailbox.common.configuration;

import net.sabafly.mailbox.common.configuration.type.DurationOrDisabledSerializer;
import net.sabafly.mailbox.common.configuration.type.DurationSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.ConfigurateException;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.util.MapFactories;
import org.spongepowered.configurate.yaml.NodeStyle;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

/**
 * i18n locale manager.
 * Loads locale overrides from plugins/MailBox/locales/{locale}.yml
 * and applies them to a Messages instance.
 *
 * Built-in locales: en (default), zh_CN, ja_JP
 */
public class LocaleManager {

    private static final Logger logger = LoggerFactory.getLogger(LocaleManager.class);

    private final Path dataDir;
    private Locale currentLocale = Locale.EN;
    private Messages messages = new Messages();

    public LocaleManager(Path dataDir) {
        this.dataDir = dataDir;
    }

    public Locale currentLocale() {
        return currentLocale;
    }

    /**
     * @return the current Messages instance with locale overrides applied
     */
    public Messages messages() {
        return messages;
    }

    /**
     * Load locale file and apply overrides to Messages.
     *
     * @param locale the locale to load
     */
    public void loadLocale(Locale locale) throws ConfigurateException {
        ensureLocaleFilesExist();
        Path localeFile = dataDir.resolve("locales").resolve(locale.fileName() + ".yml");

        YamlConfigurationLoader loader = createLoader(localeFile);
        CommentedConfigurationNode userNode = loader.load();

        Optional<CommentedConfigurationNode> bundledNode = loadBundledLocaleNode(locale);
        if (bundledNode.isPresent() && mergeMissing(userNode, bundledNode.get())) {
            try {
                loader.save(userNode);
            } catch (ConfigurateException e) {
                logger.warn("Failed to save supplemented locale keys to {}", localeFile, e);
            }
        }

        this.currentLocale = locale;
        this.messages = userNode.get(Messages.class, new Messages());
        logger.info("Loaded locale: {}", currentLocale.fileName());
    }

    /**
     * Save the given Messages instance to the specified locale file.
     *
     * @param messages the Messages instance to save
     * @param locale   the locale to save the messages for
     */
    public void saveLocale(Messages messages, Locale locale) {
        ensureLocaleFilesExist();
        Path localeFile = dataDir.resolve("locales").resolve(locale.fileName() + ".yml");

        YamlConfigurationLoader loader = createLoader(localeFile);
        try {
            loader.save(loader.createNode().set(Messages.class, messages));
            logger.info("Saved locale: {}", locale.fileName());
        } catch (ConfigurateException e) {
            logger.error("Failed to save locale: {}", locale.fileName(), e);
        }
    }

    private YamlConfigurationLoader createLoader(Path localeFile) {
        return configureLoader(YamlConfigurationLoader.builder().path(localeFile)).build();
    }

    private static YamlConfigurationLoader.Builder configureLoader(YamlConfigurationLoader.Builder builder) {
        return builder
                .nodeStyle(NodeStyle.BLOCK)
                .indent(2)
                .defaultOptions(options -> options
                        .shouldCopyDefaults(true)
                        .mapFactory(MapFactories.insertionOrdered())
                        .serializers(s -> s
                                .register(DurationSerializer.SERIALIZER)
                                .register(DurationOrDisabledSerializer.SERIALIZER)
                                .build()));
    }

    private Optional<CommentedConfigurationNode> loadBundledLocaleNode(Locale locale) {
        if (locale == Locale.CUSTOM) {
            return Optional.empty();
        }
        String resource = "/locales/" + locale.fileName() + ".yml";
        URL resourceUrl = getClass().getResource(resource);
        if (resourceUrl == null) {
            logger.warn("Bundled locale resource not found: {}", resource);
            return Optional.empty();
        }
        YamlConfigurationLoader bundledLoader = configureLoader(
                YamlConfigurationLoader.builder()
                        .source(() -> new BufferedReader(
                                new InputStreamReader(resourceUrl.openStream(), StandardCharsets.UTF_8))))
                .build();
        try {
            return Optional.of(bundledLoader.load());
        } catch (ConfigurateException e) {
            logger.error("Failed to load bundled locale resource: {}", resource, e);
            return Optional.empty();
        }
    }

    private static boolean mergeMissing(ConfigurationNode target, ConfigurationNode source)
            throws ConfigurateException {
        if (source.virtual()) {
            return false;
        }
        if (source.isMap()) {
            boolean changed = false;
            for (Map.Entry<Object, ? extends ConfigurationNode> entry : source.childrenMap().entrySet()) {
                if (mergeMissing(target.node(entry.getKey()), entry.getValue())) {
                    changed = true;
                }
            }
            return changed;
        }
        if (target.virtual()) {
            target.set(source.raw());
            return true;
        }
        return false;
    }

    /**
     * Ensure the locales directory and built-in locale files exist.
     */
    private void ensureLocaleFilesExist() {
        Path localesDir = dataDir.resolve("locales");
        try {
            Files.createDirectories(localesDir);
        } catch (IOException e) {
            logger.error("Failed to create locales directory", e);
            return;
        }

        for (Locale locale : Locale.values()) {
            if (locale == Locale.CUSTOM) {
                continue; // skip custom locale
            }
            copyResourceIfMissing("/locales/" + locale.fileName() + ".yml",
                    localesDir.resolve(locale.fileName() + ".yml"));
        }
    }

    private void copyResourceIfMissing(String resource, Path target) {
        if (Files.exists(target))
            return;
        try (InputStream in = getClass().getResourceAsStream(resource)) {
            if (in == null) {
                logger.warn("Bundled locale resource not found: {}", resource);
                return;
            }
            Files.copy(in, target);
        } catch (IOException e) {
            logger.error("Failed to copy locale resource: {}", resource, e);
        }
    }
}
