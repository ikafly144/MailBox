package net.sabafly.mailBox;

import com.google.gson.Gson;
import com.vdurmont.semver4j.Semver;
import io.papermc.paper.ServerBuildInfo;
import net.sabafly.mailBox.commands.MailCommands;
import net.sabafly.mailBox.configuration.Config;
import net.sabafly.mailBox.configuration.ConfigLoader;
import net.sabafly.mailBox.configuration.Messages;
import net.sabafly.mailBox.database.Database;
import net.sabafly.mailBox.listener.PlayerListener;
import net.sabafly.mailBox.mail.SystemMailUser;
import net.sabafly.mailBox.module.ModuleManagerImpl;
import net.sabafly.mailBox.module.builtin.attachments.BuiltinAttachmentsModule;
import net.sabafly.mailBox.module.builtin.packetevents.PacketEventsModule;
import net.sabafly.mailBox.module.builtin.placeholderapi.PlaceholderApiModule;
import net.sabafly.mailBox.module.builtin.vault.VaultModule;
import net.sabafly.mailBox.module.extension.ModuleExtensions;
import net.sabafly.mailBox.notification.ChatNotificationChannel;
import net.sabafly.mailBox.notification.NotificationService;
import net.sabafly.mailBox.schedule.ScheduleManager;
import net.sabafly.mailBox.service.AsyncExecutor;
import net.sabafly.mailBox.service.EventBusImpl;
import net.sabafly.mailBox.service.MailBoxApiImpl;
import net.sabafly.mailBox.service.MailServiceImpl;
import net.sabafly.mailBox.service.PlayerMailStatsCache;
import net.sabafly.mailBox.service.TemplateServiceImpl;
import net.sabafly.mailBox.service.UserServiceImpl;
import net.sabafly.mailBox.ui.core.UiManager;
import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.MailBoxProvider;
import net.sabafly.mailbox.api.model.SystemUser;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

@NullMarked
public final class MailBox extends JavaPlugin {

    private static final Logger FALLBACK_LOGGER = LoggerFactory.getLogger(MailBox.class);

    private static @Nullable MailBox instance;
    private static @Nullable Logger logger;

    private final ConfigLoader config;
    private final ModuleExtensions extensions = new ModuleExtensions();
    private @Nullable Database database;
    private @Nullable AsyncExecutor asyncExecutor;
    private @Nullable UiManager uiManager;
    private @Nullable MailBoxAPI api;
    private @Nullable ModuleManagerImpl moduleManager;
    private @Nullable ScheduleManager scheduleManager;
    private @Nullable PlayerMailStatsCache statsCache;
    private @Nullable NotificationService notificationService;

    public MailBox(ConfigLoader config) {
        this.config = Objects.requireNonNull(config, "config");
    }

    public static Logger logger() {
        return logger != null ? logger : FALLBACK_LOGGER;
    }

    @Override
    public void onLoad() {
        instance = this;
        logger = getSLF4JLogger();
    }

    @Override
    public void onEnable() {
        instance = this;
        logger = getSLF4JLogger();

        this.asyncExecutor = new AsyncExecutor("MailBox-Worker", 4);
        this.database = config.config().database.loadDatabase();
        this.database.setup();

        this.statsCache = new PlayerMailStatsCache(this.database, this.asyncExecutor, MailBox::config);
        this.extensions.registerNotificationChannel(new ChatNotificationChannel(MailBox::messages));
        this.notificationService = new NotificationService(
                MailBox::config,
                MailBox::messages,
                this.extensions::notificationChannels,
                NotificationService.PreferenceStore.database(this.database, this.asyncExecutor));

        var eventBus = new EventBusImpl();
        var userService = new UserServiceImpl(this.database, this.asyncExecutor);
        var mailService = new MailServiceImpl(
                this.database,
                this.asyncExecutor,
                MailBox::config,
                this.extensions::hasAvailableEconomy,
                eventBus,
                this.statsCache::invalidateAndRefresh);
        var templateService = new TemplateServiceImpl(
                this.database,
                this.asyncExecutor,
                mailService,
                MailBox::config,
                this.extensions::hasAvailableEconomy,
                this.statsCache::invalidateAndRefresh);
        this.uiManager = new UiManager(this, userService, mailService, templateService);
        this.uiManager.register();

        this.moduleManager = new ModuleManagerImpl(
                getDataPath().resolve("modules"),
                getDataPath().resolve("modules.yml"),
                "paper",
                () -> Objects.requireNonNull(this.api, "MailBoxAPI is not initialized"),
                eventBus,
                getClass().getClassLoader());
        registerBuiltinModules(this.moduleManager);

        this.api = new MailBoxApiImpl(
                userService, mailService, templateService, this.uiManager, eventBus, this.moduleManager);
        MailBoxProvider.register(this.api);
        getServer().getServicesManager().register(MailBoxAPI.class, this.api, this, ServicePriority.Normal);

        this.scheduleManager = new ScheduleManager(
                this, mailService, this.notificationService, this.statsCache::invalidateAndRefresh);
        this.scheduleManager.start();

        new PlayerListener(this.scheduleManager, this.statsCache, templateService).register(this);
        new MailCommands(this, mailService).registerCommands();

        if (!currentVersion().isStable()) {
            logger().warn("===============================");
            logger().warn(" You are running a development version ");
            logger().warn(" May contain bugs and unstable features ");
            logger().warn(" Current version: {}", getPluginMeta().getVersion());
            logger().warn(" Please report any issues you find ");
            logger().warn("===============================");
        }

        this.moduleManager.loadAndEnableAll();
        Bukkit.getAsyncScheduler().runAtFixedRate(this, _ -> updateCheck(), 1, 6L * 60 * 60, TimeUnit.SECONDS);
    }

