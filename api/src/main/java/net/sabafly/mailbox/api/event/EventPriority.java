package net.sabafly.mailbox.api.event;

/**
 * Execution order for listeners registered on {@link EventBus}. Listeners with
 * lower priority values run first; {@link #MONITOR} listeners run last and
 * should observe the outcome without mutating cancellation state.
 */
public enum EventPriority {
    LOWEST,
    LOW,
    NORMAL,
    HIGH,
    HIGHEST,
    MONITOR
}
