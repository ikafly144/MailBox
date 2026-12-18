package net.sabafly.mailbox.common.module.builtin.storage.mysql;

import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import net.sabafly.mailbox.api.module.ModulePhase;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.api.storage.DataStoreProvider;
import net.sabafly.mailbox.common.configuration.LegacyConfigMigrator;
import net.sabafly.mailbox.common.storage.UserCodec;
import net.sabafly.mailbox.common.storage.mysql.MySqlDataStore;
import net.sabafly.mailbox.common.storage.mysql.MySqlDataStoreConfig;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * Built-in storage-provider module supplying the MySQL {@link DataStore}.
 */
@NullMarked
public final class MySqlDataStoreModule implements MailBoxModule {

    public static final String MODULE_ID = "mysql-datastore";

    private final LegacyConfigMigrator legacyMigrator;
    private final Executor ioExecutor;
    private final UserCodec userCodec;
    private final Supplier<byte[]> fallbackPreviewBytesSupplier;
    private volatile @Nullable Path dataDirectory;
    private volatile MySqlDataStoreConfig config = new MySqlDataStoreConfig();

    public MySqlDataStoreModule(LegacyConfigMigrator legacyMigrator, Executor ioExecutor) {
        this(legacyMigrator, ioExecutor, UserCodec.platformIndependent(), () -> new byte[0]);
    }

    public MySqlDataStoreModule(
            LegacyConfigMigrator legacyMigrator,
            Executor ioExecutor,
            UserCodec userCodec,
            Supplier<byte[]> fallbackPreviewBytesSupplier) {
        this.legacyMigrator = Objects.requireNonNull(legacyMigrator, "legacyMigrator");
        this.ioExecutor = Objects.requireNonNull(ioExecutor, "ioExecutor");
        this.userCodec = Objects.requireNonNull(userCodec, "userCodec");
        this.fallbackPreviewBytesSupplier = Objects.requireNonNull(
                fallbackPreviewBytesSupplier, "fallbackPreviewBytesSupplier");
    }

    public static ModuleDescriptor descriptor(String version, List<String> authors) {
        return ModuleDescriptor.builder(MODULE_ID, "MySQL DataStore", version)
                .description("Built-in MySQL datastore backend")
                .authors(authors)
                .storageProvider(true)
                .build();
    }

    @Override
    public void onBootstrap(ModuleContext<ModulePhase.Bootstrap> context) {
        Path dir = context.dataDirectory();
        this.dataDirectory = dir;
        this.config = MySqlDataStoreConfig.loadOrMigrate(dir.resolve("config.yml"), legacyMigrator);

        context.phase().registerDataStoreProvider(new DataStoreProvider() {
            @Override
            public String id() {
                return MySqlDataStore.PROVIDER_ID;
            }

            @Override
            public DataStore create() {
                return new MySqlDataStore(() -> config, ioExecutor, userCodec, fallbackPreviewBytesSupplier);
            }
        });
    }

    @Override
    public void onReload() {
        Path dir = this.dataDirectory;
        if (dir != null) {
            this.config = MySqlDataStoreConfig.loadOrCreate(dir.resolve("config.yml"));
        }
    }

    @Override
    public void onDisable() {
        this.dataDirectory = null;
    }

    public MySqlDataStoreConfig config() {
        return config;
    }
}
