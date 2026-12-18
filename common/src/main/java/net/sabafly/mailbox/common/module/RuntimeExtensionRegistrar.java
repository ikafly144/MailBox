package net.sabafly.mailbox.common.module;

import net.sabafly.mailbox.api.extension.AttachmentHandler;
import net.sabafly.mailbox.api.extension.EconomyProvider;
import net.sabafly.mailbox.api.extension.NotificationChannel;
import net.sabafly.mailbox.api.extension.PlaceholderResolver;
import org.jspecify.annotations.NullMarked;

/**
 * Host-provided hook backing {@link net.sabafly.mailbox.api.module.ModulePhase.Runtime}
 * extension registration methods. Each registration returns an {@link AutoCloseable}
 * handle that {@link ModuleManagerImpl} closes automatically when the owning module
 * is disabled or fails to load/enable.
 */
@NullMarked
public interface RuntimeExtensionRegistrar {

    RuntimeExtensionRegistrar UNSUPPORTED = new RuntimeExtensionRegistrar() {
    };

    default AutoCloseable registerEconomyProvider(EconomyProvider provider) {
        throw new UnsupportedOperationException(
                "EconomyProvider registration is not supported in this runtime");
    }

    default AutoCloseable registerPlaceholderResolver(PlaceholderResolver resolver) {
        throw new UnsupportedOperationException(
                "PlaceholderResolver registration is not supported in this runtime");
    }

    default AutoCloseable registerNotificationChannel(NotificationChannel channel) {
        throw new UnsupportedOperationException(
                "NotificationChannel registration is not supported in this runtime");
    }

    default AutoCloseable registerAttachmentHandler(AttachmentHandler handler) {
        throw new UnsupportedOperationException(
                "AttachmentHandler registration is not supported in this runtime");
    }
}
