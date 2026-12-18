package net.sabafly.mailbox.common;

import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.MailBoxProvider;
import net.sabafly.mailbox.api.attachment.AttachmentFactory;
import net.sabafly.mailbox.api.model.SystemUser;
import net.sabafly.mailbox.api.service.MailBoxUI;
import net.sabafly.mailbox.api.service.MailService;
import net.sabafly.mailbox.api.service.TemplateService;
import net.sabafly.mailbox.api.service.UserService;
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
import net.sabafly.mailbox.common.module.extension.ModuleExtensions;
import net.sabafly.mailbox.common.module.builtin.storage.h2.H2DataStoreModule;
import net.sabafly.mailbox.common.module.builtin.storage.mysql.MySqlDataStoreModule;
import net.sabafly.mailbox.common.service.MailBoxApiImpl;
import net.sabafly.mailbox.common.service.PlayerMailStatsCache;
import net.sabafly.mailbox.common.service.UserLifecycleGuard;
import net.sabafly.mailbox.common.storage.StorageFutures;
import net.sabafly.mailbox.common.storage.UserCodec;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
 * initialization &amp; shutdown, {@link PlayerMailStatsCache}, and
 * {@link MailBoxAPI} registration. Concrete platform adapters (such as
 * {@code PaperMailBoxCore}) subclass this class to supply platform-specific
 * services, UI, and built-in modules.</p>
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
    protected @Nullable PlayerMailStatsCache statsCache;
    protected @Nullable UserLifecycleGuard lifecycleGuard;
    protected @Nullable MailBoxAPI api;

    /**
     * Platform-supplied core service bundle wired into {@link MailBoxApiImpl}.
     */
    public record CoreServices(
            UserService users,
            MailService mails,
            TemplateService templates,
            AttachmentFactory attachments,
            @Nullable MailBoxUI ui) {
        public CoreServices {
            Objects.requireNonNull(users, "users");
            Objects.requireNonNull(mails, "mails");
            Objects.requireNonNull(templates, "templates");
            Objects.requireNonNull(attachments, "attachments");
        }
    }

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

        this.statsCache = new PlayerMailStatsCache(this.dataStore, MailBox::config, this::isPlayerOnline);
        this.lifecycleGuard = new UserLifecycleGuard();

        CoreServices services = createCoreServices(
                this.dataStore,
                this.asyncExecutor,
                bus,
                this.statsCache,
                this.lifecycleGuard,
                manager);

        this.api = new MailBoxApiImpl(
                services.users(),
                services.mails(),
                services.templates(),
                services.attachments(),
                services.ui(),
                bus,
                manager);
        MailBoxProvider.register(this.api);
        onApiRegistered(this.api);

        // Stage 2: register and enable remaining built-in and external modules.
        registerPlatformModules(manager);
        manager.loadAndEnableRemainingModules();

        onAfterEnable();
    }

    public final void onDisable() {
        SystemMailUser.setSystemNameProvider(null);
        onBeforeDisable();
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

    protected Supplier<byte[]> fallbackPreviewBytesSupplier() {
        return () -> new byte[0];
    }

    protected RuntimeExtensionRegistrar createRuntimeExtensionRegistrar() {
        return this.extensions;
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

    protected abstract CoreServices createCoreServices(
            DataStore dataStore,
            AsyncExecutor asyncExecutor,
            EventBusImpl eventBus,
            PlayerMailStatsCache statsCache,
            UserLifecycleGuard lifecycleGuard,
            ModuleManagerImpl moduleManager);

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
        return false;
    }

    protected Collection<UUID> onlinePlayerIds() {
        return List.of();
    }
}
