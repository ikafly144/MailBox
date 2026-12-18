package net.sabafly.mailbox.paper;

import com.google.gson.Gson;
import com.vdurmont.semver4j.Semver;
import io.papermc.paper.ServerBuildInfo;
import net.sabafly.mailbox.paper.commands.MailCommands;
import net.sabafly.mailbox.paper.configuration.Config;
import net.sabafly.mailbox.paper.configuration.ConfigLoader;
import net.sabafly.mailbox.paper.configuration.Messages;
import net.sabafly.mailbox.paper.listener.PlayerListener;
import net.sabafly.mailbox.common.model.SystemMailUser;
import net.sabafly.mailbox.common.module.ModuleManagerImpl;
import net.sabafly.mailbox.paper.module.builtin.attachments.BuiltinAttachmentsModule;
import net.sabafly.mailbox.paper.module.builtin.commands.CommandsModule;
import net.sabafly.mailbox.paper.module.builtin.packetevents.PacketEventsModule;
import net.sabafly.mailbox.paper.module.builtin.placeholderapi.PlaceholderApiModule;
import net.sabafly.mailbox.paper.module.builtin.quickactions.QuickActionsModule;
import net.sabafly.mailbox.paper.module.builtin.registration.RegistrationWizardModule;
import net.sabafly.mailbox.common.module.builtin.storage.h2.H2DataStoreModule;
import net.sabafly.mailbox.paper.database.ItemCodec;
import net.sabafly.mailbox.paper.database.UserConverter;
import net.sabafly.mailbox.common.module.builtin.storage.mysql.MySqlDataStoreModule;
import net.sabafly.mailbox.paper.module.builtin.vault.VaultModule;
import net.sabafly.mailbox.paper.module.extension.ApiExtensionBridge;
import net.sabafly.mailbox.paper.module.extension.ModuleExtensions;
import net.sabafly.mailbox.paper.notification.ChatNotificationChannel;
import net.sabafly.mailbox.paper.notification.NotificationService;
import net.sabafly.mailbox.paper.schedule.ScheduleManager;
import net.sabafly.mailbox.common.concurrent.AsyncExecutor;
import net.sabafly.mailbox.common.event.EventBusImpl;
import net.sabafly.mailbox.paper.service.MailBoxApiImpl;
import net.sabafly.mailbox.paper.service.MailServiceImpl;
import net.sabafly.mailbox.paper.service.PlayerMailStatsCache;
import net.sabafly.mailbox.paper.service.TemplateServiceImpl;
import net.sabafly.mailbox.common.service.UserLifecycleGuard;
import net.sabafly.mailbox.paper.service.UserServiceImpl;
import net.sabafly.mailbox.common.storage.StorageFutures;
import net.sabafly.mailbox.paper.ui.core.UiManager;
import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.MailBoxProvider;
import net.sabafly.mailbox.api.model.SystemUser;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.api.storage.DataStoreProvider;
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
    private @Nullable DataStore dataStore;
    private @Nullable AsyncExecutor asyncExecutor;
    private @Nullable AsyncExecutor storageExecutor;
    private @Nullable UiManager uiManager;
    private @Nullable MailBoxAPI api;
    private @Nullable EventBusImpl eventBus;
    private @Nullable ModuleManagerImpl moduleManager;
    private @Nullable CommandsModule commandsModule;
    private @Nullable ScheduleManager scheduleManager;
    private @Nullable PlayerMailStatsCache statsCache;
    private @Nullable NotificationService notificationService;

    public MailBox(ConfigLoader config) {
        this(config, null, null, null);
    }

    MailBox(
            ConfigLoader config,
            @Nullable EventBusImpl eventBus,
            @Nullable ModuleManagerImpl moduleManager,
            @Nullable CommandsModule commandsModule) {
        this.config = Objects.requireNonNull(config, "config");
        this.eventBus = eventBus;
        this.moduleManager = moduleManager;
        this.commandsModule = commandsModule;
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
        SystemMailUser.setSystemNameProvider(() -> tryMessages().map(m -> m.systemName).orElse(null));

        this.asyncExecutor = new AsyncExecutor("MailBox-Worker", 4);
        this.storageExecutor = new AsyncExecutor("MailBox-Storage", 4);

        EventBusImpl eventBus = this.eventBus != null ? this.eventBus : new EventBusImpl();
        this.eventBus = eventBus;
        if (this.moduleManager == null) {
            this.moduleManager = new ModuleManagerImpl(
                    getDataPath().resolve("modules"),
                    getDataPath().resolve("modules.yml"),
                    "paper",
                    () -> Objects.requireNonNull(this.api, "MailBoxAPI is not initialized"),
                    eventBus,
                    getClass().getClassLoader());
            // Reserve Stage 2 built-in IDs before Stage 1 JAR discovery so external JARs cannot claim them.
            this.moduleManager.reserveBuiltinIds(List.of(
                    BuiltinAttachmentsModule.ID,
                    RegistrationWizardModule.ID,
                    VaultModule.ID,
                    PlaceholderApiModule.ID,
                    PacketEventsModule.ID));
            String pluginVersion = getPluginMeta().getVersion();
            List<String> pluginAuthors = getPluginMeta().getAuthors();
            this.commandsModule = new CommandsModule();
            this.moduleManager.registerBuiltin(
                    QuickActionsModule.descriptor(pluginVersion, pluginAuthors),
                    new QuickActionsModule(this.config));
            this.moduleManager.registerBuiltin(
                    CommandsModule.descriptor(pluginVersion, pluginAuthors),
                    this.commandsModule);
        } else {
            this.moduleManager.setApiSupplier(() -> Objects.requireNonNull(this.api, "MailBoxAPI is not initialized"));
        }
        this.moduleManager.setRuntimeExtensionRegistrar(new ApiExtensionBridge(this.extensions));

        // Stage 1: register and enable storage-provider modules so DataStoreProviders are available.
        registerBuiltinStorageModules(this.moduleManager);
        this.moduleManager.loadAndEnableStorageModules();

        String providerId = config.config().storage.provider;
        Optional<DataStoreProvider> providerOpt = this.moduleManager.acquireDataStoreProvider(providerId);
        if (providerOpt.isEmpty()) {
            logger().error(
                    "Configured storage.provider '{}' was not found. Available providers: {}. Disabling MailBox.",
                    providerId,
                    this.moduleManager.dataStoreProviders().stream().map(DataStoreProvider::id).toList());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        DataStore store = null;
        boolean storeInitialized = false;
        try {
            store = providerOpt.get().create();
            StorageFutures.await(store.initialize());
            this.dataStore = store;
            storeInitialized = true;
        } catch (Exception e) {
            logger().error("Failed to initialize DataStore provider '{}'. Disabling MailBox.", providerId, e);
        } finally {
            if (!storeInitialized) {
                if (store != null) {
                    closeStoreQuietly(store, providerId);
                }
                this.moduleManager.clearActiveDataStoreProvider();
            }
        }
        if (!storeInitialized) {
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        this.statsCache = new PlayerMailStatsCache(this.dataStore, MailBox::config);
        this.extensions.registerNotificationChannel(new ChatNotificationChannel(MailBox::messages));
        this.notificationService = new NotificationService(
                MailBox::config,
                MailBox::messages,
                this.extensions::notificationChannels,
                NotificationService.PreferenceStore.dataStore(this.dataStore.notifications()));

        var lifecycleGuard = new UserLifecycleGuard();
        var mailService = new MailServiceImpl(
                this.dataStore,
                this.asyncExecutor,
                MailBox::config,
                this.extensions::hasAvailableEconomy,
                eventBus,
                this.statsCache::invalidateAndRefresh);
        mailService.setLifecycleGuard(lifecycleGuard);
        var userService = new UserServiceImpl(
                this.dataStore,
                this.asyncExecutor,
                eventBus,
                this.statsCache::evict,
                (mailId, returnToSender) -> mailService.adminForceCancelCod("system:unregister", mailId, returnToSender),
                lifecycleGuard);
        var templateService = new TemplateServiceImpl(
                this.dataStore,
                this.asyncExecutor,
                mailService,
                MailBox::config,
                this.extensions::hasAvailableEconomy,
                this.statsCache::invalidateAndRefresh);
        templateService.setLifecycleGuard(lifecycleGuard);
        userService.setPostRegisterHook(templateService::deliverActiveAnnouncements);
        this.uiManager = new UiManager(this, userService, mailService, templateService, this.moduleManager);
        this.uiManager.register();
        userService.setPostDisableHook(this.uiManager::closeSelfInbox);

        this.api = new MailBoxApiImpl(
                userService, mailService, templateService, this.uiManager, eventBus, this.moduleManager);
        MailBoxProvider.register(this.api);
        getServer().getServicesManager().register(MailBoxAPI.class, this.api, this, ServicePriority.Normal);

        this.scheduleManager = new ScheduleManager(
                this, this.dataStore, mailService, this.notificationService, this.statsCache::invalidateAndRefresh);
        this.scheduleManager.setLifecycleGuard(lifecycleGuard);
        this.scheduleManager.start();

        new PlayerListener(this.scheduleManager, this.statsCache, templateService, userService).register(this);
        if (this.commandsModule != null) {
            this.commandsModule.bindCommandsSupplier(() -> new MailCommands(this, mailService));
        }

        if (!currentVersion().isStable()) {
            logger().warn("===============================");
            logger().warn(" You are running a development version ");
            logger().warn(" May contain bugs and unstable features ");
            logger().warn(" Current version: {}", getPluginMeta().getVersion());
            logger().warn(" Please report any issues you find ");
            logger().warn("===============================");
        }

        // Stage 2: register and enable remaining built-in and external modules.
        registerBuiltinModules(this.moduleManager);
        this.moduleManager.loadAndEnableRemainingModules();
        Bukkit.getAsyncScheduler().runAtFixedRate(this, _ -> updateCheck(), 1, 6L * 60 * 60, TimeUnit.SECONDS);
    }

    private void registerBuiltinStorageModules(ModuleManagerImpl manager) {
        String pluginVersion = getPluginMeta().getVersion();
        List<String> pluginAuthors = getPluginMeta().getAuthors();
        AsyncExecutor io = Objects.requireNonNull(this.storageExecutor, "storageExecutor is not initialized");
        manager.registerBuiltin(
                H2DataStoreModule.descriptor(pluginVersion, pluginAuthors),
                new H2DataStoreModule(this.config, io, UserConverter.codec(), ItemCodec.BUKKIT::fallbackPreviewBytes));
        manager.registerBuiltin(
                MySqlDataStoreModule.descriptor(pluginVersion, pluginAuthors),
                new MySqlDataStoreModule(this.config, io, UserConverter.codec(), ItemCodec.BUKKIT::fallbackPreviewBytes));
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
        manager.registerBuiltin(
                RegistrationWizardModule.descriptor(pluginVersion, pluginAuthors),
                new RegistrationWizardModule(Objects.requireNonNull(this.uiManager)));
    }

    @Override
    public void onDisable() {
        SystemMailUser.setSystemNameProvider(null);
        if (scheduleManager != null) {
            scheduleManager.stop();
        }
        if (moduleManager != null) {
            moduleManager.shutdownNonStorageModules();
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
            asyncExecutor = null;
        }
        try {
            if (dataStore != null) {
                DataStore toClose = dataStore;
                dataStore = null;
                try {
                    StorageFutures.await(toClose.closeAsync());
                } catch (Exception e) {
                    logger().warn("Failed to close DataStore cleanly", e);
                }
            }
        } finally {
            if (storageExecutor != null) {
                storageExecutor.shutdown();
                storageExecutor = null;
            }
            if (moduleManager != null) {
                moduleManager.shutdown();
                moduleManager = null;
            }
            instance = null;
        }
    }

    private static void closeStoreQuietly(@Nullable DataStore store, String providerId) {
        if (store == null) {
            return;
        }
        try {
            StorageFutures.await(store.closeAsync());
        } catch (Throwable closeError) {
            logger().warn("Failed to close partially initialized DataStore '{}'", providerId, closeError);
        }
    }

    public static MailBox getInstance() {
        if (instance != null) {
            return instance;
        }
        return getPlugin(MailBox.class);
    }

    public SystemUser getSystemUser() {
        DataStore store = dataStore();
        var existing = StorageFutures.await(store.users().getUser(SystemMailUser.SYSTEM_UUID)).orElse(null);
        if (existing instanceof SystemUser systemUser) {
            return systemUser;
        }
        return StorageFutures.await(store.users().getOrCreateUser(SystemMailUser.SYSTEM_USER));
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

    public static DataStore dataStore() {
        return Objects.requireNonNull(getInstance().dataStore, "dataStore is not initialized");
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
