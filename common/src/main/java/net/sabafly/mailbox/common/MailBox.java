package net.sabafly.mailbox.common;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.MailBoxProvider;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentFactory;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.CommandContent;
import net.sabafly.mailbox.api.attachment.CurrencyContent;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import net.sabafly.mailbox.api.attachment.ItemContent;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.api.attachment.MessageContent;
import net.sabafly.mailbox.api.attachment.NbtAttachmentContent;
import net.sabafly.mailbox.api.model.SystemUser;
import net.sabafly.mailbox.api.service.MailBoxUI;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.api.storage.DataStoreProvider;
import net.sabafly.mailbox.common.concurrent.AsyncExecutor;
import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.common.configuration.ConfigLoader;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.common.event.EventBusImpl;
import net.sabafly.mailbox.common.model.SystemMailUser;
import net.sabafly.mailbox.common.module.ModuleManagerImpl;
import net.sabafly.mailbox.common.module.RuntimeExtensionRegistrar;
import net.sabafly.mailbox.common.module.builtin.storage.h2.H2DataStoreModule;
import net.sabafly.mailbox.common.module.builtin.storage.mysql.MySqlDataStoreModule;
import net.sabafly.mailbox.common.module.extension.ModuleExtensions;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.sabafly.mailbox.common.notification.ChatNotificationChannel;
import net.sabafly.mailbox.common.notification.NotificationService;
import net.sabafly.mailbox.common.platform.PlatformEvent;
import net.sabafly.mailbox.common.schedule.PlatformScheduler;
import net.sabafly.mailbox.common.schedule.ScheduleManager;
import net.sabafly.mailbox.common.service.MailBoxApiImpl;
import net.sabafly.mailbox.common.service.MailServiceImpl;
import net.sabafly.mailbox.common.service.PlayerMailStatsCache;
import net.sabafly.mailbox.common.service.PlayerRuntime;
import net.sabafly.mailbox.common.service.PlayerSessionCoordinator;
import net.sabafly.mailbox.common.service.TemplateServiceImpl;
import net.sabafly.mailbox.common.service.UserLifecycleGuard;
import net.sabafly.mailbox.common.service.UserServiceImpl;
import net.sabafly.mailbox.common.storage.AttachmentCodec;
import net.sabafly.mailbox.common.storage.StorageFutures;
import net.sabafly.mailbox.common.storage.StorageMapper;
import net.sabafly.mailbox.common.storage.UserCodec;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Platform-independent abstract core entry point for MailBox.
 *
 * <p>Owns the full 3-stage module lifecycle (Stage 0 {@link #initPlatform},
 * Stage 1 storage bootstrap, Stage 2 runtime modules), common built-in storage
 * module registration &amp; ID reservation, configuration &amp; locale
 * management, worker/storage executors, active {@link DataStore}
 * initialization &amp; shutdown, core services ({@link NotificationService},
 * {@link MailServiceImpl}, {@link UserServiceImpl}, {@link TemplateServiceImpl},
 * {@link ScheduleManager}, {@link PlayerMailStatsCache}), and {@link MailBoxAPI}
 * registration. Concrete platform adapters (such as {@code PaperMailBoxCore})
 * subclass this class to supply platform-specific runtime adapters, UI, and
 * built-in modules.</p>
 */
@NullMarked
public abstract class MailBox {

    private static final Logger FALLBACK_LOGGER = LoggerFactory.getLogger(MailBox.class);
    private static final List<String> COMMON_BUILTIN_IDS = List.of(
            H2DataStoreModule.MODULE_ID,
            MySqlDataStoreModule.MODULE_ID);

    private static volatile @Nullable MailBox instance;
    private static volatile @Nullable Logger logger;

    protected final ConfigLoader configLoader;
    protected final ModuleExtensions extensions = new ModuleExtensions();
    protected @Nullable EventBusImpl eventBus;
    protected @Nullable ModuleManagerImpl moduleManager;
    protected @Nullable AsyncExecutor asyncExecutor;
    protected @Nullable AsyncExecutor storageExecutor;
    protected @Nullable DataStore dataStore;
    protected @Nullable PlayerRuntime playerRuntime;
    protected @Nullable PlayerSessionCoordinator sessionCoordinator;
    protected @Nullable StorageMapper storageMapper;
    protected @Nullable PlayerMailStatsCache statsCache;
    protected @Nullable UserLifecycleGuard lifecycleGuard;
    protected @Nullable NotificationService notificationService;
    protected @Nullable MailServiceImpl mailService;
    protected @Nullable UserServiceImpl userService;
    protected @Nullable TemplateServiceImpl templateService;
    protected @Nullable ScheduleManager scheduleManager;
    protected @Nullable MailBoxAPI api;

    protected MailBox(ConfigLoader configLoader) {
        this.configLoader = Objects.requireNonNull(configLoader, "configLoader");
    }

    // ---- Static core accessors ----

    public static MailBox getInstance() {
        return Objects.requireNonNull(instance, "MailBox core is not initialized");
    }

    public static Optional<MailBox> tryInstance() {
        return Optional.ofNullable(instance);
    }

    public static Logger logger() {
        Logger current = logger;
        return current != null ? current : FALLBACK_LOGGER;
    }

    public static Optional<Config> tryConfig() {
        MailBox core = instance;
        return core == null ? Optional.empty() : Optional.of(core.configLoader.config());
    }

    public static Optional<Messages> tryMessages() {
        MailBox core = instance;
        return core == null ? Optional.empty() : Optional.of(core.configLoader.localeManager().messages());
    }

    public static Config config() {
        return getInstance().configLoader.config();
    }

    public static Messages messages() {
        return getInstance().configLoader.localeManager().messages();
    }

    public static DataStore dataStore() {
        return Objects.requireNonNull(getInstance().dataStore, "dataStore is not initialized");
    }

    public static MailBoxAPI api() {
        return Objects.requireNonNull(getInstance().api, "MailBoxAPI is not initialized");
    }

    public static AsyncExecutor executor() {
        return Objects.requireNonNull(getInstance().asyncExecutor, "AsyncExecutor is not initialized");
    }

    public static ModuleExtensions extensions() {
        return getInstance().extensions;
    }

    public static Optional<ModuleExtensions> tryExtensions() {
        MailBox core = instance;
        return core == null ? Optional.empty() : Optional.of(core.extensions);
    }

    public ModuleExtensions getExtensions() {
        return extensions;
    }

    public NotificationService notificationService() {
        return Objects.requireNonNull(notificationService, "NotificationService is not initialized");
    }

    public MailServiceImpl mailService() {
        return Objects.requireNonNull(mailService, "MailService is not initialized");
    }

    public UserServiceImpl userService() {
        return Objects.requireNonNull(userService, "UserService is not initialized");
    }

    public TemplateServiceImpl templateService() {
        return Objects.requireNonNull(templateService, "TemplateService is not initialized");
    }

    public ScheduleManager scheduleManager() {
        return Objects.requireNonNull(scheduleManager, "ScheduleManager is not initialized");
    }

    public StorageMapper storageMapper() {
        return Objects.requireNonNull(storageMapper, "StorageMapper is not initialized");
    }

    public PlayerRuntime playerRuntime() {
        return Objects.requireNonNull(playerRuntime, "PlayerRuntime is not initialized");
    }

    public PlayerSessionCoordinator sessionCoordinator() {
        return Objects.requireNonNull(sessionCoordinator, "PlayerSessionCoordinator is not initialized");
    }

    /**
     * Dispatches an internal platform lifecycle event (such as player join/quit)
     * into the shared core coordinator.
     */
    public void postPlatformEvent(PlatformEvent event) {
        Objects.requireNonNull(event, "event");
        PlayerSessionCoordinator coordinator = this.sessionCoordinator;
        if (coordinator != null) {
            coordinator.handle(event);
        }
    }

    public static void reload() {
        getInstance().reloadCore();
    }

    // ---- Lifecycle orchestration ----

    /**
     * Stage 0 (host platform pre-initialization): initializes the shared
     * {@link EventBusImpl} and {@link ModuleManagerImpl}, reserves all common
     * and platform built-in module IDs, registers platform extensions and
     * Stage 0 bootstrap modules, and runs {@link ModuleManagerImpl#runPlatformInit()}.
     */
    public final void initPlatform(Consumer<ModuleManagerImpl> platformExtensionRegistrar) {
        Objects.requireNonNull(platformExtensionRegistrar, "platformExtensionRegistrar");
        ModuleManagerImpl manager = ensureModuleManager();
        platformExtensionRegistrar.accept(manager);
        manager.runPlatformInit();
    }

    public final void onLoad() {
        instance = this;
        logger = createLogger();
    }

    public final void onEnable() {
        instance = this;
        logger = createLogger();
        SystemMailUser.setSystemNameProvider(() -> tryMessages().map(m -> m.systemName).orElse(null));

        this.asyncExecutor = new AsyncExecutor("MailBox-Worker", 4);
        this.storageExecutor = new AsyncExecutor("MailBox-Storage", 4);

        ModuleManagerImpl manager = ensureModuleManager();
        EventBusImpl bus = Objects.requireNonNull(this.eventBus, "EventBus is not initialized");
        manager.setApiSupplier(() -> Objects.requireNonNull(this.api, "MailBoxAPI is not initialized"));
        manager.setRuntimeExtensionRegistrar(createRuntimeExtensionRegistrar());

        // Stage 1: register and enable storage-provider modules so DataStoreProviders are available.
        registerBuiltinStorageModules(manager);
        manager.loadAndEnableStorageModules();

        String providerId = configLoader.config().storage.provider;
        Optional<DataStoreProvider> providerOpt = manager.acquireDataStoreProvider(providerId);
        if (providerOpt.isEmpty()) {
            logger().error(
                    "Configured storage.provider '{}' was not found. Available providers: {}. Disabling MailBox.",
                    providerId,
                    manager.dataStoreProviders().stream().map(DataStoreProvider::id).toList());
            onStartupFailure();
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
                manager.clearActiveDataStoreProvider();
            }
        }
        if (!storeInitialized) {
            onStartupFailure();
            return;
        }

        this.playerRuntime = Objects.requireNonNull(createPlayerRuntime(), "createPlayerRuntime() returned null");
        this.storageMapper = new StorageMapper(Objects.requireNonNull(createAttachmentCodec(), "createAttachmentCodec() returned null"));
        this.statsCache = new PlayerMailStatsCache(this.dataStore, MailBox::config, this.playerRuntime::isOnline);
        this.lifecycleGuard = new UserLifecycleGuard();

        registerDefaultNotificationChannels(this.extensions);
        registerPlatformNotificationChannels(this.extensions);
        this.notificationService = new NotificationService(
                MailBox::config,
                MailBox::messages,
                this.extensions::notificationChannels,
                NotificationService.PreferenceStore.dataStore(this.dataStore.notifications()),
                this.playerRuntime::permissionValue);

        this.mailService = new MailServiceImpl(
                this.dataStore,
                this.storageMapper,
                this.asyncExecutor,
                MailBox::config,
                this.extensions::hasAvailableEconomy,
                bus::post,
                this.playerRuntime,
                MailBox::messages,
                MailServiceImpl.EconomyOperations.defaultFromExtensions(),
                createPayoutAttachmentFactory(),
                this.statsCache::invalidateAndRefresh);
        this.mailService.setLifecycleGuard(this.lifecycleGuard);

        this.userService = new UserServiceImpl(
                this.dataStore,
                this.asyncExecutor,
                bus,
                this.statsCache::evict,
                (mailId, returnToSender) -> this.mailService.adminForceCancelCod("system:unregister", mailId, returnToSender),
                createUserFactory(),
                this.lifecycleGuard);

        this.templateService = new TemplateServiceImpl(
                this.dataStore,
                this.storageMapper,
                this.asyncExecutor,
                this.mailService,
                MailBox::config,
                this.extensions::hasAvailableEconomy,
                this.statsCache::invalidateAndRefresh);
        this.templateService.setLifecycleGuard(this.lifecycleGuard);
        this.userService.setPostRegisterHook(this.templateService::deliverActiveAnnouncements);

        MailBoxUI ui = createUi(this.userService, this.mailService, this.templateService, manager);

        this.api = new MailBoxApiImpl(
                this.userService,
                this.mailService,
                this.templateService,
                createAttachmentFactory(),
                ui,
                bus,
                manager);
        MailBoxProvider.register(this.api);

        PlatformScheduler platformScheduler = Objects.requireNonNull(
                createPlatformScheduler(), "createPlatformScheduler() returned null");
        this.scheduleManager = new ScheduleManager(
                this.dataStore,
                this.storageMapper,
                this.mailService::processExpiredCodMails,
                this.notificationService,
                this.statsCache::invalidateAndRefresh,
                platformScheduler,
                this.playerRuntime::isOnline,
                this.playerRuntime::onlinePlayerIds,
                this.playerRuntime::permissionValue);
        this.scheduleManager.setLifecycleGuard(this.lifecycleGuard);
        this.scheduleManager.start();

        this.sessionCoordinator = new PlayerSessionCoordinator(
                this.scheduleManager,
                this.statsCache,
                this.templateService,
                this.userService,
                platformScheduler,
                MailBox::config);

        onApiRegistered(this.api);

        // Stage 2: register and enable remaining built-in and external modules.
        registerPlatformModules(manager);
        manager.loadAndEnableRemainingModules();

        onAfterEnable();
    }

    public final void onDisable() {
        SystemMailUser.setSystemNameProvider(null);
        onBeforeDisable();
        this.sessionCoordinator = null;
        if (scheduleManager != null) {
            scheduleManager.stop();
            scheduleManager = null;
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
        onUnregisterServices();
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
            mailService = null;
            userService = null;
            templateService = null;
            notificationService = null;
            storageMapper = null;
            playerRuntime = null;
            instance = null;
        }
    }

    public final void reloadCore() {
        this.configLoader.reload();
        if (this.statsCache != null) {
            this.statsCache.clear();
            for (UUID playerId : onlinePlayerIds()) {
                this.statsCache.warmUp(playerId);
            }
        }
        if (this.moduleManager != null) {
            this.moduleManager.reloadAll();
        }
        onAfterReload();
    }

    public SystemUser getSystemUser() {
        DataStore store = Objects.requireNonNull(this.dataStore, "dataStore is not initialized");
        var existing = StorageFutures.await(store.users().getUser(SystemMailUser.SYSTEM_UUID)).orElse(null);
        if (existing instanceof SystemUser systemUser) {
            return systemUser;
        }
        return StorageFutures.await(store.users().getOrCreateUser(SystemMailUser.SYSTEM_USER));
    }

    public ConfigLoader configLoader() {
        return configLoader;
    }

    private ModuleManagerImpl ensureModuleManager() {
        if (this.eventBus == null) {
            this.eventBus = new EventBusImpl();
        }
        if (this.moduleManager == null) {
            ModuleManagerImpl manager = new ModuleManagerImpl(
                    dataDirectory().resolve("modules"),
                    dataDirectory().resolve("modules.yml"),
                    platformId(),
                    () -> Objects.requireNonNull(this.api, "MailBoxAPI is not initialized"),
                    this.eventBus,
                    pluginClassLoader());
            manager.reserveBuiltinIds(COMMON_BUILTIN_IDS);
            manager.reserveBuiltinIds(reservedPlatformBuiltinIds());
            registerPlatformBootstrapModules(manager);
            this.moduleManager = manager;
        }
        return this.moduleManager;
    }

    private void registerBuiltinStorageModules(ModuleManagerImpl manager) {
        String version = pluginVersion();
        List<String> authors = pluginAuthors();
        AsyncExecutor io = Objects.requireNonNull(this.storageExecutor, "storageExecutor is not initialized");
        UserCodec userCodec = createUserCodec();
        Supplier<byte[]> previewFallback = fallbackPreviewBytesSupplier();
        manager.registerBuiltin(
                H2DataStoreModule.descriptor(version, authors),
                new H2DataStoreModule(this.configLoader, io, userCodec, previewFallback));
        manager.registerBuiltin(
                MySqlDataStoreModule.descriptor(version, authors),
                new MySqlDataStoreModule(this.configLoader, io, userCodec, previewFallback));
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

    private static AttachmentFactory unsupportedAttachmentFactory() {
        return new AttachmentFactory() {
            @Override
            public Attachment.Builder<ItemContent> item(MailItem item) {
                throw new UnsupportedOperationException("No AttachmentFactory configured for this platform");
            }

            @Override
            public Attachment.Builder<CommandContent> command(String command) {
                throw new UnsupportedOperationException("No AttachmentFactory configured for this platform");
            }

            @Override
            public Attachment.Builder<MessageContent> message(Component message) {
                throw new UnsupportedOperationException("No AttachmentFactory configured for this platform");
            }

            @Override
            public Attachment.Builder<CurrencyContent> currency(BigDecimal amount, @Nullable CurrencyId currency) {
                throw new UnsupportedOperationException("No AttachmentFactory configured for this platform");
            }

            @Override
            public Attachment.Builder<NbtAttachmentContent> nbt(AttachmentType type, CompoundBinaryTag payload) {
                throw new UnsupportedOperationException("No AttachmentFactory configured for this platform");
            }
        };
    }

    // ---- Platform hooks ----

    protected abstract String platformId();

    protected abstract String pluginVersion();

    protected abstract List<String> pluginAuthors();

    protected abstract Path dataDirectory();

    protected abstract ClassLoader pluginClassLoader();

    protected Logger createLogger() {
        return LoggerFactory.getLogger(getClass());
    }

    protected UserCodec createUserCodec() {
        return UserCodec.platformIndependent();
    }

    protected UserServiceImpl.UserFactory createUserFactory() {
        return UserServiceImpl.UserFactory.PLATFORM_INDEPENDENT;
    }

    protected PlayerRuntime createPlayerRuntime() {
        return PlayerRuntime.headless();
    }

    protected AttachmentCodec createAttachmentCodec() {
        return AttachmentCodec.unsupported();
    }

    protected AttachmentFactory createAttachmentFactory() {
        return unsupportedAttachmentFactory();
    }

    protected MailServiceImpl.PayoutAttachmentFactory createPayoutAttachmentFactory() {
        return MailServiceImpl.PayoutAttachmentFactory.unsupported();
    }

    protected PlatformScheduler createPlatformScheduler() {
        return PlatformScheduler.noOp();
    }

    protected Supplier<byte[]> fallbackPreviewBytesSupplier() {
        return () -> new byte[0];
    }

    protected RuntimeExtensionRegistrar createRuntimeExtensionRegistrar() {
        return this.extensions;
    }

    private void registerDefaultNotificationChannels(ModuleExtensions extensions) {
        PlayerRuntime runtime = Objects.requireNonNull(this.playerRuntime, "playerRuntime");
        extensions.registerNotificationChannel(new ChatNotificationChannel(
                MailBox::messages,
                runtime::audience,
                runtime::runSync,
                (uuid, template, count) -> {
                    String resolved = extensions.resolvePlaceholders(uuid, template);
                    return MiniMessage.miniMessage().deserialize(
                            resolved,
                            TagResolver.builder().tag("count", Tag.inserting(Component.text(count))).build());
                },
                (uuid, template, command) -> {
                    String resolved = extensions.resolvePlaceholders(uuid, template);
                    return MiniMessage.miniMessage().deserialize(
                            resolved,
                            TagResolver.builder().tag("command", Tag.inserting(Component.text(command))).build());
                }));
    }

    protected void registerPlatformNotificationChannels(ModuleExtensions extensions) {
    }

    protected @Nullable MailBoxUI createUi(
            UserServiceImpl users,
            MailServiceImpl mails,
            TemplateServiceImpl templates,
            ModuleManagerImpl moduleManager) {
        return null;
    }

    /**
     * Built-in module IDs owned by the concrete platform that will be
     * registered in Stage 2 and must be reserved before Stage 0/1 JAR discovery.
     */
    protected Collection<String> reservedPlatformBuiltinIds() {
        return List.of();
    }

    /**
     * Registers platform-specific built-in modules that participate in Stage 0
     * ({@code onPlatformInit}).
     */
    protected void registerPlatformBootstrapModules(ModuleManagerImpl manager) {
    }

    protected void onApiRegistered(MailBoxAPI api) {
    }

    protected void registerPlatformModules(ModuleManagerImpl manager) {
    }

    protected void onAfterEnable() {
    }

    protected void onStartupFailure() {
    }

    protected void onBeforeDisable() {
    }

    protected void onUnregisterServices() {
    }

    protected void onAfterReload() {
    }

    protected boolean isPlayerOnline(UUID playerId) {
        PlayerRuntime runtime = this.playerRuntime;
        return runtime != null && runtime.isOnline(playerId);
    }

    protected Collection<UUID> onlinePlayerIds() {
        PlayerRuntime runtime = this.playerRuntime;
        return runtime != null ? runtime.onlinePlayerIds() : List.of();
    }
}
