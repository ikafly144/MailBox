package net.sabafly.mailbox.paper.module;

import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.extension.EconomyProvider;
import net.sabafly.mailbox.api.extension.MailNotification;
import net.sabafly.mailbox.api.extension.NotificationChannel;
import net.sabafly.mailbox.api.extension.PlaceholderResolver;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import net.sabafly.mailbox.api.module.ModulePhase;
import net.sabafly.mailbox.common.event.EventBusImpl;
import net.sabafly.mailbox.common.module.ModuleManagerImpl;
import net.sabafly.mailbox.paper.commands.MailCommands;
import net.sabafly.mailbox.paper.configuration.ConfigLoader;
import net.sabafly.mailbox.paper.module.builtin.commands.CommandsModule;
import net.sabafly.mailbox.paper.module.builtin.quickactions.QuickActionsModule;
import net.sabafly.mailbox.paper.module.extension.ApiExtensionBridge;
import net.sabafly.mailbox.paper.module.extension.ModuleExtensions;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BootstrapModulesTest {

    @TempDir
    Path tempDir;

    @Test
    void quickActionsModuleDescriptorAndGracefulLifecycleWithoutPaperBootstrap() {
        ConfigLoader config = new ConfigLoader(tempDir);
        config.reload();

        ModuleDescriptor desc = QuickActionsModule.descriptor("2.0.0", List.of("ikafly144"));
        assertEquals(QuickActionsModule.ID, desc.id());
        assertTrue(desc.supportsPlatform("paper"));
        assertFalse(desc.supportsPlatform("velocity"));

        ModuleManagerImpl manager = new ModuleManagerImpl(
                tempDir.resolve("modules"),
                tempDir.resolve("modules.yml"),
                "paper",
                () -> mock(MailBoxAPI.class),
                new EventBusImpl(),
                getClass().getClassLoader());
        manager.registerBuiltin(desc, new QuickActionsModule(config));

        manager.runPlatformInit();
        manager.loadAndEnableAll();
        assertTrue(manager.isEnabled(QuickActionsModule.ID));
    }

    @Test
    void commandsModuleDescriptorAndFallbackEnableLifecycle() {
        ModuleDescriptor desc = CommandsModule.descriptor("2.0.0", List.of("ikafly144"));
        assertEquals(CommandsModule.ID, desc.id());
        assertTrue(desc.supportsPlatform("paper"));
        assertFalse(desc.supportsPlatform("velocity"));

        ModuleManagerImpl manager = new ModuleManagerImpl(
                tempDir.resolve("modules"),
                tempDir.resolve("modules.yml"),
                "paper",
                () -> mock(MailBoxAPI.class),
                new EventBusImpl(),
                getClass().getClassLoader());

        CommandsModule commandsModule = new CommandsModule();
        MailCommands mailCommands = mock(MailCommands.class);
        commandsModule.bindCommandsSupplier(() -> mailCommands);
        manager.registerBuiltin(desc, commandsModule);

        // Without PaperBootstrapExtension, onPlatformInit is a no-op and onEnable falls back to registerCommands()
        manager.runPlatformInit();
        verify(mailCommands, never()).registerCommands();

        manager.loadAndEnableAll();
        assertTrue(manager.isEnabled(CommandsModule.ID));
        verify(mailCommands, times(1)).registerCommands();

        assertTrue(manager.disable(CommandsModule.ID));
        assertFalse(manager.isEnabled(CommandsModule.ID));
    }

    @Test
    void apiExtensionBridgeRegistersAndCleansUpExtensions() {
        ModuleExtensions extensions = new ModuleExtensions();
        ModuleManagerImpl manager = new ModuleManagerImpl(
                tempDir.resolve("modules"),
                tempDir.resolve("modules.yml"),
                "paper",
                () -> mock(MailBoxAPI.class),
                new EventBusImpl(),
                getClass().getClassLoader());
        manager.setRuntimeExtensionRegistrar(new ApiExtensionBridge(extensions));

        UUID playerId = UUID.randomUUID();
        AtomicBoolean sent = new AtomicBoolean(false);

        manager.registerBuiltin(
                ModuleDescriptor.builder("api-ext-test", "API Ext Test", "1.0.0").build(),
                new MailBoxModule() {
                    @Override
                    public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
                        context.phase().registerEconomyProvider(new EconomyProvider() {
                            @Override
                            public String namespace() {
                                return "custom";
                            }

                            @Override
                            public boolean isAvailable() {
                                return true;
                            }

                            @Override
                            public String defaultCurrency() {
                                return "gems";
                            }

                            @Override
                            public Set<String> currencies() {
                                return Set.of("gems");
                            }

                            @Override
                            public String currencyNamePlural(String currency) {
                                return "Gems";
                            }

                            @Override
                            public String format(BigDecimal amount, String currency) {
                                return amount + " Gems";
                            }

                            @Override
                            public boolean has(UUID id, BigDecimal amount, String currency) {
                                return id.equals(playerId);
                            }

                            @Override
                            public boolean withdraw(UUID id, BigDecimal amount, String currency) {
                                return true;
                            }

                            @Override
                            public boolean deposit(UUID id, BigDecimal amount, String currency) {
                                return true;
                            }
                        });
                        context.phase().registerPlaceholderResolver(new PlaceholderResolver() {
                            @Override
                            public String id() {
                                return "api-ph";
                            }

                            @Override
                            public String resolve(UUID id, String text) {
                                return text.replace("%uuid%", id.toString());
                            }
                        });
                        context.phase().registerNotificationChannel(new NotificationChannel() {
                            @Override
                            public String id() {
                                return "api-chan";
                            }

                            @Override
                            public Component displayName() {
                                return Component.text("API Channel");
                            }

                            @Override
                            public boolean isAvailable() {
                                return true;
                            }

                            @Override
                            public void send(UUID id, MailNotification notification) {
                                if (id.equals(playerId)) {
                                    sent.set(true);
                                }
                            }
                        });
                    }
                });

        manager.loadAndEnableAll();
        assertTrue(extensions.hasAvailableEconomy());
        assertTrue(extensions.economyByNamespace("custom").isPresent());
        assertTrue(extensions.hasAvailablePlaceholderResolver());
        OfflinePlayer offlinePlayer = mock(OfflinePlayer.class);
        when(offlinePlayer.getUniqueId()).thenReturn(playerId);
        assertEquals("hi " + playerId, extensions.resolvePlaceholders(offlinePlayer, "hi %uuid%"));

        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(playerId);
        extensions.notificationChannel("api-chan").orElseThrow().send(
                player,
                new net.sabafly.mailbox.paper.notification.MailNotification(
                        net.sabafly.mailbox.paper.notification.NotificationKind.NEW_MAIL, 1, false));
        assertTrue(sent.get());

        // Disable module -> all bridged extensions are automatically unregistered
        manager.disable("api-ext-test");
        assertFalse(extensions.hasAvailableEconomy());
        assertFalse(extensions.hasAvailablePlaceholderResolver());
        assertTrue(extensions.notificationChannel("api-chan").isEmpty());
    }
}
