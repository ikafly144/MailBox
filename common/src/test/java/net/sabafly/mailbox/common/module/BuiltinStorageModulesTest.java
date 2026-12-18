package net.sabafly.mailbox.common.module;

import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.api.storage.DataStoreProvider;
import net.sabafly.mailbox.common.configuration.LegacyConfigMigrator;
import net.sabafly.mailbox.common.event.EventBusImpl;
import net.sabafly.mailbox.common.module.builtin.storage.h2.H2DataStoreModule;
import net.sabafly.mailbox.common.module.builtin.storage.mysql.MySqlDataStoreModule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class BuiltinStorageModulesTest {

    @Test
    void storageModulesSupportMultiplePlatformsAndBootstrapWithoutBukkit(@TempDir Path tempDir) {
        ModuleDescriptor h2Desc = H2DataStoreModule.descriptor("1.0.0", List.of("tester"));
        ModuleDescriptor mysqlDesc = MySqlDataStoreModule.descriptor("1.0.0", List.of("tester"));

        assertTrue(h2Desc.supportsPlatform("paper"));
        assertTrue(h2Desc.supportsPlatform("velocity"));
        assertTrue(mysqlDesc.supportsPlatform("paper"));
        assertTrue(mysqlDesc.supportsPlatform("velocity"));

        EventBusImpl eventBus = new EventBusImpl();
        MailBoxAPI api = mock(MailBoxAPI.class);
        ModuleManagerImpl manager = new ModuleManagerImpl(
                tempDir.resolve("modules"),
                tempDir.resolve("modules.yml"),
                "velocity",
                () -> api,
                eventBus,
                getClass().getClassLoader());

        manager.registerBuiltin(h2Desc, new H2DataStoreModule(LegacyConfigMigrator.NO_OP, Runnable::run));
        manager.registerBuiltin(mysqlDesc, new MySqlDataStoreModule(LegacyConfigMigrator.NO_OP, Runnable::run));
        manager.loadAndEnableStorageModules();

        DataStoreProvider h2Provider = manager.acquireDataStoreProvider("h2").orElseThrow();
        DataStore store = h2Provider.create();
        try {
            store.initialize().join();
            assertEquals("h2", store.id());
        } finally {
            store.close();
            manager.clearActiveDataStoreProvider();
            manager.shutdown();
        }
    }
}
