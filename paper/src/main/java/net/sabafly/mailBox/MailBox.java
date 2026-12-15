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
import net.sabafly.mailBox.notification.NotificationService;
import net.sabafly.mailBox.notification.ToastNotifier;
import net.sabafly.mailBox.schedule.ScheduleManager;
import net.sabafly.mailBox.service.AsyncExecutor;
import net.sabafly.mailBox.service.EventBusImpl;
import net.sabafly.mailBox.service.MailBoxApiImpl;
import net.sabafly.mailBox.service.MailServiceImpl;
import net.sabafly.mailBox.service.PlayerMailStatsCache;
import net.sabafly.mailBox.service.TemplateServiceImpl;
import net.sabafly.mailBox.service.UserServiceImpl;
import net.sabafly.mailBox.ui.core.UiManager;
import net.sabafly.mailBox.utils.EconomyUtils;
import net.sabafly.mailBox.utils.ThreadUtils;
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
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

@NullMarked
public final class MailBox extends JavaPlugin {

    private static final Logger FALLBACK_LOGGER = LoggerFactory.getLogger(MailBox.class);

    private static @Nullable MailBox instance;
    private static @Nullable Logger logger;

    private final ConfigLoader config;
    private @Nullable Database database;
    private @Nullable AsyncExecutor asyncExecutor;
    private @Nullable UiManager uiManager;
    private @Nullable MailBoxAPI api;
    private @Nullable ScheduleManager scheduleManager;
    private @Nullable PlayerMailStatsCache statsCache;
    private @Nullable NotificationService notificationService;
    private final AtomicReference<ToastNotifier> toastNotifier = new AtomicReference<>(ToastNotifier.NO_OP);
    private @Nullable Runnable placeholderUnregisterAction;
    private boolean vaultEnabled;
    private boolean placeholderApiEnabled;
    private boolean packetEventsEnabled;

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
        this.notificationService = new NotificationService(
                this,
                MailBox::config,
                MailBox::messages,
                this.toastNotifier::get);

        var eventBus = new EventBusImpl();
        var userService = new UserServiceImpl(this.database, this.asyncExecutor);
        var mailService = new MailServiceImpl(
                this.database,
                this.asyncExecutor,
                MailBox::config,
                MailBox::isVaultEnabled,
                eventBus,
                this.statsCache::invalidateAndRefresh);
        var templateService = new TemplateServiceImpl(
                this.database,
                this.asyncExecutor,
                mailService,
                MailBox::config,
                MailBox::isVaultEnabled,
                this.statsCache::invalidateAndRefresh);
        this.uiManager = new UiManager(this, userService, mailService, templateService);
        this.uiManager.register();

        this.api = new MailBoxApiImpl(userService, mailService, templateService, this.uiManager, eventBus);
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

        ThreadUtils.runSync(this::loadVault);
        ThreadUtils.runSync(this::loadPlaceholderAPI);
        ThreadUtils.runSync(this::loadPacketEvents);
        Bukkit.getAsyncScheduler().runAtFixedRate(this, _ -> updateCheck(), 1, 6L * 60 * 60, TimeUnit.SECONDS);
    }

    @Override
    public void onDisable() {
        if (scheduleManager != null) {
            scheduleManager.stop();
        }
        if (placeholderUnregisterAction != null) {
            try {
                placeholderUnregisterAction.run();
            } catch (Throwable t) {
                logger().warn("Failed to unregister PlaceholderAPI expansion", t);
            }
            placeholderUnregisterAction = null;
        }
        toastNotifier.set(ToastNotifier.NO_OP);
        packetEventsEnabled = false;
        placeholderApiEnabled = false;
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
    }

    public static boolean isVaultEnabled() {
        MailBox plugin = instance;
        return plugin != null && plugin.vaultEnabled;
    }

    private void loadVault() {
        if (getServer().getPluginManager().getPlugin("Vault") != null) {
            logger().info("Vault found! Enabling support for it.");
            try {
                EconomyUtils.getEconomy();
            } catch (Exception e) {
                logger().error("Failed to load Vault economy", e);
                logger().warn("May be caused by missing economy plugin or incorrect configuration.");
                return;
            }
            vaultEnabled = true;
        }
    }

    public static boolean isPlaceholderApiEnabled() {
        MailBox plugin = instance;
        return plugin != null && plugin.placeholderApiEnabled;
    }

    public static boolean isPacketEventsEnabled() {
        MailBox plugin = instance;
        return plugin != null && plugin.packetEventsEnabled;
    }

    private void loadPlaceholderAPI() {
        if (getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            logger().info("PlaceholderAPI found! Enabling support for it.");
            placeholderApiEnabled = true;
            try {
                if (this.statsCache != null) {
                    String authors = String.join(", ", getPluginMeta().getAuthors());
                    String version = getPluginMeta().getVersion();
                    var expansion = new net.sabafly.mailBox.hook.MailBoxPlaceholderExpansion(
                            authors, version, this.statsCache, MailBox::config, MailBox::messages);
                    if (expansion.register()) {
                        this.placeholderUnregisterAction = expansion::unregister;
                        logger().info("Registered MailBox PlaceholderAPI expansion (%mailbox_*%).");
                        for (Player online : Bukkit.getOnlinePlayers()) {
                            this.statsCache.warmUp(online.getUniqueId());
                        }
                    } else {
                        logger().warn("Failed to register MailBox PlaceholderAPI expansion.");
                    }
                }
            } catch (Throwable t) {
                logger().error("Failed to register PlaceholderAPI expansion", t);
            }
        }
    }

    private void loadPacketEvents() {
        if (getServer().getPluginManager().isPluginEnabled("packetevents")) {
            try {
                ToastNotifier notifier = new net.sabafly.mailBox.notification.PacketEventsToastNotifier();
                if (notifier.isAvailable()) {
                    this.toastNotifier.set(notifier);
                    this.packetEventsEnabled = true;
                    logger().info("PacketEvents found! Toast notifications enabled.");
                } else {
                    logger().warn(
                            "PacketEvents plugin is present but not initialized. Falling back to chat notifications.");
                }
            } catch (Throwable t) {
                logger().error(
                        "Failed to initialize PacketEvents toast notifications. Falling back to chat notifications.",
                        t);
            }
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
