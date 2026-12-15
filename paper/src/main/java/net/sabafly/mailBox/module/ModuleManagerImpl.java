package net.sabafly.mailBox.module;

import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.event.EventBus;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContainer;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import net.sabafly.mailbox.api.module.ModuleManager;
import net.sabafly.mailbox.api.module.ModuleSource;
import net.sabafly.mailbox.api.module.ModuleState;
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
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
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

    private final Path modulesDirectory;
    private final ModuleConfigStore configStore;
    private final String platform;
    private final Supplier<MailBoxAPI> apiSupplier;
    private final EventBus rootEventBus;
    private final ClassLoader parentClassLoader;

    private final Object lock = new Object();
    private final Map<String, ManagedModule> modules = new LinkedHashMap<>();
    private final List<String> enableOrder = new ArrayList<>();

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

    public void registerBuiltin(ModuleDescriptor descriptor, MailBoxModule module) {
        Objects.requireNonNull(descriptor, "descriptor");
        Objects.requireNonNull(module, "module");
        synchronized (lock) {
            if (modules.containsKey(descriptor.id())) {
                throw new IllegalArgumentException("Duplicate module id: " + descriptor.id());
            }
            modules.put(descriptor.id(), new ManagedModule(descriptor, ModuleSource.BUILTIN, null, module));
        }
    }

    public void loadAndEnableAll() {
        synchronized (lock) {
            discoverJarModules();
            List<ManagedModule> ordered = resolveDependencyOrder();

            for (ManagedModule managed : ordered) {
                if (managed.state == ModuleState.FAILED) {
                    continue;
                }
                loadModule(managed);
            }

            for (ManagedModule managed : ordered) {
                if (managed.state != ModuleState.LOADED) {
                    continue;
                }
                if (configStore.isDisabled(managed.descriptor.id())) {
                    managed.state = ModuleState.DISABLED;
                    LOGGER.info("Module '{}' is disabled in modules.yml", managed.descriptor.id());
                    continue;
                }
                String missingDep = findNotEnabledDependency(managed.descriptor);
                if (missingDep != null) {
                    managed.state = ModuleState.DISABLED;
                    LOGGER.warn("Skipping enable for module '{}' because dependency '{}' is not enabled",
                            managed.descriptor.id(), missingDep);
                    continue;
                }
                enableModule(managed);
            }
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
            return m != null && m.state == ModuleState.ENABLED;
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
            if (modules.containsKey(descriptor.id())) {
                throw new IllegalArgumentException("Module already registered: " + descriptor.id());
            }
            ManagedModule managed = new ManagedModule(descriptor, ModuleSource.API, null, module);
            modules.put(descriptor.id(), managed);
            loadModule(managed);
            if (managed.state == ModuleState.LOADED) {
                if (configStore.isDisabled(descriptor.id())) {
                    managed.state = ModuleState.DISABLED;
                } else if (findNotEnabledDependency(descriptor) != null) {
                    managed.state = ModuleState.DISABLED;
                } else {
                    enableModule(managed);
                }
            }
            return managed;
        }
    }

    @Override
    public boolean enable(String id) {
        Objects.requireNonNull(id, "id");
        synchronized (lock) {
            ManagedModule managed = requireModule(id);
            if (managed.state == ModuleState.ENABLED) {
                return false;
            }
            if (managed.instance == null) {
                throw new IllegalStateException("Module '" + managed.descriptor.id()
                        + "' cannot be enabled because it failed to load");
            }
            String notEnabledDep = findNotEnabledDependency(managed.descriptor);
            if (notEnabledDep != null) {
                throw new IllegalStateException("Module '" + managed.descriptor.id()
                        + "' requires dependency '" + notEnabledDep + "' to be enabled first");
            }
            configStore.setDisabled(managed.descriptor.id(), false);
            return enableModule(managed);
        }
    }

    @Override
    public boolean disable(String id) {
        Objects.requireNonNull(id, "id");
        synchronized (lock) {
            ManagedModule managed = requireModule(id);
            List<String> enabledDependents = findEnabledDependents(managed.descriptor.id());
            if (!enabledDependents.isEmpty()) {
                throw new IllegalStateException("Cannot disable module '" + managed.descriptor.id()
                        + "' while enabled modules depend on it: " + String.join(", ", enabledDependents));
            }
            configStore.setDisabled(managed.descriptor.id(), true);
            if (managed.state != ModuleState.ENABLED) {
                if (managed.state == ModuleState.LOADED) {
                    managed.state = ModuleState.DISABLED;
                }
                return false;
            }
            disableModule(managed);
            return true;
        }
    }

    @Override
    public void reloadAll() {
        List<ManagedModule> snapshot;
        synchronized (lock) {
            snapshot = new ArrayList<>(enableOrder.size());
            for (String id : enableOrder) {
                ManagedModule m = modules.get(id);
                if (m != null && m.state == ModuleState.ENABLED && m.instance != null) {
                    snapshot.add(m);
                }
            }
        }
        for (ManagedModule managed : snapshot) {
            try {
                Objects.requireNonNull(managed.instance).onReload();
            } catch (Throwable t) {
                LOGGER.error("Failed to reload module '{}'", managed.descriptor.id(), t);
            }
        }
    }

    public void shutdown() {
        synchronized (lock) {
            for (int i = enableOrder.size() - 1; i >= 0; i--) {
                ManagedModule managed = modules.get(enableOrder.get(i));
                if (managed != null && managed.state == ModuleState.ENABLED) {
                    disableModule(managed);
                }
            }
            enableOrder.clear();
            for (ManagedModule managed : modules.values()) {
                closeClassLoader(managed);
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
                if (modules.containsKey(descriptor.id())) {
                    LOGGER.warn("Skipping duplicate module '{}' from {}",
                            descriptor.id(), jarPath.getFileName());
                    continue;
                }
                modules.put(descriptor.id(), new ManagedModule(descriptor, ModuleSource.JAR, jarPath, null));
            } catch (Exception e) {
                LOGGER.error("Failed to read module manifest from {}", jarPath.getFileName(), e);
            }
        }
    }

    private List<ManagedModule> resolveDependencyOrder() {
        // 1. Validate missing hard dependencies (transitively)
        boolean changed = true;
        while (changed) {
            changed = false;
            for (ManagedModule managed : modules.values()) {
                if (managed.state == ModuleState.FAILED) {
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

        // 2. Kahn's algorithm on remaining non-failed modules
        Map<String, Integer> inDegree = new HashMap<>();
        Map<String, List<String>> adjacency = new HashMap<>();
        for (ManagedModule managed : modules.values()) {
            if (managed.state == ModuleState.FAILED) {
                continue;
            }
            inDegree.put(managed.descriptor.id(), 0);
            adjacency.put(managed.descriptor.id(), new ArrayList<>());
        }

        for (ManagedModule managed : modules.values()) {
            if (managed.state == ModuleState.FAILED) {
                continue;
            }
            Set<String> edges = new LinkedHashSet<>(managed.descriptor.depends());
            for (String soft : managed.descriptor.softDepends()) {
                if (inDegree.containsKey(soft)) {
                    edges.add(soft);
                }
            }
            for (String depId : edges) {
                if (inDegree.containsKey(depId)) {
                    adjacency.get(depId).add(managed.descriptor.id());
                    inDegree.merge(managed.descriptor.id(), 1, Integer::sum);
                }
            }
        }

        Deque<String> queue = new ArrayDeque<>();
        for (ManagedModule managed : modules.values()) {
            String id = managed.descriptor.id();
            if (inDegree.getOrDefault(id, -1) == 0) {
                queue.add(id);
            }
        }

        List<ManagedModule> ordered = new ArrayList<>();
        while (!queue.isEmpty()) {
            String currentId = queue.poll();
            ManagedModule current = modules.get(currentId);
            if (current != null) {
                ordered.add(current);
            }
            for (String dependentId : adjacency.getOrDefault(currentId, List.of())) {
                int remaining = inDegree.merge(dependentId, -1, Integer::sum);
                if (remaining == 0) {
                    queue.add(dependentId);
                }
            }
        }

        // 3. Any remaining nodes with inDegree > 0 are part of a cycle
        for (Map.Entry<String, Integer> entry : inDegree.entrySet()) {
            if (entry.getValue() > 0) {
                ManagedModule cyclic = modules.get(entry.getKey());
                if (cyclic != null && cyclic.state != ModuleState.FAILED) {
                    cyclic.fail(new IllegalStateException(
                            "Circular dependency detected involving module '" + entry.getKey() + "'"));
                    LOGGER.error("Module '{}' failed: circular dependency detected", entry.getKey());
                }
            }
        }

        return ordered;
    }

    private void loadModule(ManagedModule managed) {
        try {
            if (managed.instance == null) {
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
                Class<?> rawClass = Class.forName(managed.descriptor.mainClass(), true, classLoader);
                if (!MailBoxModule.class.isAssignableFrom(rawClass)) {
                    throw new IllegalArgumentException(
                            "Main class '" + managed.descriptor.mainClass() + "' does not implement MailBoxModule");
                }
                managed.instance = (MailBoxModule) rawClass.getDeclaredConstructor().newInstance();
            }
            managed.context = createContext(managed);
            managed.instance.onLoad(managed.context);
            managed.state = ModuleState.LOADED;
            LOGGER.info("Loaded module '{}' v{} ({})",
                    managed.descriptor.id(), managed.descriptor.version(), managed.source);
        } catch (Throwable t) {
            managed.fail(t);
            closeClassLoader(managed);
            LOGGER.error("Failed to load module '{}'", managed.descriptor.id(), t);
        }
    }

    private boolean enableModule(ManagedModule managed) {
        if (managed.instance == null) {
            return false;
        }
        try {
            if (managed.context == null) {
                managed.context = createContext(managed);
            }
            managed.failureCause = null;
            managed.instance.onEnable(managed.context);
            managed.state = ModuleState.ENABLED;
            enableOrder.remove(managed.descriptor.id());
            enableOrder.add(managed.descriptor.id());
            LOGGER.info("Enabled module '{}' v{}", managed.descriptor.id(), managed.descriptor.version());
            return true;
        } catch (Throwable t) {
            if (managed.scopedEventBus != null) {
                managed.scopedEventBus.unsubscribeAll();
            }
            managed.fail(t);
            LOGGER.error("Failed to enable module '{}'", managed.descriptor.id(), t);
            return false;
        }
    }

    private void disableModule(ManagedModule managed) {
        try {
            if (managed.instance != null) {
                managed.instance.onDisable();
            }
        } catch (Throwable t) {
            LOGGER.error("Error while disabling module '{}'", managed.descriptor.id(), t);
        } finally {
            if (managed.scopedEventBus != null) {
                managed.scopedEventBus.unsubscribeAll();
            }
            managed.state = ModuleState.DISABLED;
            enableOrder.remove(managed.descriptor.id());
            LOGGER.info("Disabled module '{}'", managed.descriptor.id());
        }
    }

    private ModuleContext createContext(ManagedModule managed) {
        ScopedEventBus scoped = new ScopedEventBus(rootEventBus);
        managed.scopedEventBus = scoped;
        Path dataDir = modulesDirectory.resolve(managed.descriptor.id());
        Logger moduleLogger = LoggerFactory.getLogger("MailBox/Module/" + managed.descriptor.id());
        return new ModuleContextImpl(
                managed.descriptor,
                apiSupplier,
                scoped,
                this,
                dataDir,
                moduleLogger,
                platform);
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

    private @Nullable String findNotEnabledDependency(ModuleDescriptor descriptor) {
        for (String depId : descriptor.depends()) {
            ManagedModule dep = modules.get(depId);
            if (dep == null || dep.state != ModuleState.ENABLED) {
                return depId;
            }
        }
        return null;
    }

    private List<String> findEnabledDependents(String moduleId) {
        List<String> dependents = new ArrayList<>();
        for (ManagedModule candidate : modules.values()) {
            if (candidate.state == ModuleState.ENABLED && candidate.descriptor.depends().contains(moduleId)) {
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
        @Nullable ScopedEventBus scopedEventBus;
        @Nullable ModuleContext context;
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

    private static final class ModuleContextImpl implements ModuleContext {
        private final ModuleDescriptor descriptor;
        private final Supplier<MailBoxAPI> apiSupplier;
        private final EventBus events;
        private final ModuleManager modules;
        private final Path dataDirectory;
        private final Logger logger;
        private final String platform;

        ModuleContextImpl(
                ModuleDescriptor descriptor,
                Supplier<MailBoxAPI> apiSupplier,
                EventBus events,
                ModuleManager modules,
                Path dataDirectory,
                Logger logger,
                String platform) {
            this.descriptor = descriptor;
            this.apiSupplier = apiSupplier;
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
        public MailBoxAPI api() {
            return Objects.requireNonNull(apiSupplier.get(), "MailBoxAPI is not initialized");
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
