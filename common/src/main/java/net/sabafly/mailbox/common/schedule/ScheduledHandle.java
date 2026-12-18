package net.sabafly.mailbox.common.schedule;

import org.jspecify.annotations.NullMarked;

/**
 * Cancellable handle returned by {@link PlatformScheduler#scheduleAtFixedRate}.
 */
@NullMarked
@FunctionalInterface
public interface ScheduledHandle {

    void cancel();
}
