package net.sabafly.mailbox.api.module;

import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.event.EventBus;
import org.slf4j.Logger;

import java.nio.file.Path;

/**
 * Runtime context injected into a {@link MailBoxModule}.
 */
public interface ModuleContext {

    /**
     * @return descriptor metadata for this module
     */
    ModuleDescriptor descriptor();

    /**
     * @return root MailBox API instance
     */
    MailBoxAPI api();

    /**
     * @return module-scoped event bus; subscriptions created through this bus
     *         are automatically unsubscribed when the module is disabled
     */
    EventBus events();

    /**
     * @return module manager for querying other modules
     */
    ModuleManager modules();

    /**
     * @return dedicated data directory for this module
     *         (e.g. {@code modules/<id>/})
     */
    Path dataDirectory();

    /**
     * @return SLF4J logger scoped to this module
     */
    Logger logger();

    /**
     * @return lowercase platform identifier (e.g. {@code "paper"},
     *         {@code "fabric"})
     */
    String platform();
}
