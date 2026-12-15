package net.sabafly.mailbox.api.module;

import org.jspecify.annotations.Nullable;

import java.util.Optional;

/**
 * Runtime handle representing a registered or discovered MailBox module.
 */
public interface ModuleContainer {

    /**
     * @return immutable metadata describing this module
     */
    ModuleDescriptor descriptor();

    /**
     * @return instantiated module, or empty if instantiation failed or was
     *         skipped
     */
    Optional<MailBoxModule> module();

    /**
     * @return current lifecycle state of this module
     */
    ModuleState state();

    /**
     * @return origin from which this module was loaded
     */
    ModuleSource source();

    /**
     * @return failure cause if {@link #state()} is {@link ModuleState#FAILED},
     *         otherwise {@code null}
     */
    @Nullable Throwable failureCause();
}
