package net.sabafly.mailbox.paper;

import com.google.gson.Gson;
import com.vdurmont.semver4j.Semver;
import io.papermc.paper.ServerBuildInfo;
import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.model.SystemUser;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.common.MailBox;
import net.sabafly.mailbox.common.concurrent.AsyncExecutor;
import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.common.configuration.ConfigLoader;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.common.event.EventBusImpl;
import net.sabafly.mailbox.common.module.ModuleManagerImpl;
import net.sabafly.mailbox.common.module.RuntimeExtensionRegistrar;
import net.sabafly.mailbox.common.service.PlayerMailStatsCache;
import net.sabafly.mailbox.common.service.UserLifecycleGuard;
import net.sabafly.mailbox.common.service.UserServiceImpl;
import net.sabafly.mailbox.common.storage.UserCodec;
import net.sabafly.mailbox.paper.commands.MailCommands;
import net.sabafly.mailbox.paper.database.ItemCodec;
import net.sabafly.mailbox.paper.database.UserConverter;
import net.sabafly.mailbox.paper.listener.PlayerListener;
import net.sabafly.mailbox.paper.mail.attachments.AttachmentFactoryImpl;
import net.sabafly.mailbox.paper.module.builtin.attachments.BuiltinAttachmentsModule;
import net.sabafly.mailbox.paper.module.builtin.commands.CommandsModule;
import net.sabafly.mailbox.paper.module.builtin.packetevents.PacketEventsModule;
import net.sabafly.mailbox.paper.module.builtin.placeholderapi.PlaceholderApiModule;
import net.sabafly.mailbox.paper.module.builtin.quickactions.QuickActionsModule;
import net.sabafly.mailbox.paper.module.builtin.registration.RegistrationWizardModule;
import net.sabafly.mailbox.paper.module.builtin.vault.VaultModule;
import net.sabafly.mailbox.paper.module.extension.ApiExtensionBridge;
import net.sabafly.mailbox.paper.module.extension.ModuleExtensions;
import net.sabafly.mailbox.paper.notification.ChatNotificationChannel;
import net.sabafly.mailbox.paper.notification.NotificationService;
import net.sabafly.mailbox.paper.schedule.ScheduleManager;
import net.sabafly.mailbox.paper.service.MailServiceImpl;
import net.sabafly.mailbox.paper.service.PaperUserFactory;
import net.sabafly.mailbox.paper.service.TemplateServiceImpl;
import net.sabafly.mailbox.paper.ui.core.UiManager;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Paper platform entry point for MailBox, delegating core lifecycle
 * orchestration to {@link net.sabafly.mailbox.common.MailBox}.
 */
@NullMarked
public final class MailBoxPaper extends JavaPlugin {

    private static volatile @Nullable MailBoxPaper instance;

    private final PaperMailBoxCore core;
    private final ModuleExtensions extensions = new ModuleExtensions();
    private @Nullable CommandsModule commandsModule;
    private @Nullable UiManager uiManager;
    private @Nullable ScheduleManager scheduleManager;
    private @Nullable NotificationService notificationService;
    private @Nullable MailServiceImpl mailService;
    private @Nullable TemplateServiceImpl templateService;
    private @Nullable UserServiceImpl userService;

    public MailBoxPaper(ConfigLoader config) {
        this(config, null, null, null);
    }

    MailBoxPaper(
            ConfigLoader config,
            @Nullable EventBusImpl eventBus,
            @Nullable ModuleManagerImpl moduleManager,
            @Nullable CommandsModule commandsModule) {
        this.commandsModule = commandsModule;
        this.core = new PaperMailBoxCore(config, eventBus, moduleManager);
    }

    @Override
    public void onLoad() {
        instance = this;
        core.onLoad();
    }

    @Override
    public void onEnable() {
        instance = this;
        core.onEnable();
    }

    @Override
    public void onDisable() {
        try {
            core.onDisable();
        } finally {
            instance = null;
        }
    }

    public MailBox core() {
        return core;
    }

    public SystemUser getSystemUser() {
        return core.getSystemUser();
    }

    // ---- Paper & core static accessors ----

    public static MailBoxPaper getInstance() {
        MailBoxPaper current = instance;
        if (current != null) {
            return current;
        }
        return getPlugin(MailBoxPaper.class);
    }

    public static Logger logger() {
        return MailBox.logger();
    }

    public static Optional<Config> tryConfig() {
        return MailBox.tryConfig();
    }

