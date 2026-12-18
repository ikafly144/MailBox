package net.sabafly.mailbox.api.paper;

import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import io.papermc.paper.plugin.lifecycle.event.LifecycleEventManager;
import org.jspecify.annotations.NullMarked;

/**
 * Paper platform extension exposed through
 * {@link net.sabafly.mailbox.api.module.ModulePhase#extension(Class)} during
 * {@link net.sabafly.mailbox.api.module.MailBoxModule#onPlatformInit}.
 *
 * <p>Allows Paper-targeted modules to register Paper lifecycle handlers
 * (such as dialogs, registry tags, or Brigadier commands) before server
 * registries freeze.</p>
 */
@NullMarked
@SuppressWarnings("UnstableApiUsage")
public interface PaperBootstrapExtension {

    /**
     * @return Paper's {@link BootstrapContext} for the MailBox plugin
     */
    BootstrapContext context();

    /**
     * @return Paper's bootstrap {@link LifecycleEventManager}
     */
    default LifecycleEventManager<BootstrapContext> lifecycleManager() {
        return context().getLifecycleManager();
    }
}
