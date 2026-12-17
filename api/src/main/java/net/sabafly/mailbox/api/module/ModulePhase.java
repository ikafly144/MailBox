package net.sabafly.mailbox.api.module;

import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.service.PlayerRegistrationHandler;
import net.sabafly.mailbox.api.storage.DataStoreProvider;

/**
 * Lifecycle phase capability exposed by a {@link ModuleContext}.
 *
 * <p>Modules receive a {@link Bootstrap} phase context during Stage 1 startup
 * (before {@link MailBoxAPI} and the active {@link net.sabafly.mailbox.api.storage.DataStore}
 * are initialized), and a {@link Runtime} phase context during Stage 2 startup
 * once core services are available.
 */
public sealed interface ModulePhase permits ModulePhase.Bootstrap, ModulePhase.Runtime {

    /**
     * Stage 1 bootstrap phase capabilities, available to storage-provider modules
     * before {@link MailBoxAPI} is initialized.
     */
    non-sealed interface Bootstrap extends ModulePhase {

        /**
         * Registers a {@link DataStoreProvider} supplied by this module.
         * Registered providers are automatically unregistered when this module is
         * disabled or fails to load.
         *
         * @param provider datastore provider to register
         */
        void registerDataStoreProvider(DataStoreProvider provider);
    }

    /**
     * Stage 2 runtime phase capabilities, available once {@link MailBoxAPI} and
     * the configured {@link net.sabafly.mailbox.api.storage.DataStore} are initialized.
     */
    non-sealed interface Runtime extends ModulePhase {

        /**
         * @return root MailBox API instance
         */
        MailBoxAPI api();

        /**
         * Registers a {@link PlayerRegistrationHandler} supplied by this module.
         * Registered handlers are automatically unregistered when this module is
         * disabled or fails to load.
         *
         * @param handler registration handler to register
         */
        default void registerPlayerRegistrationHandler(PlayerRegistrationHandler handler) {
            throw new UnsupportedOperationException("PlayerRegistrationHandler registration is not supported in this runtime");
        }
    }
}
