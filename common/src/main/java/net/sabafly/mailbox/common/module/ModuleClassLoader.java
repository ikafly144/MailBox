package net.sabafly.mailbox.common.module;

import org.jspecify.annotations.NullMarked;

import java.net.URL;
import java.net.URLClassLoader;
import java.util.List;
import java.util.Objects;

/**
 * Isolated per-module {@link URLClassLoader} with parent-first delegation and
 * explicit class visibility into declared dependency modules.
 */
@NullMarked
public final class ModuleClassLoader extends URLClassLoader {

    static {
        ClassLoader.registerAsParallelCapable();
    }

    private final String moduleId;
    private final List<ModuleClassLoader> dependencies;

    public ModuleClassLoader(
            String moduleId,
            URL jarUrl,
            ClassLoader parent,
            List<ModuleClassLoader> dependencies) {
        super("MailBox-Module-" + Objects.requireNonNull(moduleId, "moduleId"),
                new URL[] { Objects.requireNonNull(jarUrl, "jarUrl") },
                Objects.requireNonNull(parent, "parent"));
        this.moduleId = moduleId;
        this.dependencies = List.copyOf(Objects.requireNonNull(dependencies, "dependencies"));
    }

    public String moduleId() {
        return moduleId;
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        try {
            return super.loadClass(name, resolve);
        } catch (ClassNotFoundException original) {
            for (ModuleClassLoader dep : dependencies) {
                try {
                    Class<?> found = dep.loadClassFromSelfOrDependencies(name, resolve);
                    if (found != null) {
                        return found;
                    }
                } catch (ClassNotFoundException ignored) {
                }
            }
            throw original;
        }
    }

    private Class<?> loadClassFromSelfOrDependencies(String name, boolean resolve) throws ClassNotFoundException {
        synchronized (getClassLoadingLock(name)) {
            Class<?> loaded = findLoadedClass(name);
            if (loaded == null) {
                try {
                    loaded = findClass(name);
                } catch (ClassNotFoundException e) {
                    for (ModuleClassLoader dep : dependencies) {
                        try {
                            loaded = dep.loadClassFromSelfOrDependencies(name, resolve);
                            if (loaded != null) {
                                break;
                            }
                        } catch (ClassNotFoundException ignored) {
                        }
                    }
                    if (loaded == null) {
                        throw e;
                    }
                }
            }
            if (resolve) {
                resolveClass(loaded);
            }
            return loaded;
        }
    }
}
