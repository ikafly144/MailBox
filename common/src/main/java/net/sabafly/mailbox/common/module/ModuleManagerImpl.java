package net.sabafly.mailbox.common.module;

import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.event.EventBus;
import net.sabafly.mailbox.api.extension.AttachmentHandler;
import net.sabafly.mailbox.api.extension.EconomyProvider;
import net.sabafly.mailbox.api.extension.NotificationChannel;
import net.sabafly.mailbox.api.extension.PlaceholderResolver;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContainer;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import net.sabafly.mailbox.api.module.ModuleManager;
import net.sabafly.mailbox.api.module.ModulePhase;
import net.sabafly.mailbox.api.module.ModuleSource;
import net.sabafly.mailbox.api.module.ModuleState;
import net.sabafly.mailbox.api.service.PlayerRegistrationHandler;
import net.sabafly.mailbox.api.storage.DataStoreProvider;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Default {@link ModuleManager} implementation supporting built-in modules,
 * external JAR modules in {@code modules/*.jar}, and programmatic API
 * registration.
 */
@NullMarked
public final class ModuleManagerImpl implements ModuleManager {

    private static final Logger LOGGER = LoggerFactory.getLogger(ModuleManagerImpl.class);
    private static final Map<String, String> BUILTIN_PROVIDER_OWNERS = Map.of(
            "h2", "h2-datastore",
            "mysql", "mysql-datastore");

    private final Path modulesDirectory;
    private final ModuleConfigStore configStore;
    private final String platform;
    private volatile Supplier<MailBoxAPI> apiSupplier;
    private final EventBus rootEventBus;
    private final ClassLoader parentClassLoader;

    private final Object lock = new Object();
    private final Map<String, ManagedModule> modules = new LinkedHashMap<>();
    private final List<String> enableOrder = new ArrayList<>();
    private final Map<String, RegisteredDataStoreProvider> dataStoreProviders = new LinkedHashMap<>();
    private final List<RegisteredRegistrationHandler> registrationHandlers = new ArrayList<>();
    /**
     * Transactional per-module platform extension whose registrations are
     * committed only when {@link MailBoxModule#onPlatformInit(ModuleContext)}
     * succeeds and discarded on failure.
     */
    public record ScopedPlatformExtension<T>(T extension, Runnable onCommit, Runnable onRollback) {
        public ScopedPlatformExtension {
            Objects.requireNonNull(extension, "extension");
            Objects.requireNonNull(onCommit, "onCommit");
            Objects.requireNonNull(onRollback, "onRollback");
        }
    }

    @FunctionalInterface
    public interface ScopedPlatformExtensionFactory<T> {
        ScopedPlatformExtension<T> create(ModuleDescriptor descriptor);
    }

    private final Map<Class<?>, Object> platformExtensions = new LinkedHashMap<>();
    private final Map<Class<?>, ScopedPlatformExtensionFactory<?>> platformExtensionFactories = new LinkedHashMap<>();
    private RuntimeExtensionRegistrar runtimeExtensionRegistrar = RuntimeExtensionRegistrar.UNSUPPORTED;
    private final Set<String> reservedBuiltinIds = new HashSet<>();
    private @Nullable String activeDataStoreModuleId;
    private boolean jarsDiscovered;
    private boolean deferRuntimeModules;
    private boolean shuttingDown;

    public ModuleManagerImpl(
            Path modulesDirectory,
            Path modulesConfigFile,
            String platform,
            Supplier<MailBoxAPI> apiSupplier,
            EventBus rootEventBus,
            ClassLoader parentClassLoader) {
        this.modulesDirectory = Objects.requireNonNull(modulesDirectory, "modulesDirectory");
        this.configStore = new ModuleConfigStore(Objects.requireNonNull(modulesConfigFile, "modulesConfigFile"));
        this.platform = Objects.requireNonNull(platform, "platform").toLowerCase(Locale.ROOT);
        this.apiSupplier = Objects.requireNonNull(apiSupplier, "apiSupplier");
        this.rootEventBus = Objects.requireNonNull(rootEventBus, "rootEventBus");
        this.parentClassLoader = Objects.requireNonNull(parentClassLoader, "parentClassLoader");
    }

    /**
     * Reserves built-in module IDs before Stage 1 JAR discovery so external JAR
     * modules cannot claim IDs owned by built-in modules registered in Stage 2.
     */
    public void reserveBuiltinIds(Collection<String> ids) {
        Objects.requireNonNull(ids, "ids");
        synchronized (lock) {
            for (String id : ids) {
                Objects.requireNonNull(id, "id");
                reservedBuiltinIds.add(id.trim().toLowerCase(Locale.ROOT));
            }
        }
    }

    public void registerBuiltin(ModuleDescriptor descriptor, MailBoxModule module) {
        Objects.requireNonNull(descriptor, "descriptor");
        Objects.requireNonNull(module, "module");
        synchronized (lock) {
            if (modules.containsKey(descriptor.id())) {
                throw new IllegalArgumentException("Duplicate module id: " + descriptor.id());
            }
            reservedBuiltinIds.remove(descriptor.id());
            modules.put(descriptor.id(), new ManagedModule(descriptor, ModuleSource.BUILTIN, null, module));
        }
    }

    /**
     * Updates the {@link MailBoxAPI} supplier (useful when this manager is
     * constructed during platform bootstrap before the plugin runtime creates
     * the API instance).
     */
    public void setApiSupplier(Supplier<MailBoxAPI> apiSupplier) {
        Objects.requireNonNull(apiSupplier, "apiSupplier");
        synchronized (lock) {
            this.apiSupplier = apiSupplier;
        }
    }

    /**
     * Configures the host {@link RuntimeExtensionRegistrar} used by
     * {@link ModulePhase.Runtime} extension registration methods.
     */
    public void setRuntimeExtensionRegistrar(RuntimeExtensionRegistrar registrar) {
        Objects.requireNonNull(registrar, "registrar");
        synchronized (lock) {
            this.runtimeExtensionRegistrar = registrar;
        }
    }

    /**
     * Registers a platform-specific extension object exposed via
     * {@link ModulePhase#extension(Class)}.
     */
    public <T> void registerPlatformExtension(Class<T> type, T instance) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(instance, "instance");
        synchronized (lock) {
            platformExtensions.put(type, instance);
        }
    }

    /**
     * Registers a scoped platform extension factory whose per-module
     * {@link ScopedPlatformExtension#onCommit()} runs only if
     * {@link MailBoxModule#onPlatformInit(ModuleContext)} completes without
     * throwing, and {@link ScopedPlatformExtension#onRollback()} runs on failure.
     */
    public <T> void registerScopedPlatformExtension(
            Class<T> type, ScopedPlatformExtensionFactory<T> factory) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(factory, "factory");
        synchronized (lock) {
            platformExtensionFactories.put(type, factory);
        }
    }

    /**
     * Removes a previously registered platform extension.
     */
    public void unregisterPlatformExtension(Class<?> type) {
        Objects.requireNonNull(type, "type");
        synchronized (lock) {
            platformExtensions.remove(type);
            platformExtensionFactories.remove(type);
        }
    }

    /**
     * Stage 0 (host platform pre-initialization): discovers JAR modules
     * idempotently and invokes {@link MailBoxModule#onPlatformInit(ModuleContext)}
     * once per eligible enabled module with per-module error isolation.
     *
     * <p>Modules that complete {@code onPlatformInit} remain in
     * {@link ModuleState#DISCOVERED} so they still proceed normally through
     * Stage 1 ({@link #loadAndEnableStorageModules()}) or Stage 2
     * ({@link #loadAndEnableRemainingModules()}).</p>
     */
    public void runPlatformInit() {
        synchronized (lock) {
            ensureJarsDiscovered();
            List<ManagedModule> ordered = orderForPlatformInit();
            for (ManagedModule managed : ordered) {
                if (managed.platformInitialized || managed.state == ModuleState.FAILED) {
                    continue;
                }
                if (isEffectivelyDisabled(managed)) {
                    // Keep the JAR classloader available for soft-dependents even when hooks are skipped.
                    if (managed.jarPath != null && managed.classLoader == null) {
                        try {
                            ensureClassLoader(managed);
                        } catch (Throwable t) {
                            LOGGER.warn("Failed to prepare class loader for disabled module '{}'",
                                    managed.descriptor.id(), t);
                        }
                    }
                    LOGGER.info("Skipping onPlatformInit for disabled module '{}'", managed.descriptor.id());
                    continue;
                }
                ScopedEventBus platformBus = new ScopedEventBus(rootEventBus);
                List<ScopedPlatformExtension<?>> scopedExtensions = new ArrayList<>();
                boolean succeeded = false;
                try {
                    instantiateModule(managed);
                    ModuleContext<ModulePhase.Platform> context =
                            createPlatformContext(managed, platformBus, scopedExtensions);
                    managed.instance.onPlatformInit(context);
                    for (ScopedPlatformExtension<?> ext : scopedExtensions) {
                        ext.onCommit().run();
                    }
                    managed.platformEventBus = platformBus;
                    managed.platformInitialized = true;
                    succeeded = true;
                } catch (Throwable t) {
                    for (int i = scopedExtensions.size() - 1; i >= 0; i--) {
                        try {
                            scopedExtensions.get(i).onRollback().run();
                        } catch (Throwable rollbackErr) {
                            LOGGER.warn("Failed to rollback platform extension for module '{}'",
                                    managed.descriptor.id(), rollbackErr);
                        }
                    }
                    managed.fail(t);
                    closeClassLoader(managed);
                    LOGGER.error("Failed during onPlatformInit for module '{}'", managed.descriptor.id(), t);
                } finally {
                    if (!succeeded) {
                        platformBus.close();
                    }
                }
            }
        }
    }

    public void loadAndEnableAll() {
        synchronized (lock) {
            loadAndEnableStorageModules();
            loadAndEnableRemainingModules();
        }
    }

    /**
     * Stage 1 of two-stage boot: discovers JAR modules and bootstraps all
     * modules marked as {@link ModuleDescriptor#storageProvider()} so a
     * {@link DataStoreProvider} can be selected before core services are
     * initialized. Non-storage modules are left untouched until Stage 2.
     */
    public void loadAndEnableStorageModules() {
        synchronized (lock) {
            deferRuntimeModules = true;
            ensureJarsDiscovered();
            Set<String> storageIds = collectStorageModuleIds();
            if (storageIds.isEmpty()) {
                return;
            }
            List<ManagedModule> ordered = resolveDependencyOrder(storageIds, true);
            bootstrapStorageSubset(ordered);
        }
    }

    /**
     * Stage 2 of two-stage boot: loads and enables all remaining non-storage
     * modules that were not started during the storage bootstrap phase.
     */
    public void loadAndEnableRemainingModules() {
        synchronized (lock) {
            deferRuntimeModules = false;
            ensureJarsDiscovered();
            List<ManagedModule> ordered = resolveDependencyOrder(modules.keySet(), false);
            Set<String> remaining = new LinkedHashSet<>();
            for (ManagedModule managed : ordered) {
                if (managed.descriptor.storageProvider()) {
                    continue;
                }
                if ((!managed.loaded && managed.state == ModuleState.DISCOVERED)
                        || managed.state == ModuleState.LOADED) {
                    remaining.add(managed.descriptor.id());
                }
            }
            loadAndEnableRuntimeSubset(ordered, remaining);
        }
    }

    public Optional<DataStoreProvider> findDataStoreProvider(String providerId) {
        Objects.requireNonNull(providerId, "providerId");
        String normalized = providerId.trim().toLowerCase(Locale.ROOT);
        synchronized (lock) {
            RegisteredDataStoreProvider registered = dataStoreProviders.get(normalized);
            return registered == null ? Optional.empty() : Optional.of(registered.provider());
        }
    }

    public List<DataStoreProvider> dataStoreProviders() {
        synchronized (lock) {
            return dataStoreProviders.values().stream()
                    .map(RegisteredDataStoreProvider::provider)
                    .toList();
        }
    }

    public List<PlayerRegistrationHandler> playerRegistrationHandlers() {
        synchronized (lock) {
            return registrationHandlers.stream()
                    .map(RegisteredRegistrationHandler::handler)
                    .sorted(Comparator.comparingInt(PlayerRegistrationHandler::priority).reversed())
                    .toList();
        }
    }

    /**
     * Attempts to launch a registration flow for an unregistered player using the
     * highest-priority available {@link PlayerRegistrationHandler}.
     *
     * @return {@code true} if a handler accepted and started the registration flow
     */
    public boolean openPlayerRegistration(UUID playerId, String playerName, Runnable onRegistered) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(playerName, "playerName");
        Objects.requireNonNull(onRegistered, "onRegistered");
        for (PlayerRegistrationHandler handler : playerRegistrationHandlers()) {
            try {
                if (!handler.isAvailable()) {
                    continue;
                }
                if (handler.openRegistration(playerId, playerName, onRegistered)) {
                    return true;
                }
            } catch (Exception e) {
                LOGGER.warn("PlayerRegistrationHandler {} failed for {} ({})",
                        handler.getClass().getName(), playerName, playerId, e);
            }
        }
        return false;
    }

    /**
     * Marks the module owning {@code providerId} as the active datastore
     * provider so it cannot be disabled while MailBox is using it.
     */
    public void setActiveDataStoreProvider(String providerId) {
        Objects.requireNonNull(providerId, "providerId");
        String normalized = providerId.trim().toLowerCase(Locale.ROOT);
        synchronized (lock) {
            RegisteredDataStoreProvider registered = dataStoreProviders.get(normalized);
            this.activeDataStoreModuleId = registered != null ? registered.moduleId() : null;
        }
    }

    /**
     * Atomically resolves {@code providerId} and marks its owning module as the
     * active datastore provider under the manager lock so the module cannot be
     * disabled while {@link net.sabafly.mailbox.api.storage.DataStore} creation
     * and initialization are in progress.
     */
    public Optional<DataStoreProvider> acquireDataStoreProvider(String providerId) {
        Objects.requireNonNull(providerId, "providerId");
        String normalized = providerId.trim().toLowerCase(Locale.ROOT);
        synchronized (lock) {
            RegisteredDataStoreProvider registered = dataStoreProviders.get(normalized);
            if (registered == null) {
                return Optional.empty();
            }
            ManagedModule owner = modules.get(registered.moduleId());
            if (owner == null || owner.state != ModuleState.ENABLED || owner.disabling) {
                return Optional.empty();
            }
            this.activeDataStoreModuleId = registered.moduleId();
            return Optional.of(registered.provider());
        }
    }

    /**
     * Clears the active datastore module protection (for example, if datastore
     * initialization fails after {@link #acquireDataStoreProvider(String)}).
     */
    public void clearActiveDataStoreProvider() {
        synchronized (lock) {
            this.activeDataStoreModuleId = null;
        }
    }

    private void ensureJarsDiscovered() {
        if (!jarsDiscovered) {
            discoverJarModules();
            jarsDiscovered = true;
        }
    }

    private Set<String> collectStorageModuleIds() {
        Set<String> storageIds = new LinkedHashSet<>();
        for (ManagedModule managed : modules.values()) {
            if (managed.descriptor.storageProvider()) {
                storageIds.add(managed.descriptor.id());
            }
        }
        return storageIds;
    }

    private void bootstrapStorageSubset(List<ManagedModule> ordered) {
        for (ManagedModule managed : ordered) {
            if (managed.state == ModuleState.FAILED || managed.loaded) {
                continue;
            }
            String notLoadedDep = findNotLoadedDependency(managed.descriptor);
            if (notLoadedDep != null) {
                managed.fail(new IllegalStateException(
                        "Required dependency '" + notLoadedDep + "' failed to load"));
                LOGGER.error("Storage module '{}' failed: required dependency '{}' did not load",
                        managed.descriptor.id(), notLoadedDep);
                continue;
            }
            loadStorageModule(managed);
        }

        for (ManagedModule managed : ordered) {
            if (managed.state != ModuleState.LOADED) {
                continue;
            }
            if (isEffectivelyDisabled(managed)) {
                cleanupModuleResources(managed);
                managed.state = ModuleState.DISABLED;
                LOGGER.info("Storage module '{}' is disabled in modules.yml", managed.descriptor.id());
                continue;
            }
            String missingDep = findNotEnabledDependency(managed.descriptor);
            if (missingDep != null) {
                cleanupModuleResources(managed);
                managed.state = ModuleState.DISABLED;
                LOGGER.warn("Skipping bootstrap for storage module '{}' because dependency '{}' is not enabled",
                        managed.descriptor.id(), missingDep);
                continue;
            }
            bootstrapStorageModule(managed, false);
        }

        drainPendingStorageModules();
    }

    private void loadAndEnableRuntimeSubset(List<ManagedModule> ordered, Set<String> targetIds) {
        if (targetIds.isEmpty()) {
            return;
        }
        for (ManagedModule managed : ordered) {
            if (!targetIds.contains(managed.descriptor.id())) {
                continue;
            }
            if (managed.state == ModuleState.FAILED || managed.loaded) {
                continue;
            }
            String notLoadedDep = findNotLoadedDependency(managed.descriptor);
            if (notLoadedDep != null) {
                managed.fail(new IllegalStateException(
                        "Required dependency '" + notLoadedDep + "' failed to load"));
                LOGGER.error("Module '{}' failed: required dependency '{}' did not load",
                        managed.descriptor.id(), notLoadedDep);
                continue;
            }
            loadModule(managed);
        }

        for (ManagedModule managed : ordered) {
            if (!targetIds.contains(managed.descriptor.id())) {
                continue;
            }
            if (managed.state != ModuleState.LOADED) {
                continue;
            }
            if (isEffectivelyDisabled(managed)) {
                cleanupModuleResources(managed);
                managed.state = ModuleState.DISABLED;
                LOGGER.info("Module '{}' is disabled in modules.yml", managed.descriptor.id());
                continue;
            }
            String missingDep = findNotEnabledDependency(managed.descriptor);
            if (missingDep != null) {
                cleanupModuleResources(managed);
                managed.state = ModuleState.DISABLED;
                LOGGER.warn("Skipping enable for module '{}' because dependency '{}' is not enabled",
                        managed.descriptor.id(), missingDep);
                continue;
            }
            enableModule(managed, false);
        }
    }

    @Override
    public Collection<ModuleContainer> all() {
        synchronized (lock) {
            return List.copyOf(modules.values());
        }
    }

    @Override
    public Optional<ModuleContainer> find(String id) {
        Objects.requireNonNull(id, "id");
        synchronized (lock) {
            return Optional.ofNullable(modules.get(id.toLowerCase(Locale.ROOT)));
        }
    }

    @Override
    public boolean isEnabled(String id) {
        Objects.requireNonNull(id, "id");
        synchronized (lock) {
            ManagedModule m = modules.get(id.toLowerCase(Locale.ROOT));
            return m != null && m.state == ModuleState.ENABLED && !m.disabling;
        }
    }

    @Override
    public ModuleContainer register(ModuleDescriptor descriptor, MailBoxModule module) {
        Objects.requireNonNull(descriptor, "descriptor");
        Objects.requireNonNull(module, "module");
        if (!descriptor.supportsPlatform(platform)) {
            throw new IllegalArgumentException(
                    "Module '" + descriptor.id() + "' does not support platform '" + platform + "'");
        }
        synchronized (lock) {
            if (shuttingDown) {
                throw new IllegalStateException("Cannot register module while ModuleManager is shutting down");
            }
            if (modules.containsKey(descriptor.id()) || reservedBuiltinIds.contains(descriptor.id())) {
                throw new IllegalArgumentException("Module already registered or reserved: " + descriptor.id());
            }
            ManagedModule managed = new ManagedModule(descriptor, ModuleSource.API, null, module);
            modules.put(descriptor.id(), managed);
            tryLoadAndEnableApiModule(managed);
            if (managed.loaded) {
                loadWaitingApiModules();
            }
            return managed;
        }
    }

    @Override
    public boolean enable(String id) {
        Objects.requireNonNull(id, "id");
        synchronized (lock) {
            if (shuttingDown) {
                throw new IllegalStateException("Cannot enable module while ModuleManager is shutting down");
            }
            ManagedModule managed = requireModule(id);
            if (managed.transitioning || managed.disabling) {
                throw new IllegalStateException("Module '" + managed.descriptor.id()
                        + "' is already transitioning");
            }
            if (!managed.descriptor.storageProvider() && deferRuntimeModules) {
                throw new IllegalStateException("Cannot enable non-storage module '"
                        + managed.descriptor.id() + "' before Stage 2 runtime initialization");
            }
            if (managed.descriptor.restartRequired()) {
                if (!configStore.isDisabled(managed.descriptor.id())) {
                    return false;
                }
                configStore.setDisabled(managed.descriptor.id(), false);
                LOGGER.info("Scheduled restart-required module '{}' to be enabled on next restart",
                        managed.descriptor.id());
                return true;
            }
            if (managed.state == ModuleState.ENABLED && !managed.disabling) {
                if (configStore.isDisabled(managed.descriptor.id()) || configStore.isDirty()) {
                    configStore.setDisabled(managed.descriptor.id(), false);
                }
                return false;
            }
            if (!managed.loaded) {
                if (managed.state == ModuleState.DISCOVERED && managed.source == ModuleSource.API) {
                    String notLoadedDep = findNotLoadedDependency(managed.descriptor);
                    if (notLoadedDep != null) {
                        throw new IllegalStateException("Module '" + managed.descriptor.id()
                                + "' requires dependency '" + notLoadedDep + "' to be loaded first");
                    }
                    if (managed.descriptor.storageProvider()) {
                        loadStorageModule(managed);
                    } else {
                        loadModule(managed);
                    }
                    if (!managed.loaded) {
                        throw new IllegalStateException("Module '" + managed.descriptor.id()
                                + "' failed to load", managed.failureCause);
                    }
                } else {
                    throw new IllegalStateException("Module '" + managed.descriptor.id()
                            + "' cannot be enabled because it failed to load", managed.failureCause);
                }
            }
            String notEnabledDep = findNotEnabledDependency(managed.descriptor);
            if (notEnabledDep != null) {
                throw new IllegalStateException("Module '" + managed.descriptor.id()
                        + "' requires dependency '" + notEnabledDep + "' to be enabled first");
            }
            if (managed.descriptor.storageProvider()) {
                bootstrapStorageModule(managed, true);
            } else {
                enableModule(managed, true);
            }
            configStore.setDisabled(managed.descriptor.id(), false);
            loadWaitingApiModules();
            return true;
        }
    }

    @Override
    public boolean disable(String id) {
        Objects.requireNonNull(id, "id");
        synchronized (lock) {
            ManagedModule managed = requireModule(id);
            if (managed.descriptor.required()) {
                throw new IllegalStateException("Cannot disable required module '"
                        + managed.descriptor.id() + "'");
            }
            if (managed.transitioning || managed.disabling) {
                throw new IllegalStateException("Module '" + managed.descriptor.id()
                        + "' is currently transitioning");
            }
            if (activeDataStoreModuleId != null && activeDataStoreModuleId.equals(managed.descriptor.id())) {
                throw new IllegalStateException("Cannot disable storage module '" + managed.descriptor.id()
                        + "' because it provides the active DataStore");
            }
            List<String> enabledDependents = findEnabledOrBootstrappingDependents(managed.descriptor.id());
            if (!enabledDependents.isEmpty()) {
                throw new IllegalStateException("Cannot disable module '" + managed.descriptor.id()
                        + "' while enabled or bootstrapping modules depend on it: "
                        + String.join(", ", enabledDependents));
            }
            if (managed.descriptor.restartRequired()) {
                if (configStore.isDisabled(managed.descriptor.id())) {
                    return false;
                }
                configStore.setDisabled(managed.descriptor.id(), true);
                LOGGER.info("Scheduled restart-required module '{}' to be disabled on next restart",
                        managed.descriptor.id());
                return true;
            }
            boolean wasEnabled = managed.state == ModuleState.ENABLED && !managed.disabling;
            if (wasEnabled) {
                disableModule(managed);
            } else if (managed.state == ModuleState.LOADED) {
                cleanupModuleResources(managed);
                managed.state = ModuleState.DISABLED;
            }
            configStore.setDisabled(managed.descriptor.id(), true);
            return wasEnabled;
        }
    }

    @Override
    public void reloadAll() {
        List<String> snapshot;
        synchronized (lock) {
            snapshot = new ArrayList<>(enableOrder);
        }
        for (String id : snapshot) {
            synchronized (lock) {
                ManagedModule managed = modules.get(id);
                if (managed == null || managed.state != ModuleState.ENABLED
                        || managed.disabling || managed.instance == null) {
                    continue;
                }
                try {
                    managed.instance.onReload();
                } catch (Throwable t) {
                    LOGGER.error("Failed to reload module '{}'", managed.descriptor.id(), t);
                }
            }
        }
    }

    /**
     * Disables all non-storage modules in reverse enable order while keeping
     * storage-provider modules active so the active {@code DataStore} can be
     * flushed and closed cleanly afterwards.
     */
    public void shutdownNonStorageModules() {
        synchronized (lock) {
            shuttingDown = true;
            List<String> reverseSnapshot = new ArrayList<>(enableOrder);
            Collections.reverse(reverseSnapshot);
            for (String id : reverseSnapshot) {
                ManagedModule managed = modules.get(id);
                if (managed == null || managed.descriptor.storageProvider()) {
                    continue;
                }
                if (managed.state == ModuleState.ENABLED && !managed.disabling) {
                    disableModule(managed);
                }
            }
        }
    }

    public void shutdown() {
        synchronized (lock) {
            shuttingDown = true;
            activeDataStoreModuleId = null;
            List<String> reverseSnapshot = new ArrayList<>(enableOrder);
            Collections.reverse(reverseSnapshot);
            for (String id : reverseSnapshot) {
                ManagedModule managed = modules.get(id);
                if (managed != null && managed.state == ModuleState.ENABLED && !managed.disabling) {
                    disableModule(managed);
                }
            }
            enableOrder.clear();
            for (ManagedModule managed : modules.values()) {
                cleanupModuleResources(managed);
                closeClassLoader(managed);
            }
        }
    }

    private void tryLoadAndEnableApiModule(ManagedModule managed) {
        if (!managed.descriptor.storageProvider() && deferRuntimeModules) {
            LOGGER.info("Module '{}' registered during Stage 1; deferring load until Stage 2",
                    managed.descriptor.id());
            return;
        }
        if (managed.descriptor.storageProvider()) {
            String nonStorageDep = findNonStorageDependency(managed.descriptor);
            if (nonStorageDep != null) {
                managed.fail(new IllegalStateException(
                        "Storage-provider module '" + managed.descriptor.id()
                                + "' cannot depend on non-storage module '" + nonStorageDep + "'"));
                LOGGER.error("Storage module '{}' failed: cannot depend on non-storage module '{}'",
                        managed.descriptor.id(), nonStorageDep);
                return;
            }
        }
        String notLoadedDep = findNotLoadedDependency(managed.descriptor);
        if (notLoadedDep != null) {
            LOGGER.info("Module '{}' registered and waiting for required dependency '{}' to load",
                    managed.descriptor.id(), notLoadedDep);
            return;
        }
        if (managed.descriptor.storageProvider()) {
            loadStorageModule(managed);
            if (managed.state == ModuleState.LOADED) {
                if (isEffectivelyDisabled(managed)
                        || hasUnavailableDependency(managed.descriptor)) {
                    cleanupModuleResources(managed);
                    managed.state = ModuleState.DISABLED;
                } else if (findNotEnabledDependency(managed.descriptor) == null) {
                    bootstrapStorageModule(managed, false);
                } else {
                    LOGGER.info("Storage module '{}' loaded and waiting for dependencies to finish bootstrap",
                            managed.descriptor.id());
                }
            }
            return;
        }
        loadModule(managed);
        if (managed.state == ModuleState.LOADED) {
            if (isEffectivelyDisabled(managed)
                    || findNotEnabledDependency(managed.descriptor) != null) {
                cleanupModuleResources(managed);
                managed.state = ModuleState.DISABLED;
            } else {
                enableModule(managed, false);
            }
        }
    }

    private void loadWaitingApiModules() {
        boolean progress = true;
        while (progress) {
            progress = false;
            List<ManagedModule> snapshot = new ArrayList<>(modules.values());
            for (ManagedModule candidate : snapshot) {
                if (candidate.source == ModuleSource.API
                        && candidate.state == ModuleState.DISCOVERED
                        && !candidate.loaded
                        && (candidate.descriptor.storageProvider() || !deferRuntimeModules)
                        && findNotLoadedDependency(candidate.descriptor) == null) {
                    tryLoadAndEnableApiModule(candidate);
                    if (candidate.loaded) {
                        progress = true;
                    }
                } else if (candidate.source == ModuleSource.API
                        && candidate.descriptor.storageProvider()
                        && candidate.state == ModuleState.LOADED
                        && !candidate.transitioning
                        && !isEffectivelyDisabled(candidate)
                        && !hasUnavailableDependency(candidate.descriptor)
                        && findNotEnabledDependency(candidate.descriptor) == null) {
                    bootstrapStorageModule(candidate, false);
                    progress = true;
                }
            }
        }
    }

    private void drainPendingStorageModules() {
        boolean progress = true;
        while (progress) {
            progress = false;
            List<ManagedModule> snapshot = new ArrayList<>(modules.values());
            for (ManagedModule candidate : snapshot) {
                if (!candidate.descriptor.storageProvider() || candidate.transitioning) {
                    continue;
                }
                if (candidate.state == ModuleState.DISCOVERED
                        && candidate.source == ModuleSource.API
                        && !candidate.loaded
                        && findNotLoadedDependency(candidate.descriptor) == null) {
                    tryLoadAndEnableApiModule(candidate);
                    if (candidate.loaded || candidate.state == ModuleState.ENABLED) {
                        progress = true;
                    }
                    continue;
                }
                if (candidate.state == ModuleState.LOADED && candidate.source == ModuleSource.API) {
                    if (isEffectivelyDisabled(candidate)
                            || hasUnavailableDependency(candidate.descriptor)) {
                        cleanupModuleResources(candidate);
                        candidate.state = ModuleState.DISABLED;
                        progress = true;
                    } else if (findNotEnabledDependency(candidate.descriptor) == null) {
                        bootstrapStorageModule(candidate, false);
                        progress = true;
                    }
                }
            }
        }
        for (ManagedModule remaining : modules.values()) {
            if (remaining.descriptor.storageProvider()
                    && remaining.state == ModuleState.LOADED
                    && !remaining.transitioning) {
                String missingDep = findNotEnabledDependency(remaining.descriptor);
                LOGGER.warn("Disabling storage module '{}' because dependency '{}' is not enabled",
                        remaining.descriptor.id(), missingDep);
                cleanupModuleResources(remaining);
                remaining.state = ModuleState.DISABLED;
            }
        }
    }

    private void discoverJarModules() {
        try {
            Files.createDirectories(modulesDirectory);
        } catch (IOException e) {
            LOGGER.warn("Failed to create modules directory {}", modulesDirectory, e);
            return;
        }

        List<Path> jarFiles;
        try (Stream<Path> stream = Files.list(modulesDirectory)) {
            jarFiles = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
        } catch (IOException e) {
            LOGGER.warn("Failed to scan modules directory {}", modulesDirectory, e);
            return;
        }

        for (Path jarPath : jarFiles) {
            try {
                ModuleDescriptor descriptor = ModuleManifestParser.parseFromJar(jarPath);
                if (!descriptor.supportsPlatform(platform)) {
                    LOGGER.info("Skipping module '{}' ({}) because it does not target platform '{}'",
                            descriptor.id(), jarPath.getFileName(), platform);
                    continue;
                }
                if (modules.containsKey(descriptor.id()) || reservedBuiltinIds.contains(descriptor.id())) {
                    LOGGER.warn("Skipping duplicate or reserved built-in module '{}' from {}",
                            descriptor.id(), jarPath.getFileName());
                    continue;
                }
                modules.put(descriptor.id(), new ManagedModule(descriptor, ModuleSource.JAR, jarPath, null));
            } catch (Exception e) {
                LOGGER.error("Failed to read module manifest from {}", jarPath.getFileName(), e);
            }
        }
    }

    private List<ManagedModule> resolveDependencyOrder(Set<String> scopeIds, boolean storagePhase) {
        // 1. Validate missing/disallowed hard dependencies (transitively) within scope
        propagateHardDependencyFailures(scopeIds, storagePhase);

        // 2. Build hard-dependency-only graph and detect true cycle members vs downstream dependents
        Set<String> activeIds = new LinkedHashSet<>();
        for (String id : scopeIds) {
            ManagedModule managed = modules.get(id);
            if (managed != null && managed.state != ModuleState.FAILED) {
                activeIds.add(id);
            }
        }

        Map<String, List<String>> hardAdj = new HashMap<>();
        Map<String, Integer> hardInDegree = new HashMap<>();
        for (String id : activeIds) {
            hardAdj.put(id, new ArrayList<>());
            hardInDegree.put(id, 0);
        }
        for (String id : activeIds) {
            ManagedModule managed = Objects.requireNonNull(modules.get(id));
            for (String depId : managed.descriptor.depends()) {
                if (activeIds.contains(depId)) {
                    hardAdj.get(depId).add(id);
                    hardInDegree.merge(id, 1, Integer::sum);
                }
            }
        }

        Deque<String> hardQueue = new ArrayDeque<>();
        for (String id : activeIds) {
            if (hardInDegree.get(id) == 0) {
                hardQueue.add(id);
            }
        }
        int processedCount = 0;
        while (!hardQueue.isEmpty()) {
            String currentId = hardQueue.poll();
            processedCount++;
            for (String dependentId : hardAdj.getOrDefault(currentId, List.of())) {
                if (hardInDegree.merge(dependentId, -1, Integer::sum) == 0) {
                    hardQueue.add(dependentId);
                }
            }
        }

        if (processedCount < activeIds.size()) {
            Set<String> unresolved = new LinkedHashSet<>();
            for (String id : activeIds) {
                if (hardInDegree.get(id) > 0) {
                    unresolved.add(id);
                }
            }
            Set<String> cycleMembers = findHardCycleMembers(unresolved);
            for (String id : cycleMembers) {
                ManagedModule cyclic = modules.get(id);
                if (cyclic != null && cyclic.state != ModuleState.FAILED) {
                    cyclic.fail(new IllegalStateException(
                            "Circular dependency detected involving module '" + id + "'"));
                    LOGGER.error("Module '{}' failed: circular dependency detected", id);
                }
            }
            // Downstream modules that only depend on a cyclic module fail due to their required dependency
            propagateHardDependencyFailures(scopeIds, storagePhase);
        }

        // 3. Build final acyclic graph: all hard edges + non-cycle-forming softDepends edges
        Set<String> validIds = new LinkedHashSet<>();
        Map<String, Set<String>> combinedAdj = new HashMap<>();
        Map<String, Integer> combinedInDegree = new HashMap<>();
        for (String id : scopeIds) {
            ManagedModule managed = modules.get(id);
            if (managed != null && managed.state != ModuleState.FAILED) {
                validIds.add(id);
                combinedAdj.put(id, new LinkedHashSet<>());
                combinedInDegree.put(id, 0);
            }
        }

        for (String id : validIds) {
            ManagedModule managed = Objects.requireNonNull(modules.get(id));
            for (String depId : managed.descriptor.depends()) {
                if (validIds.contains(depId) && combinedAdj.get(depId).add(id)) {
                    combinedInDegree.merge(id, 1, Integer::sum);
                }
            }
        }

        for (String id : validIds) {
            ManagedModule managed = Objects.requireNonNull(modules.get(id));
            for (String softDepId : managed.descriptor.softDepends()) {
                if (!validIds.contains(softDepId) || softDepId.equals(id)) {
                    continue;
                }
                if (combinedAdj.get(softDepId).contains(id)) {
                    continue;
                }
                // Only add soft edge (softDepId -> id) if it does not introduce a cycle
                if (!isReachable(id, softDepId, combinedAdj)) {
                    combinedAdj.get(softDepId).add(id);
                    combinedInDegree.merge(id, 1, Integer::sum);
                } else {
                    LOGGER.debug("Ignoring cyclic soft dependency '{}' -> '{}'", id, softDepId);
                }
            }
        }

        // 4. Kahn's topological sort on the guaranteed-acyclic combined graph
        Deque<String> queue = new ArrayDeque<>();
        for (String id : validIds) {
            if (combinedInDegree.get(id) == 0) {
                queue.add(id);
            }
        }
        List<ManagedModule> ordered = new ArrayList<>(validIds.size());
        while (!queue.isEmpty()) {
            String currentId = queue.poll();
            ManagedModule current = modules.get(currentId);
            if (current != null) {
                ordered.add(current);
            }
            for (String dependentId : combinedAdj.getOrDefault(currentId, Set.of())) {
                if (combinedInDegree.merge(dependentId, -1, Integer::sum) == 0) {
                    queue.add(dependentId);
                }
            }
        }
        return ordered;
    }

    private void propagateHardDependencyFailures(Set<String> scopeIds, boolean storagePhase) {
        boolean changed = true;
        while (changed) {
            changed = false;
            for (String id : scopeIds) {
                ManagedModule managed = modules.get(id);
                if (managed == null || managed.state == ModuleState.FAILED) {
                    continue;
                }
                for (String depId : managed.descriptor.depends()) {
                    ManagedModule dep = modules.get(depId);
                    if (dep == null) {
                        managed.fail(new IllegalStateException(
                                "Missing required dependency '" + depId + "' for module '"
                                        + managed.descriptor.id() + "'"));
                        LOGGER.error("Module '{}' failed: missing required dependency '{}'",
                                managed.descriptor.id(), depId);
                        changed = true;
                        break;
                    }
                    if (storagePhase && !dep.descriptor.storageProvider()) {
                        managed.fail(new IllegalStateException(
                                "Storage-provider module '" + managed.descriptor.id()
                                        + "' cannot depend on non-storage module '" + depId + "'"));
                        LOGGER.error("Storage module '{}' failed: cannot depend on non-storage module '{}'",
                                managed.descriptor.id(), depId);
                        changed = true;
                        break;
                    }
                    if (dep.state == ModuleState.FAILED) {
                        managed.fail(new IllegalStateException(
                                "Required dependency '" + depId + "' failed to load"));
                        LOGGER.error("Module '{}' failed: required dependency '{}' failed",
                                managed.descriptor.id(), depId);
                        changed = true;
                        break;
                    }
                }
            }
        }
    }

    /**
     * Uses Tarjan's strongly connected components algorithm on hard dependency
     * edges among {@code unresolved} nodes to identify exact cycle members
     * (SCC size > 1 or self-loop), distinguishing them from acyclic downstream
     * dependents.
     */
    private Set<String> findHardCycleMembers(Set<String> unresolved) {
        Map<String, Integer> indexMap = new HashMap<>();
        Map<String, Integer> lowLink = new HashMap<>();
        Set<String> onStack = new HashSet<>();
        Deque<String> stack = new ArrayDeque<>();
        Set<String> cycleMembers = new LinkedHashSet<>();
        int[] nextIndex = {0};

        for (String id : unresolved) {
            if (!indexMap.containsKey(id)) {
                tarjanDfs(id, unresolved, indexMap, lowLink, onStack, stack, cycleMembers, nextIndex);
            }
        }
        return cycleMembers;
    }

    private void tarjanDfs(
            String node,
            Set<String> unresolved,
            Map<String, Integer> indexMap,
            Map<String, Integer> lowLink,
            Set<String> onStack,
            Deque<String> stack,
            Set<String> cycleMembers,
            int[] nextIndex) {
        int idx = nextIndex[0]++;
        indexMap.put(node, idx);
        lowLink.put(node, idx);
        stack.push(node);
        onStack.add(node);

        ManagedModule managed = Objects.requireNonNull(modules.get(node));
        for (String depId : managed.descriptor.depends()) {
            if (!unresolved.contains(depId)) {
                continue;
            }
            if (!indexMap.containsKey(depId)) {
                tarjanDfs(depId, unresolved, indexMap, lowLink, onStack, stack, cycleMembers, nextIndex);
                lowLink.put(node, Math.min(lowLink.get(node), lowLink.get(depId)));
            } else if (onStack.contains(depId)) {
                lowLink.put(node, Math.min(lowLink.get(node), indexMap.get(depId)));
            }
        }

        if (lowLink.get(node).equals(indexMap.get(node))) {
            List<String> component = new ArrayList<>();
            while (true) {
                String w = stack.pop();
                onStack.remove(w);
                component.add(w);
                if (w.equals(node)) {
                    break;
                }
            }
            if (component.size() > 1) {
                cycleMembers.addAll(component);
            } else if (component.size() == 1) {
                String single = component.getFirst();
                if (Objects.requireNonNull(modules.get(single)).descriptor.depends().contains(single)) {
                    cycleMembers.add(single);
                }
            }
        }
    }

    private static boolean isReachable(String start, String target, Map<String, Set<String>> adj) {
        if (start.equals(target)) {
            return true;
        }
        Set<String> visited = new HashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        visited.add(start);
        queue.add(start);
        while (!queue.isEmpty()) {
            String cur = queue.poll();
            for (String next : adj.getOrDefault(cur, Set.of())) {
                if (next.equals(target)) {
                    return true;
                }
                if (visited.add(next)) {
                    queue.add(next);
                }
            }
        }
        return false;
    }

    private ModuleClassLoader ensureClassLoader(ManagedModule managed) throws Exception {
        if (managed.classLoader != null) {
            return managed.classLoader;
        }
        if (managed.jarPath == null) {
            throw new IllegalStateException("JAR path missing for module " + managed.descriptor.id());
        }
        List<ModuleClassLoader> depLoaders = collectDependencyLoaders(managed.descriptor);
        ModuleClassLoader classLoader = new ModuleClassLoader(
                managed.descriptor.id(),
                managed.jarPath.toUri().toURL(),
                parentClassLoader,
                depLoaders);
        managed.classLoader = classLoader;
        return classLoader;
    }

    private void instantiateModule(ManagedModule managed) throws Exception {
        if (managed.instance != null) {
            return;
        }
        ModuleClassLoader classLoader = ensureClassLoader(managed);
        Class<?> rawClass = Class.forName(managed.descriptor.mainClass(), true, classLoader);
        if (!MailBoxModule.class.isAssignableFrom(rawClass)) {
            throw new IllegalArgumentException(
                    "Main class '" + managed.descriptor.mainClass() + "' does not implement MailBoxModule");
        }
        managed.instance = (MailBoxModule) rawClass.getDeclaredConstructor().newInstance();
    }

    private void loadStorageModule(ManagedModule managed) {
        try {
            instantiateModule(managed);
            managed.loaded = true;
            managed.state = ModuleState.LOADED;
            LOGGER.info("Loaded storage module '{}' v{} ({})",
                    managed.descriptor.id(), managed.descriptor.version(), managed.source);
        } catch (Throwable t) {
            cleanupModuleResources(managed);
            managed.loaded = false;
            managed.fail(t);
            closeClassLoader(managed);
            LOGGER.error("Failed to load storage module '{}'", managed.descriptor.id(), t);
        }
    }

    private boolean bootstrapStorageModule(ManagedModule managed, boolean rethrowOnFailure) {
        if (managed.instance == null || !managed.loaded) {
            return false;
        }
        if (managed.transitioning) {
            throw new IllegalStateException("Storage module '" + managed.descriptor.id()
                    + "' is already transitioning");
        }
        BootstrapScope bootstrapScope = new BootstrapScope();
        managed.transitioning = true;
        try {
            ModuleContext<ModulePhase.Bootstrap> bootstrapContext = createBootstrapContext(managed, bootstrapScope);
            managed.failureCause = null;
            managed.instance.onBootstrap(bootstrapContext);
            managed.state = ModuleState.ENABLED;
            enableOrder.remove(managed.descriptor.id());
            enableOrder.add(managed.descriptor.id());
            LOGGER.info("Bootstrapped storage module '{}' v{}",
                    managed.descriptor.id(), managed.descriptor.version());
            return true;
        } catch (Throwable t) {
            cleanupModuleResources(managed);
            managed.fail(t);
            LOGGER.error("Failed to bootstrap storage module '{}'", managed.descriptor.id(), t);
            if (rethrowOnFailure) {
                throw new IllegalStateException(
                        "Failed to bootstrap storage module '" + managed.descriptor.id() + "': "
                                + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()),
                        t);
            }
            return false;
        } finally {
            synchronized (lock) {
                bootstrapScope.active = false;
            }
            managed.transitioning = false;
        }
    }

    private void loadModule(ManagedModule managed) {
        if (managed.transitioning) {
            throw new IllegalStateException("Module '" + managed.descriptor.id()
                    + "' is already transitioning");
        }
        managed.transitioning = true;
        try {
            instantiateModule(managed);
            managed.runtimeContext = createRuntimeContext(managed);
            managed.instance.onLoad(managed.runtimeContext);
            managed.loaded = true;
            managed.state = ModuleState.LOADED;
            LOGGER.info("Loaded module '{}' v{} ({})",
                    managed.descriptor.id(), managed.descriptor.version(), managed.source);
        } catch (Throwable t) {
            cleanupModuleResources(managed);
            managed.loaded = false;
            managed.fail(t);
            closeClassLoader(managed);
            LOGGER.error("Failed to load module '{}'", managed.descriptor.id(), t);
        } finally {
            managed.transitioning = false;
        }
    }

    private boolean enableModule(ManagedModule managed, boolean rethrowOnFailure) {
        if (managed.instance == null || !managed.loaded) {
            return false;
        }
        if (managed.transitioning) {
            throw new IllegalStateException("Module '" + managed.descriptor.id()
                    + "' is already transitioning");
        }
        managed.transitioning = true;
        try {
            if (managed.runtimeContext == null || managed.scopedEventBus == null || managed.scopedEventBus.isClosed()) {
                managed.runtimeContext = createRuntimeContext(managed);
            }
            managed.failureCause = null;
            managed.instance.onEnable(managed.runtimeContext);
            managed.state = ModuleState.ENABLED;
            enableOrder.remove(managed.descriptor.id());
            enableOrder.add(managed.descriptor.id());
            LOGGER.info("Enabled module '{}' v{}", managed.descriptor.id(), managed.descriptor.version());
            return true;
        } catch (Throwable t) {
            cleanupModuleResources(managed);
            managed.fail(t);
            LOGGER.error("Failed to enable module '{}'", managed.descriptor.id(), t);
            if (rethrowOnFailure) {
                throw new IllegalStateException(
                        "Failed to enable module '" + managed.descriptor.id() + "': "
                                + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()),
                        t);
            }
            return false;
        } finally {
            managed.transitioning = false;
        }
    }

    private void disableModule(ManagedModule managed) {
        managed.disabling = true;
        try {
            if (managed.instance != null) {
                managed.instance.onDisable();
            }
        } catch (Throwable t) {
            LOGGER.error("Error while disabling module '{}'", managed.descriptor.id(), t);
        } finally {
            cleanupModuleResources(managed);
            managed.state = ModuleState.DISABLED;
            managed.disabling = false;
            enableOrder.remove(managed.descriptor.id());
            LOGGER.info("Disabled module '{}'", managed.descriptor.id());
        }
    }

    private List<ManagedModule> orderForPlatformInit() {
        // 1. Fail modules with missing (non-reserved) or already-failed required dependencies.
        boolean changed = true;
        while (changed) {
            changed = false;
            for (ManagedModule managed : modules.values()) {
                if (managed.state == ModuleState.FAILED) {
                    continue;
                }
                for (String depId : managed.descriptor.depends()) {
                    if (depId.equals(managed.descriptor.id())) {
                        managed.fail(new IllegalStateException(
                                "Cyclic required dependency detected for module '" + managed.descriptor.id() + "'"));
                        LOGGER.error("Module '{}' failed during platform init: self-dependency",
                                managed.descriptor.id());
                        changed = true;
                        break;
                    }
                    ManagedModule dep = modules.get(depId);
                    if (dep == null) {
                        if (reservedBuiltinIds.contains(depId)) {
                            // Built-in module will be registered in a later stage.
                            continue;
                        }
                        managed.fail(new IllegalStateException(
                                "Missing required dependency '" + depId + "' for module '"
                                        + managed.descriptor.id() + "'"));
                        LOGGER.error("Module '{}' failed during platform init: missing required dependency '{}'",
                                managed.descriptor.id(), depId);
                        changed = true;
                        break;
                    }
                    if (dep.state == ModuleState.FAILED) {
                        managed.fail(new IllegalStateException(
                                "Required dependency '" + depId + "' failed"));
                        LOGGER.error("Module '{}' failed during platform init: required dependency '{}' failed",
                                managed.descriptor.id(), depId);
                        changed = true;
                        break;
                    }
                }
            }
        }

        // 2. Build hard dependency graph to detect and fail cycles before running any platform hooks.
        List<ManagedModule> candidates = new ArrayList<>();
        Map<String, Integer> hardInDegree = new HashMap<>();
        Map<String, Set<String>> hardAdj = new HashMap<>();
        for (ManagedModule managed : modules.values()) {
            if (managed.state != ModuleState.FAILED) {
                candidates.add(managed);
                hardInDegree.put(managed.descriptor.id(), 0);
                hardAdj.put(managed.descriptor.id(), new LinkedHashSet<>());
            }
        }
        Set<String> presentIds = hardInDegree.keySet();
        for (ManagedModule managed : candidates) {
            String id = managed.descriptor.id();
            for (String depId : managed.descriptor.depends()) {
                if (presentIds.contains(depId) && hardAdj.get(depId).add(id)) {
                    hardInDegree.merge(id, 1, Integer::sum);
                }
            }
        }

        Deque<String> hardQueue = new ArrayDeque<>();
        for (ManagedModule managed : candidates) {
            if (hardInDegree.get(managed.descriptor.id()) == 0) {
                hardQueue.add(managed.descriptor.id());
            }
        }
        Set<String> validIds = new LinkedHashSet<>();
        while (!hardQueue.isEmpty()) {
            String id = hardQueue.poll();
            validIds.add(id);
            for (String dependentId : hardAdj.getOrDefault(id, Set.of())) {
                if (hardInDegree.merge(dependentId, -1, Integer::sum) == 0) {
                    hardQueue.add(dependentId);
                }
            }
        }
        if (validIds.size() < candidates.size()) {
            Set<String> unresolved = new LinkedHashSet<>();
            for (ManagedModule managed : candidates) {
                if (!validIds.contains(managed.descriptor.id())) {
                    unresolved.add(managed.descriptor.id());
                }
            }
            Set<String> cycleMembers = findHardCycleMembers(unresolved);
            for (String id : unresolved) {
                ManagedModule managed = modules.get(id);
                if (managed == null) {
                    continue;
                }
                if (cycleMembers.contains(id)) {
                    managed.fail(new IllegalStateException(
                            "Cyclic required dependency detected involving module '" + id + "'"));
                    LOGGER.error("Module '{}' failed during platform init: cyclic required dependency", id);
                } else {
                    managed.fail(new IllegalStateException(
                            "Required dependency failed due to cyclic dependencies"));
                    LOGGER.error("Module '{}' failed during platform init: depends on cyclic module", id);
                }
            }
        }

        // 3. Order remaining valid modules using hard + acyclic soft dependencies.
        Map<String, Integer> inDegree = new HashMap<>();
        Map<String, Set<String>> adj = new HashMap<>();
        for (String id : validIds) {
            inDegree.put(id, 0);
            adj.put(id, new LinkedHashSet<>());
        }
        for (String id : validIds) {
            ManagedModule managed = Objects.requireNonNull(modules.get(id));
            for (String depId : managed.descriptor.depends()) {
                if (validIds.contains(depId) && adj.get(depId).add(id)) {
                    inDegree.merge(id, 1, Integer::sum);
                }
            }
        }
        for (String id : validIds) {
            ManagedModule managed = Objects.requireNonNull(modules.get(id));
            for (String softDepId : managed.descriptor.softDepends()) {
                if (validIds.contains(softDepId) && !softDepId.equals(id)
                        && !adj.get(softDepId).contains(id)
                        && !isReachable(id, softDepId, adj)) {
                    adj.get(softDepId).add(id);
                    inDegree.merge(id, 1, Integer::sum);
                }
            }
        }
        Deque<String> queue = new ArrayDeque<>();
        for (String id : validIds) {
            if (inDegree.get(id) == 0) {
                queue.add(id);
            }
        }
        List<ManagedModule> ordered = new ArrayList<>(validIds.size());
        while (!queue.isEmpty()) {
            String id = queue.poll();
            ManagedModule current = modules.get(id);
            if (current != null) {
                ordered.add(current);
            }
            for (String dependentId : adj.getOrDefault(id, Set.of())) {
                if (inDegree.merge(dependentId, -1, Integer::sum) == 0) {
                    queue.add(dependentId);
                }
            }
        }
        return ordered;
    }

    private <T> Optional<T> findPlatformExtension(Class<T> type) {
        Objects.requireNonNull(type, "type");
        synchronized (lock) {
            Object exact = platformExtensions.get(type);
            if (type.isInstance(exact)) {
                return Optional.of(type.cast(exact));
            }
            for (Object candidate : platformExtensions.values()) {
                if (type.isInstance(candidate)) {
                    return Optional.of(type.cast(candidate));
                }
            }
            return Optional.empty();
        }
    }

    @SuppressWarnings("unchecked")
    private <T> Optional<T> findScopedPlatformExtension(
            Class<T> type,
            ModuleDescriptor requester,
            List<ScopedPlatformExtension<?>> scopedExtensions) {
        Objects.requireNonNull(type, "type");
        synchronized (lock) {
            ScopedPlatformExtensionFactory<?> exactFactory = platformExtensionFactories.get(type);
            if (exactFactory != null) {
                ScopedPlatformExtension<?> created = exactFactory.create(requester);
                if (type.isInstance(created.extension())) {
                    scopedExtensions.add(created);
                    return Optional.of(type.cast(created.extension()));
                }
            }
            return findPlatformExtension(type);
        }
    }

    private ModuleContext<ModulePhase.Platform> createPlatformContext(
            ManagedModule managed,
            ScopedEventBus platformBus,
            List<ScopedPlatformExtension<?>> scopedExtensions) {
        Path dataDir = modulesDirectory.resolve(managed.descriptor.id());
        Logger moduleLogger = LoggerFactory.getLogger("MailBox/Module/" + managed.descriptor.id());
        ModulePhase.Platform phase = new ModulePhase.Platform() {
            @Override
            public <T> Optional<T> extension(Class<T> type) {
                return findScopedPlatformExtension(type, managed.descriptor, scopedExtensions);
            }
        };
        return new ModuleContextImpl<>(
                managed.descriptor,
                phase,
                platformBus,
                this,
                dataDir,
                moduleLogger,
                platform);
    }

    private ModuleContext<ModulePhase.Bootstrap> createBootstrapContext(
            ManagedModule managed, BootstrapScope bootstrapScope) {
        ScopedEventBus scoped = new ScopedEventBus(rootEventBus);
        managed.scopedEventBus = scoped;
        Path dataDir = modulesDirectory.resolve(managed.descriptor.id());
        Logger moduleLogger = LoggerFactory.getLogger("MailBox/Module/" + managed.descriptor.id());
        ModulePhase.Bootstrap phase = new ModulePhase.Bootstrap() {
            @Override
            public void registerDataStoreProvider(DataStoreProvider provider) {
                ModuleManagerImpl.this.registerDataStoreProvider(
                        managed.descriptor.id(), bootstrapScope, provider);
            }

            @Override
            public <T> Optional<T> extension(Class<T> type) {
                return findPlatformExtension(type);
            }
        };
        return new ModuleContextImpl<>(
                managed.descriptor,
                phase,
                scoped,
                this,
                dataDir,
                moduleLogger,
                platform);
    }

    private ModuleContext<ModulePhase.Runtime> createRuntimeContext(ManagedModule managed) {
        ScopedEventBus scoped = new ScopedEventBus(rootEventBus);
        managed.scopedEventBus = scoped;
        Path dataDir = modulesDirectory.resolve(managed.descriptor.id());
        Logger moduleLogger = LoggerFactory.getLogger("MailBox/Module/" + managed.descriptor.id());
        ModulePhase.Runtime phase = new ModulePhase.Runtime() {
            @Override
            public MailBoxAPI api() {
                return Objects.requireNonNull(apiSupplier.get(), "MailBoxAPI is not initialized");
            }

            @Override
            public <T> Optional<T> extension(Class<T> type) {
                return findPlatformExtension(type);
            }

            @Override
            public void registerPlayerRegistrationHandler(PlayerRegistrationHandler handler) {
                ModuleManagerImpl.this.registerPlayerRegistrationHandler(managed.descriptor.id(), scoped, handler);
            }

            @Override
            public void registerEconomyProvider(EconomyProvider provider) {
                Objects.requireNonNull(provider, "provider");
                registerRuntimeExtension(managed.descriptor.id(), scoped,
                        () -> runtimeExtensionRegistrar.registerEconomyProvider(provider));
            }

            @Override
            public void registerPlaceholderResolver(PlaceholderResolver resolver) {
                Objects.requireNonNull(resolver, "resolver");
                registerRuntimeExtension(managed.descriptor.id(), scoped,
                        () -> runtimeExtensionRegistrar.registerPlaceholderResolver(resolver));
            }

            @Override
            public void registerNotificationChannel(NotificationChannel channel) {
                Objects.requireNonNull(channel, "channel");
                registerRuntimeExtension(managed.descriptor.id(), scoped,
                        () -> runtimeExtensionRegistrar.registerNotificationChannel(channel));
            }

            @Override
            public void registerAttachmentHandler(AttachmentHandler handler) {
                Objects.requireNonNull(handler, "handler");
                registerRuntimeExtension(managed.descriptor.id(), scoped,
                        () -> runtimeExtensionRegistrar.registerAttachmentHandler(handler));
            }
        };
        return new ModuleContextImpl<>(
                managed.descriptor,
                phase,
                scoped,
                this,
                dataDir,
                moduleLogger,
                platform);
    }

    private void registerDataStoreProvider(
            String moduleId, BootstrapScope bootstrapScope, DataStoreProvider provider) {
        Objects.requireNonNull(provider, "provider");
        String rawId = Objects.requireNonNull(provider.id(), "provider.id()").trim();
        if (rawId.isEmpty()) {
            throw new IllegalArgumentException("DataStoreProvider id must not be blank");
        }
        String normalized = rawId.toLowerCase(Locale.ROOT);
        synchronized (lock) {
            if (!bootstrapScope.active) {
                throw new IllegalStateException(
                        "Cannot register DataStoreProvider outside active onBootstrap callback for module '"
                                + moduleId + "'");
            }
            String reservedOwner = BUILTIN_PROVIDER_OWNERS.get(normalized);
            if (reservedOwner != null) {
                ManagedModule owner = modules.get(moduleId);
                if (owner == null || owner.source != ModuleSource.BUILTIN || !reservedOwner.equals(moduleId)) {
                    throw new IllegalArgumentException("DataStoreProvider id '" + normalized
                            + "' is reserved for built-in module '" + reservedOwner + "'");
                }
            }
            RegisteredDataStoreProvider existing = dataStoreProviders.get(normalized);
            if (existing != null && !existing.moduleId().equals(moduleId)) {
                throw new IllegalArgumentException("DataStoreProvider '" + normalized
                        + "' is already registered by module '" + existing.moduleId() + "'");
            }
            dataStoreProviders.put(normalized, new RegisteredDataStoreProvider(moduleId, provider));
            LOGGER.info("Registered DataStoreProvider '{}' from module '{}'", normalized, moduleId);
        }
    }

    private void registerPlayerRegistrationHandler(
            String moduleId, ScopedEventBus callerScope, PlayerRegistrationHandler handler) {
        Objects.requireNonNull(handler, "handler");
        synchronized (lock) {
            ManagedModule owner = modules.get(moduleId);
            boolean activeScope = owner != null
                    && !owner.disabling
                    && owner.scopedEventBus == callerScope
                    && !callerScope.isClosed()
                    && (owner.state == ModuleState.ENABLED
                            || owner.state == ModuleState.LOADED
                            || owner.transitioning);
            if (!activeScope) {
                throw new IllegalStateException("Module '" + moduleId
                        + "' cannot register PlayerRegistrationHandler while not active");
            }
            registrationHandlers.add(new RegisteredRegistrationHandler(moduleId, handler));
            LOGGER.info("Registered PlayerRegistrationHandler (priority={}) from module '{}'",
                    handler.priority(), moduleId);
        }
    }

    private void unregisterDataStoreProviders(String moduleId) {
        dataStoreProviders.entrySet().removeIf(entry -> entry.getValue().moduleId().equals(moduleId));
    }

    private boolean isRuntimeScopeActive(@Nullable ManagedModule owner, ScopedEventBus callerScope) {
        return owner != null
                && !owner.disabling
                && !owner.cleaningUp
                && owner.scopedEventBus == callerScope
                && !callerScope.isClosed()
                && (owner.state == ModuleState.ENABLED
                        || owner.state == ModuleState.LOADED
                        || owner.transitioning);
    }

    private void registerRuntimeExtension(
            String moduleId, ScopedEventBus callerScope, Supplier<AutoCloseable> registration) {
        synchronized (lock) {
            ManagedModule owner = modules.get(moduleId);
            if (!isRuntimeScopeActive(owner, callerScope)) {
                throw new IllegalStateException("Module '" + moduleId
                        + "' cannot register runtime extensions while not active");
            }
            AutoCloseable handle = Objects.requireNonNull(
                    registration.get(), "RuntimeExtensionRegistrar returned null handle");
            // Re-verify scope in case registration callback re-entrantly disabled/closed this module.
            if (!isRuntimeScopeActive(modules.get(moduleId), callerScope)) {
                try {
                    handle.close();
                } catch (Throwable t) {
                    LOGGER.warn("Failed to close runtime extension handle after scope invalidation for module '{}'",
                            moduleId, t);
                }
                throw new IllegalStateException("Module '" + moduleId
                        + "' registration scope became inactive during extension registration");
            }
            owner.extensionCleanups.add(handle);
        }
    }

    private void unregisterRegistrationHandlers(String moduleId) {
        registrationHandlers.removeIf(entry -> entry.moduleId().equals(moduleId));
    }

    private void closeRuntimeExtensions(ManagedModule managed) {
        if (managed.extensionCleanups.isEmpty()) {
            return;
        }
        for (int i = managed.extensionCleanups.size() - 1; i >= 0; i--) {
            AutoCloseable handle = managed.extensionCleanups.get(i);
            try {
                handle.close();
            } catch (Throwable t) {
                LOGGER.warn("Failed to unregister runtime extension for module '{}'",
                        managed.descriptor.id(), t);
            }
        }
        managed.extensionCleanups.clear();
    }

    private void cleanupModuleResources(ManagedModule managed) {
        managed.cleaningUp = true;
        try {
            closeScopedEventBus(managed);
            closePlatformEventBus(managed);
            unregisterDataStoreProviders(managed.descriptor.id());
            unregisterRegistrationHandlers(managed.descriptor.id());
            closeRuntimeExtensions(managed);
        } finally {
            managed.cleaningUp = false;
        }
    }

    private static void closeScopedEventBus(ManagedModule managed) {
        if (managed.scopedEventBus != null) {
            managed.scopedEventBus.close();
            managed.scopedEventBus = null;
        }
        managed.runtimeContext = null;
    }

    private static void closePlatformEventBus(ManagedModule managed) {
        if (managed.platformEventBus != null) {
            managed.platformEventBus.close();
            managed.platformEventBus = null;
        }
    }

    private boolean isEffectivelyDisabled(ManagedModule managed) {
        if (!configStore.isDisabled(managed.descriptor.id())) {
            return false;
        }
        if (managed.descriptor.required()) {
            LOGGER.warn("Module '{}' is required and cannot be disabled; ignoring disabled setting in modules.yml",
                    managed.descriptor.id());
            return false;
        }
        return true;
    }

    private @Nullable String findNonStorageDependency(ModuleDescriptor descriptor) {
        for (String depId : descriptor.depends()) {
            ManagedModule dep = modules.get(depId);
            if (dep != null && !dep.descriptor.storageProvider()) {
                return depId;
            }
        }
        return null;
    }

    private List<ModuleClassLoader> collectDependencyLoaders(ModuleDescriptor descriptor) {
        List<ModuleClassLoader> loaders = new ArrayList<>();
        Set<String> depIds = new LinkedHashSet<>(descriptor.depends());
        depIds.addAll(descriptor.softDepends());
        for (String depId : depIds) {
            ManagedModule dep = modules.get(depId);
            if (dep != null && dep.classLoader != null) {
                loaders.add(dep.classLoader);
            }
        }
        return loaders;
    }

    private @Nullable String findNotLoadedDependency(ModuleDescriptor descriptor) {
        for (String depId : descriptor.depends()) {
            ManagedModule dep = modules.get(depId);
            if (dep == null || !dep.loaded) {
                return depId;
            }
        }
        return null;
    }

    private boolean hasUnavailableDependency(ModuleDescriptor descriptor) {
        for (String depId : descriptor.depends()) {
            ManagedModule dep = modules.get(depId);
            if (dep == null || dep.state == ModuleState.FAILED) {
                return true;
            }
            if (dep.transitioning) {
                continue;
            }
            if (dep.state == ModuleState.DISABLED || isEffectivelyDisabled(dep)) {
                return true;
            }
        }
        return false;
    }

    private @Nullable String findNotEnabledDependency(ModuleDescriptor descriptor) {
        for (String depId : descriptor.depends()) {
            ManagedModule dep = modules.get(depId);
            if (dep == null || dep.state != ModuleState.ENABLED || dep.disabling) {
                return depId;
            }
        }
        return null;
    }

    private List<String> findEnabledOrBootstrappingDependents(String moduleId) {
        List<String> dependents = new ArrayList<>();
        for (ManagedModule candidate : modules.values()) {
            boolean activeOrBootstrapping = (candidate.state == ModuleState.ENABLED && !candidate.disabling)
                    || (candidate.descriptor.storageProvider() && candidate.transitioning);
            if (activeOrBootstrapping && candidate.descriptor.depends().contains(moduleId)) {
                dependents.add(candidate.descriptor.id());
            }
        }
        return dependents;
    }

    private ManagedModule requireModule(String id) {
        ManagedModule managed = modules.get(id.toLowerCase(Locale.ROOT));
        if (managed == null) {
            throw new IllegalArgumentException("Unknown module: " + id);
        }
        return managed;
    }

    private static void closeClassLoader(ManagedModule managed) {
        if (managed.classLoader != null) {
            try {
                managed.classLoader.close();
            } catch (IOException e) {
                LOGGER.warn("Failed to close class loader for module '{}'", managed.descriptor.id(), e);
            }
            managed.classLoader = null;
        }
    }

    private static final class ManagedModule implements ModuleContainer {
        final ModuleDescriptor descriptor;
        final ModuleSource source;
        final @Nullable Path jarPath;
        @Nullable MailBoxModule instance;
        @Nullable ModuleClassLoader classLoader;
        @Nullable ScopedEventBus platformEventBus;
        @Nullable ScopedEventBus scopedEventBus;
        @Nullable ModuleContext<ModulePhase.Runtime> runtimeContext;
        final List<AutoCloseable> extensionCleanups = new ArrayList<>();
        boolean platformInitialized;
        boolean loaded;
        boolean transitioning;
        boolean disabling;
        boolean cleaningUp;
        ModuleState state = ModuleState.DISCOVERED;
        @Nullable Throwable failureCause;

        ManagedModule(
                ModuleDescriptor descriptor,
                ModuleSource source,
                @Nullable Path jarPath,
                @Nullable MailBoxModule instance) {
            this.descriptor = descriptor;
            this.source = source;
            this.jarPath = jarPath;
            this.instance = instance;
        }

        void fail(Throwable cause) {
            this.state = ModuleState.FAILED;
            this.failureCause = cause;
        }

        @Override
        public ModuleDescriptor descriptor() {
            return descriptor;
        }

        @Override
        public Optional<MailBoxModule> module() {
            return Optional.ofNullable(instance);
        }

        @Override
        public ModuleState state() {
            return state;
        }

        @Override
        public ModuleSource source() {
            return source;
        }

        @Override
        public @Nullable Throwable failureCause() {
            return failureCause;
        }
    }

    private record RegisteredDataStoreProvider(String moduleId, DataStoreProvider provider) {
    }

    private record RegisteredRegistrationHandler(String moduleId, PlayerRegistrationHandler handler) {
    }

    private static final class BootstrapScope {
        boolean active = true;
    }

    private static final class ModuleContextImpl<P extends ModulePhase> implements ModuleContext<P> {
        private final ModuleDescriptor descriptor;
        private final P phase;
        private final EventBus events;
        private final ModuleManager modules;
        private final Path dataDirectory;
        private final Logger logger;
        private final String platform;

        ModuleContextImpl(
                ModuleDescriptor descriptor,
                P phase,
                EventBus events,
                ModuleManager modules,
                Path dataDirectory,
                Logger logger,
                String platform) {
            this.descriptor = descriptor;
            this.phase = phase;
            this.events = events;
            this.modules = modules;
            this.dataDirectory = dataDirectory;
            this.logger = logger;
            this.platform = platform;
        }

        @Override
        public ModuleDescriptor descriptor() {
            return descriptor;
        }

        @Override
        public P phase() {
            return phase;
        }

        @Override
        public EventBus events() {
            return events;
        }

        @Override
        public ModuleManager modules() {
            return modules;
        }

        @Override
        public Path dataDirectory() {
            return dataDirectory;
        }

        @Override
        public Logger logger() {
            return logger;
        }

        @Override
        public String platform() {
            return platform;
        }
    }
}
