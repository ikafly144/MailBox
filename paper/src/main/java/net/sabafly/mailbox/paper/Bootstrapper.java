package net.sabafly.mailbox.paper;

import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import io.papermc.paper.plugin.bootstrap.PluginBootstrap;
import io.papermc.paper.plugin.bootstrap.PluginProviderContext;
import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.api.paper.PaperBootstrapExtension;
import net.sabafly.mailbox.common.event.EventBusImpl;
import net.sabafly.mailbox.common.module.ModuleManagerImpl;
import net.sabafly.mailbox.common.module.builtin.storage.h2.H2DataStoreModule;
import net.sabafly.mailbox.common.module.builtin.storage.mysql.MySqlDataStoreModule;
import net.sabafly.mailbox.common.configuration.ConfigLoader;
import net.sabafly.mailbox.paper.module.ScopedPaperBootstrapExtension;
import net.sabafly.mailbox.paper.module.builtin.attachments.BuiltinAttachmentsModule;
import net.sabafly.mailbox.paper.module.builtin.commands.CommandsModule;
import net.sabafly.mailbox.paper.module.builtin.packetevents.PacketEventsModule;
import net.sabafly.mailbox.paper.module.builtin.placeholderapi.PlaceholderApiModule;
import net.sabafly.mailbox.paper.module.builtin.quickactions.QuickActionsModule;
import net.sabafly.mailbox.paper.module.builtin.registration.RegistrationWizardModule;
import net.sabafly.mailbox.paper.module.builtin.vault.VaultModule;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

import java.util.List;

@SuppressWarnings({ "UnstableApiUsage", "unused" })
public final class Bootstrapper implements PluginBootstrap {

    public static final @NotNull Key CONTENT_DIALOG_KEY = QuickActionsModule.CONTENT_DIALOG_KEY;

    private ConfigLoader config;
    private EventBusImpl eventBus;
    private ModuleManagerImpl moduleManager;
    private CommandsModule commandsModule;

    @Override
    public void bootstrap(@NotNull BootstrapContext context) {
        this.config = new ConfigLoader(context.getDataDirectory());
        config.reload();

        this.eventBus = new EventBusImpl();
        this.moduleManager = new ModuleManagerImpl(
                context.getDataDirectory().resolve("modules"),
                context.getDataDirectory().resolve("modules.yml"),
                "paper",
                () -> {
                    throw new IllegalStateException("MailBoxAPI is not initialized");
                },
                this.eventBus,
                getClass().getClassLoader());

        this.moduleManager.registerScopedPlatformExtension(
                PaperBootstrapExtension.class, ScopedPaperBootstrapExtension.factory(context));

        // Reserve Stage 1 & Stage 2 built-in IDs before Stage 0 JAR discovery.
        this.moduleManager.reserveBuiltinIds(List.of(
                H2DataStoreModule.MODULE_ID,
                MySqlDataStoreModule.MODULE_ID,
                BuiltinAttachmentsModule.ID,
                RegistrationWizardModule.ID,
                VaultModule.ID,
                PlaceholderApiModule.ID,
                PacketEventsModule.ID));

        String pluginVersion = context.getPluginMeta().getVersion();
        List<String> pluginAuthors = context.getPluginMeta().getAuthors();

        this.commandsModule = new CommandsModule();
        this.moduleManager.registerBuiltin(
                QuickActionsModule.descriptor(pluginVersion, pluginAuthors),
                new QuickActionsModule(this.config));
        this.moduleManager.registerBuiltin(
                CommandsModule.descriptor(pluginVersion, pluginAuthors),
                this.commandsModule);

        // Stage 0: host platform pre-initialization (Paper dialogs, tags, Brigadier commands, external JAR hooks).
        this.moduleManager.runPlatformInit();
    }

    @Override
    public @NotNull JavaPlugin createPlugin(@NotNull PluginProviderContext context) {
        return new MailBoxPaper(config, eventBus, moduleManager, commandsModule);
    }
}
