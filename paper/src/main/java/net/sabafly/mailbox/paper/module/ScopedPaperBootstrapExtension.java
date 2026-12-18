package net.sabafly.mailbox.paper.module;

import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import io.papermc.paper.plugin.lifecycle.event.LifecycleEventManager;
import net.sabafly.mailbox.api.paper.PaperBootstrapExtension;
import net.sabafly.mailbox.common.module.ModuleManagerImpl;
import org.jspecify.annotations.NullMarked;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Transactional {@link PaperBootstrapExtension} factory that buffers Paper
 * {@link LifecycleEventManager#registerEventHandler} calls during a module's
 * {@code onPlatformInit} and commits them to Paper only if the hook succeeds.
 * If the module throws during {@code onPlatformInit}, buffered registrations
 * are discarded so failed modules cannot leave active Paper lifecycle handlers.
 */
@NullMarked
@SuppressWarnings("UnstableApiUsage")
public final class ScopedPaperBootstrapExtension {

    private ScopedPaperBootstrapExtension() {
    }

    public static ModuleManagerImpl.ScopedPlatformExtensionFactory<PaperBootstrapExtension> factory(
            BootstrapContext context) {
        Objects.requireNonNull(context, "context");
        return _ -> createScoped(context);
    }

    static ModuleManagerImpl.ScopedPlatformExtension<PaperBootstrapExtension> createScoped(
            BootstrapContext realContext) {
        List<Runnable> deferredRegistrations = new ArrayList<>();
        LifecycleEventManager<BootstrapContext> realLifecycle = realContext.getLifecycleManager();

        @SuppressWarnings("unchecked")
        LifecycleEventManager<BootstrapContext> bufferedLifecycle =
                (LifecycleEventManager<BootstrapContext>) Proxy.newProxyInstance(
                        LifecycleEventManager.class.getClassLoader(),
                        new Class<?>[] { LifecycleEventManager.class },
                        (_, method, args) -> {
                            if ("registerEventHandler".equals(method.getName())) {
                                Object[] copiedArgs = args == null ? null : args.clone();
                                deferredRegistrations.add(() -> invokeUnwrapped(method, realLifecycle, copiedArgs));
                                return null;
                            }
                            return invokeUnwrapped(method, realLifecycle, args);
                        });

        BootstrapContext bufferedContext = (BootstrapContext) Proxy.newProxyInstance(
                BootstrapContext.class.getClassLoader(),
                new Class<?>[] { BootstrapContext.class },
                (_, method, args) -> {
                    if ("getLifecycleManager".equals(method.getName()) && (args == null || args.length == 0)) {
                        return bufferedLifecycle;
                    }
                    return invokeUnwrapped(method, realContext, args);
                });

        PaperBootstrapExtension extension = new PaperBootstrapExtension() {
            @Override
            public BootstrapContext context() {
                return bufferedContext;
            }

            @Override
            public LifecycleEventManager<BootstrapContext> lifecycleManager() {
                return bufferedLifecycle;
            }
        };

        Runnable onCommit = () -> {
            List<Runnable> toCommit = List.copyOf(deferredRegistrations);
            deferredRegistrations.clear();
            for (Runnable action : toCommit) {
                action.run();
            }
        };
        Runnable onRollback = deferredRegistrations::clear;

        return new ModuleManagerImpl.ScopedPlatformExtension<>(extension, onCommit, onRollback);
    }

    private static Object invokeUnwrapped(
            java.lang.reflect.Method method, Object target, Object[] args) {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getTargetException();
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            if (cause instanceof Error err) {
                throw err;
            }
            throw new IllegalStateException("Failed to invoke " + method.getName(), cause);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Cannot access " + method.getName(), e);
        }
    }
}
