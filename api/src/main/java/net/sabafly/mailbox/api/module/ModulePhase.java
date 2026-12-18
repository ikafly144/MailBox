package net.sabafly.mailbox.api.module;

import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.extension.AttachmentHandler;
import net.sabafly.mailbox.api.extension.EconomyProvider;
import net.sabafly.mailbox.api.extension.NotificationChannel;
import net.sabafly.mailbox.api.extension.PlaceholderResolver;
import net.sabafly.mailbox.api.service.PlayerRegistrationHandler;
import net.sabafly.mailbox.api.storage.DataStoreProvider;

import java.util.Optional;

/**
 * Lifecycle phase capability exposed by a {@link ModuleContext}.
 *
 * <p>Modules may participate in up to three distinct phases:</p>
 * <ul>
 *     <li>{@link Platform}: host platform pre-initialization (for example Paper's
 *         {@code PluginBootstrap#bootstrap} before server registries freeze)</li>
 *     <li>{@link Bootstrap}: MailBox Stage 1 storage-provider bootstrap (before
 *         {@link MailBoxAPI} and the active {@link net.sabafly.mailbox.api.storage.DataStore}
 *         are initialized)</li>
 *     <li>{@link Runtime}: MailBox Stage 2 runtime initialization once core services
 *         are available</li>
 * </ul>
 */
public sealed interface ModulePhase permits ModulePhase.Platform, ModulePhase.Bootstrap, ModulePhase.Runtime {

    /**
     * Looks up a platform-specific extension object registered for this phase
     * (for example {@code PaperBootstrapExtension} on Paper).
     *
     * @param type expected extension class
     * @param <T>  extension type
     * @return optional extension instance
     */
    default <T> Optional<T> extension(Class<T> type) {
        return Optional.empty();
    }

    /**
     * Host platform pre-initialization phase, invoked before MailBox's storage
     * and runtime phases (for example during Paper's {@code PluginBootstrap#bootstrap}).
     */
    non-sealed interface Platform extends ModulePhase {
    }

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
            throw new UnsupportedOperationException(
                    "PlayerRegistrationHandler registration is not supported in this runtime");
        }

        /**
         * Registers a platform-independent {@link EconomyProvider} scoped to this
         * module's lifecycle.
         *
         * @param provider economy provider to register
         */
        default void registerEconomyProvider(EconomyProvider provider) {
            throw new UnsupportedOperationException(
                    "EconomyProvider registration is not supported in this runtime");
        }

        /**
         * Registers a platform-independent {@link PlaceholderResolver} scoped to
         * this module's lifecycle.
         *
         * @param resolver placeholder resolver to register
         */
        default void registerPlaceholderResolver(PlaceholderResolver resolver) {
            throw new UnsupportedOperationException(
                    "PlaceholderResolver registration is not supported in this runtime");
        }

        /**
         * Registers a platform-independent {@link NotificationChannel} scoped to
         * this module's lifecycle.
         *
         * @param channel notification channel to register
         */
        default void registerNotificationChannel(NotificationChannel channel) {
            throw new UnsupportedOperationException(
                    "NotificationChannel registration is not supported in this runtime");
        }

        /**
         * Registers a platform-independent {@link AttachmentHandler} scoped to
         * this module's lifecycle.
         *
         * @param handler attachment handler to register
         */
        default void registerAttachmentHandler(AttachmentHandler handler) {
            throw new UnsupportedOperationException(
                    "AttachmentHandler registration is not supported in this runtime");
        }
    }
}
