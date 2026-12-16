package net.sabafly.mailbox.api.storage;

/**
 * Factory SPI registered by storage-provider modules to supply a {@link DataStore}
 * implementation identified by {@link #id()}.
 */
public interface DataStoreProvider {

    /**
     * Unique, case-insensitive provider identifier matched against
     * {@code storage.provider} in {@code config.yml} (e.g. {@code "h2"},
     * {@code "mysql"}).
     *
     * @return non-blank provider identifier
     */
    String id();

    /**
     * Creates a new, uninitialized {@link DataStore} instance.
     * The caller will invoke {@link DataStore#initialize()} before use.
     *
     * @return new {@link DataStore} instance
     */
    DataStore create();
}
