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
import java.util.function.Supplier;

/**
 * Platform-independent abstract core entry point for MailBox.
 *
 * <p>Owns the shared 3-stage module bootstrap/runtime lifecycle, configuration
 * &amp; locale management, worker/storage executors, active {@link DataStore}
 * initialization &amp; shutdown, {@link PlayerMailStatsCache}, and
 * {@link MailBoxAPI} registration. Concrete platform adapters (such as
 * {@code MailBoxPaper}) subclass this class to supply platform-specific
 * services, UI, and built-in modules.</p>
 */
@NullMarked
public abstract class MailBox {

    private static final Logger FALLBACK_LOGGER = LoggerFactory.getLogger(MailBox.class);

    private static volatile @Nullable MailBox instance;
    private static volatile @Nullable Logger logger;

    protected final ConfigLoader configLoader;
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

    protected MailBox(
            ConfigLoader configLoader,
            @Nullable EventBusImpl eventBus,
            @Nullable ModuleManagerImpl moduleManager) {
        this.configLoader = Objects.requireNonNull(configLoader, "configLoader");
        this.eventBus = eventBus;
        this.moduleManager = moduleManager;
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

    public static void reload() {
        getInstance().reloadCore();
    }

    // ---- Lifecycle orchestration ----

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

        EventBusImpl bus = this.eventBus != null ? this.eventBus : new EventBusImpl();
        this.eventBus = bus;

        if (this.moduleManager == null) {
            this.moduleManager = new ModuleManagerImpl(
                    dataDirectory().resolve("modules"),
                    dataDirectory().resolve("modules.yml"),
                    platformId(),
                    () -> Objects.requireNonNull(this.api, "MailBoxAPI is not initialized"),
                    bus,
                    pluginClassLoader());
            onFallbackModuleManagerCreated(this.moduleManager);
        } else {
            this.moduleManager.setApiSupplier(() -> Objects.requireNonNull(this.api, "MailBoxAPI is not initialized"));
        }
        this.moduleManager.setRuntimeExtensionRegistrar(createRuntimeExtensionRegistrar());

        // Stage 1: register and enable storage-provider modules so DataStoreProviders are available.
        registerBuiltinStorageModules(this.moduleManager);
        this.moduleManager.loadAndEnableStorageModules();

        String providerId = configLoader.config().storage.provider;
        Optional<DataStoreProvider> providerOpt = this.moduleManager.acquireDataStoreProvider(providerId);
        if (providerOpt.isEmpty()) {
            logger().error(
                    "Configured storage.provider '{}' was not found. Available providers: {}. Disabling MailBox.",
                    providerId,
                    this.moduleManager.dataStoreProviders().stream().map(DataStoreProvider::id).toList());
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
                this.moduleManager.clearActiveDataStoreProvider();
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
                this.moduleManager);

        this.api = new MailBoxApiImpl(
                services.users(),
                services.mails(),
                services.templates(),
                services.attachments(),
                services.ui(),
                bus,
                this.moduleManager);
        MailBoxProvider.register(this.api);
        onApiRegistered(this.api);

        // Stage 2: register and enable remaining built-in and external modules.
        registerPlatformModules(this.moduleManager);
        this.moduleManager.loadAndEnableRemainingModules();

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
        return RuntimeExtensionRegistrar.UNSUPPORTED;
    }

    protected void onFallbackModuleManagerCreated(ModuleManagerImpl manager) {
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