    public static Optional<Messages> tryMessages() {
        return MailBox.tryMessages();
    }

    public static Optional<ModuleExtensions> tryExtensions() {
        MailBoxPaper plugin = instance;
        return plugin == null ? Optional.empty() : Optional.of(plugin.extensions);
    }

    public static ModuleExtensions extensions() {
        return getInstance().extensions;
    }

    public static Config config() {
        return MailBox.config();
    }

    public static Messages messages() {
        return MailBox.messages();
    }

    public static DataStore dataStore() {
        return MailBox.dataStore();
    }

    public static MailBoxAPI api() {
        return MailBox.api();
    }

    public static NotificationService notificationService() {
        return Objects.requireNonNull(getInstance().notificationService, "NotificationService is not initialized");
    }

    public static UiManager uiManager() {
        return Objects.requireNonNull(getInstance().uiManager, "UiManager is not initialized");
    }

    public static AsyncExecutor executor() {
        return MailBox.executor();
    }

    public static void reload() {
        MailBox.reload();
    }

    private Semver currentVersion() {
        return new Semver(getPluginMeta().getVersion());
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

    /**
     * Concrete {@link MailBox} core implementation wired to Paper's runtime.
     */
    private final class PaperMailBoxCore extends MailBox {

        PaperMailBoxCore(
                ConfigLoader configLoader,
                @Nullable EventBusImpl eventBus,
                @Nullable ModuleManagerImpl moduleManager) {
            super(configLoader, eventBus, moduleManager);
        }

        @Override
        protected String platformId() {
            return "paper";
        }

        @Override
        protected String pluginVersion() {
            return getPluginMeta().getVersion();
        }

        @Override
        protected List<String> pluginAuthors() {
            return getPluginMeta().getAuthors();
        }

        @Override
        protected Path dataDirectory() {
            return getDataPath();
        }

        @Override
        protected ClassLoader pluginClassLoader() {
            return MailBoxPaper.class.getClassLoader();
        }

        @Override
        protected Logger createLogger() {
            return getSLF4JLogger();
        }

        @Override
        protected UserCodec createUserCodec() {
            return UserConverter.codec();
        }

        @Override
        protected Supplier<byte[]> fallbackPreviewBytesSupplier() {
            return ItemCodec.BUKKIT::fallbackPreviewBytes;
        }

        @Override
        protected RuntimeExtensionRegistrar createRuntimeExtensionRegistrar() {
            return new ApiExtensionBridge(extensions);
        }

        @Override
        protected void onFallbackModuleManagerCreated(ModuleManagerImpl manager) {
            manager.reserveBuiltinIds(List.of(
                    BuiltinAttachmentsModule.ID,
                    RegistrationWizardModule.ID,
                    VaultModule.ID,
                    PlaceholderApiModule.ID,
                    PacketEventsModule.ID));
            String version = pluginVersion();
            List<String> authors = pluginAuthors();
            commandsModule = new CommandsModule();
            manager.registerBuiltin(
                    QuickActionsModule.descriptor(version, authors),
                    new QuickActionsModule(configLoader));
            manager.registerBuiltin(
                    CommandsModule.descriptor(version, authors),
                    commandsModule);
        }

        @Override
        protected CoreServices createCoreServices(
                DataStore dataStore,
                AsyncExecutor asyncExecutor,
                EventBusImpl eventBus,
                PlayerMailStatsCache statsCache,
                UserLifecycleGuard lifecycleGuard,
                ModuleManagerImpl moduleManager) {
            extensions.registerNotificationChannel(new ChatNotificationChannel(MailBoxPaper::messages));
            notificationService = new NotificationService(
                    MailBoxPaper::config,
                    MailBoxPaper::messages,
                    extensions::notificationChannels,
                    NotificationService.PreferenceStore.dataStore(dataStore.notifications()));

            MailServiceImpl ms = new MailServiceImpl(
                    dataStore,
                    asyncExecutor,
                    MailBoxPaper::config,
                    extensions::hasAvailableEconomy,
                    eventBus,
                    statsCache::invalidateAndRefresh);
            ms.setLifecycleGuard(lifecycleGuard);
            mailService = ms;

            UserServiceImpl us = new UserServiceImpl(
                    dataStore,
                    asyncExecutor,
                    eventBus,
                    statsCache::evict,
                    (mailId, returnToSender) -> ms.adminForceCancelCod("system:unregister", mailId, returnToSender),
                    new PaperUserFactory(),
                    lifecycleGuard);
            userService = us;

            TemplateServiceImpl ts = new TemplateServiceImpl(
                    dataStore,
                    asyncExecutor,
                    ms,
                    MailBoxPaper::config,
                    extensions::hasAvailableEconomy,
                    statsCache::invalidateAndRefresh);
            ts.setLifecycleGuard(lifecycleGuard);
            templateService = ts;
            us.setPostRegisterHook(ts::deliverActiveAnnouncements);

            UiManager ui = new UiManager(MailBoxPaper.this, us, ms, ts, moduleManager);
            ui.register();
            uiManager = ui;
            us.setPostDisableHook(ui::closeSelfInbox);

            return new CoreServices(us, ms, ts, new AttachmentFactoryImpl(), ui);
        }

        @Override
        protected void onApiRegistered(MailBoxAPI api) {
            getServer().getServicesManager().register(MailBoxAPI.class, api, MailBoxPaper.this, ServicePriority.Normal);

            DataStore store = Objects.requireNonNull(this.dataStore);
            PlayerMailStatsCache cache = Objects.requireNonNull(this.statsCache);
            UserLifecycleGuard guard = Objects.requireNonNull(this.lifecycleGuard);
            MailServiceImpl ms = Objects.requireNonNull(mailService);
            TemplateServiceImpl ts = Objects.requireNonNull(templateService);
            UserServiceImpl us = Objects.requireNonNull(userService);
            NotificationService ns = Objects.requireNonNull(notificationService);

            scheduleManager = new ScheduleManager(MailBoxPaper.this, store, ms, ns, cache::invalidateAndRefresh);
            scheduleManager.setLifecycleGuard(guard);
            scheduleManager.start();

            new PlayerListener(scheduleManager, cache, ts, us).register(MailBoxPaper.this);
            if (commandsModule != null) {
                commandsModule.bindCommandsSupplier(() -> new MailCommands(MailBoxPaper.this, ms));
            }

            if (!currentVersion().isStable()) {
                logger().warn("===============================");
                logger().warn(" You are running a development version ");
                logger().warn(" May contain bugs and unstable features ");
                logger().warn(" Current version: {}", getPluginMeta().getVersion());
                logger().warn(" Please report any issues you find ");
                logger().warn("===============================");
            }
        }

        @Override
        protected void registerPlatformModules(ModuleManagerImpl manager) {
            String version = pluginVersion();
            List<String> authors = pluginAuthors();
            manager.registerBuiltin(
                    BuiltinAttachmentsModule.descriptor(version, authors),
                    new BuiltinAttachmentsModule(extensions));
            manager.registerBuiltin(
                    VaultModule.descriptor(version, authors),
                    new VaultModule(MailBoxPaper.this, extensions));
            manager.registerBuiltin(
                    PlaceholderApiModule.descriptor(version, authors),
                    new PlaceholderApiModule(MailBoxPaper.this, Objects.requireNonNull(this.statsCache), extensions));
            manager.registerBuiltin(
                    PacketEventsModule.descriptor(version, authors),
                    new PacketEventsModule(MailBoxPaper.this, extensions, configLoader));
            manager.registerBuiltin(
                    RegistrationWizardModule.descriptor(version, authors),
                    new RegistrationWizardModule(Objects.requireNonNull(uiManager)));
        }

        @Override
        protected void onAfterEnable() {
            Bukkit.getAsyncScheduler().runAtFixedRate(
                    MailBoxPaper.this, _ -> updateCheck(), 1, 6L * 60 * 60, TimeUnit.SECONDS);
        }

        @Override
        protected void onStartupFailure() {
            getServer().getPluginManager().disablePlugin(MailBoxPaper.this);
        }

        @Override
        protected void onBeforeDisable() {
            if (scheduleManager != null) {
                scheduleManager.stop();
            }
        }

        @Override
        protected void onUnregisterServices() {
            if (getServer() != null) {
                getServer().getServicesManager().unregisterAll(MailBoxPaper.this);
            }
        }

        @Override
        protected boolean isPlayerOnline(UUID playerId) {
            return Bukkit.getServer() != null && Bukkit.getPlayer(playerId) != null;
        }

        @Override
        protected Collection<UUID> onlinePlayerIds() {
            if (Bukkit.getServer() == null) {
                return List.of();
            }
            return Bukkit.getOnlinePlayers().stream().map(Player::getUniqueId).toList();
        }
    }
}
