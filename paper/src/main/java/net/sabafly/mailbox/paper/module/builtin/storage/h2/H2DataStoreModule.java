package net.sabafly.mailbox.paper.module.builtin.storage.h2;

import net.sabafly.mailbox.common.storage.h2.H2DataStoreConfig;
import net.sabafly.mailbox.common.storage.h2.H2DataStore;

import net.sabafly.mailbox.common.configuration.LegacyConfigMigrator;
import net.sabafly.mailbox.paper.database.ItemCodec;
import net.sabafly.mailbox.paper.database.UserConverter;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import net.sabafly.mailbox.api.module.ModulePhase;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.api.storage.DataStoreProvider;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;

/**
 * Built-in storage-provider module supplying the local H2 {@link DataStore}.
 */
@NullMarked
public final class H2DataStoreModule implements MailBoxModule {

    public static final String MODULE_ID = "h2-datastore";

    private final LegacyConfigMigrator legacyMigrator;
    private final Executor ioExecutor;
    private volatile @Nullable Path dataDirectory;
    private volatile H2DataStoreConfig config = new H2DataStoreConfig();

    public H2DataStoreModule(LegacyConfigMigrator legacyMigrator, Executor ioExecutor) {
        this.legacyMigrator = Objects.requireNonNull(legacyMigrator, "legacyMigrator");
        this.ioExecutor = Objects.requireNonNull(ioExecutor, "ioExecutor");
    }

    public static ModuleDescriptor descriptor(String version, List<String> authors) {
        return ModuleDescriptor.builder(MODULE_ID, "H2 DataStore", version)
                .description("Built-in local H2 file datastore backend")
                .authors(authors)
                .platform("paper")
                .storageProvider(true)
                .build();
    }

    @Override
    public void onBootstrap(ModuleContext<ModulePhase.Bootstrap> context) {
        Path dir = context.dataDirectory();
        this.dataDirectory = dir;
        this.config = H2DataStoreConfig.loadOrMigrate(dir.resolve("config.yml"), legacyMigrator);

        context.phase().registerDataStoreProvider(new DataStoreProvider() {
            @Override
            public String id() {
                return H2DataStore.PROVIDER_ID;
            }

            @Override
            public DataStore create() {
                return new H2DataStore(dir, () -> config, ioExecutor, UserConverter.codec(), ItemCodec.BUKKIT::fallbackPreviewBytes);
            }
        });
    }

    @Override
    public void onReload() {
        Path dir = this.dataDirectory;
        if (dir != null) {
            this.config = H2DataStoreConfig.loadOrCreate(dir.resolve("config.yml"));
        }
    }

    @Override
    public void onDisable() {
        this.dataDirectory = null;
    }

    public H2DataStoreConfig config() {
        return config;
    }
}
