package net.sabafly.mailbox.common.schedule;

import org.jspecify.annotations.NullMarked;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Platform-independent task scheduling SPI used by {@link ScheduleManager} and
 * other {@code mailbox-common} services.
 */
@NullMarked
public interface PlatformScheduler {

    /**
     * Schedules a recurring asynchronous task at a fixed rate.
     */
    ScheduledHandle scheduleAtFixedRate(Runnable task, long initialDelay, long period, TimeUnit unit);

    /**
     * Runs a one-shot task asynchronously on the platform's async scheduler.
     */
    void runAsyncNow(Runnable task);

    /**
     * Runs a task synchronously on the thread owning the specified online player.
     * If the player is no longer online, the task may be skipped.
     */
    void runForPlayerSync(UUID playerId, Runnable task);

    /**
     * Returns whether this scheduler actually executes recurring tasks registered via
     * {@link #scheduleAtFixedRate(Runnable, long, long, TimeUnit)}.
     */
    default boolean supportsScheduledTasks() {
        return true;
    }

    /**
     * Headless no-op scheduler suitable for non-scheduled or test environments.
     */
    static PlatformScheduler noOp() {
        return new PlatformScheduler() {
            @Override
            public boolean supportsScheduledTasks() {
                return false;
            }

            @Override
            public ScheduledHandle scheduleAtFixedRate(Runnable task, long initialDelay, long period, TimeUnit unit) {
                return () -> {
                };
            }

            @Override
            public void runAsyncNow(Runnable task) {
                task.run();
            }

            @Override
            public void runForPlayerSync(UUID playerId, Runnable task) {
                task.run();
            }
        };
    }
}