    private void registerBuiltinModules(ModuleManagerImpl manager) {
        String pluginVersion = getPluginMeta().getVersion();
        List<String> pluginAuthors = getPluginMeta().getAuthors();
        manager.registerBuiltin(
                BuiltinAttachmentsModule.descriptor(pluginVersion, pluginAuthors),
                new BuiltinAttachmentsModule(this.extensions));
        manager.registerBuiltin(
                VaultModule.descriptor(pluginVersion, pluginAuthors),
                new VaultModule(this, this.extensions));
        manager.registerBuiltin(
                PlaceholderApiModule.descriptor(pluginVersion, pluginAuthors),
                new PlaceholderApiModule(this, Objects.requireNonNull(this.statsCache), this.extensions));
        manager.registerBuiltin(
                PacketEventsModule.descriptor(pluginVersion, pluginAuthors),
                new PacketEventsModule(this, this.extensions, this.config));
    }

    @Override
    public void onDisable() {
        if (scheduleManager != null) {
            scheduleManager.stop();
        }
        if (moduleManager != null) {
            moduleManager.shutdown();
            moduleManager = null;
        }
        if (statsCache != null) {
            statsCache.clear();
        }
        if (this.api != null) {
            MailBoxProvider.unregister(this.api);
            this.api = null;
        }
        if (getServer() != null) {
            getServer().getServicesManager().unregisterAll(this);
        }
        if (asyncExecutor != null) {
            asyncExecutor.shutdown();
        }
        if (database != null) {
            database.close();
        }
        instance = null;
    }

    public static MailBox getInstance() {
        if (instance != null) {
            return instance;
        }
        return getPlugin(MailBox.class);
    }

    public SystemUser getSystemUser() {
        SystemUser existing = database().getUser(SystemMailUser.SYSTEM_UUID);
        return existing != null ? existing : database().getOrCreateUser(SystemMailUser.SYSTEM_USER);
    }

    public static Optional<Config> tryConfig() {
        MailBox plugin = instance;
        return plugin == null ? Optional.empty() : Optional.of(plugin.config.config());
    }

    public static Optional<Messages> tryMessages() {
        MailBox plugin = instance;
        return plugin == null ? Optional.empty() : Optional.of(plugin.config.localeManager().messages());
    }

    public static Optional<ModuleExtensions> tryExtensions() {
        MailBox plugin = instance;
        return plugin == null ? Optional.empty() : Optional.of(plugin.extensions);
    }

    public static ModuleExtensions extensions() {
        return getInstance().extensions;
    }

    public static Config config() {
        return getInstance().config.config();
    }

    public static Messages messages() {
        return getInstance().config.localeManager().messages();
    }

    public static Database database() {
        return Objects.requireNonNull(getInstance().database, "database is not initialized");
    }

    public static MailBoxAPI api() {
        return Objects.requireNonNull(getInstance().api, "MailBoxAPI is not initialized");
    }

    public static NotificationService notificationService() {
        return Objects.requireNonNull(getInstance().notificationService, "NotificationService is not initialized");
    }

    public static UiManager uiManager() {
        return Objects.requireNonNull(getInstance().uiManager, "UiManager is not initialized");
    }

    public static AsyncExecutor executor() {
        return Objects.requireNonNull(getInstance().asyncExecutor, "AsyncExecutor is not initialized");
    }

    public static void reload() {
        MailBox plugin = getInstance();
        plugin.config.reload();
        if (plugin.statsCache != null) {
            plugin.statsCache.clear();
            if (Bukkit.getServer() != null) {
                for (Player online : Bukkit.getOnlinePlayers()) {
                    plugin.statsCache.warmUp(online.getUniqueId());
                }
            }
        }
        if (plugin.moduleManager != null) {
            plugin.moduleManager.reloadAll();
        }
    }

    private void updateCheck() {
        getSLF4JLogger().info("Checking for updates");
        try (var client = HttpClient.newHttpClient()) {
            var param = URLEncoder.encode(
                    "loaders=[\"paper\"]&game_versions=[\"" + ServerBuildInfo.buildInfo().minecraftVersionId() + "\"]",
                    StandardCharsets.UTF_8);
            var uri = URI.create("https://api.modrinth.com/v2/project/S5JhwTNt/version?" + param);
            var request = HttpRequest.newBuilder()
                    .uri(uri)
                    .timeout(Duration.ofSeconds(10))
                    .build();
            client.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                    .thenApplyAsync(HttpResponse::body).thenAcceptAsync(buf -> {
                        var raw = new Gson().fromJson(buf, Object.class);
                        if (raw instanceof java.util.List<?> list && !list.isEmpty()
                                && list.getFirst() instanceof java.util.Map<?, ?> map) {
                            var versionString = (String) map.get("version_number");
                            if (versionString == null) {
                                return;
                            }
                            final Semver version = new Semver(versionString);
                            if (currentVersion().isLowerThan(version)) {
                                if (version.isStable()) {
                                    getSLF4JLogger().info("A new version is available");
                                    getSLF4JLogger().info("Latest version: {}", versionString);
                                } else {
                                    getSLF4JLogger().info("A new development version is available");
                                    getSLF4JLogger().info("Development version: {}", versionString);
                                    getSLF4JLogger().warn("This version may not be stable and could contain bugs.");
                                }
                                getSLF4JLogger().info("Current version: {}", getPluginMeta().getVersion());
                            } else {
                                getSLF4JLogger().info("No updates available");
                            }
                        }
                    }).join();
        } catch (Exception e) {
            getSLF4JLogger().error("Failed to check for updates: {}", e.getLocalizedMessage());
        }
    }

    private Semver currentVersion() {
        return new Semver(getPluginMeta().getVersion());
    }
}
