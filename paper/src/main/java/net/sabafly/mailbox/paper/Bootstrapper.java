package net.sabafly.mailbox.paper;

import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import io.papermc.paper.plugin.bootstrap.PluginBootstrap;
import io.papermc.paper.plugin.bootstrap.PluginProviderContext;
import net.sabafly.mailbox.api.paper.PaperBootstrapExtension;
import net.sabafly.mailbox.common.configuration.ConfigLoader;
import net.sabafly.mailbox.paper.module.ScopedPaperBootstrapExtension;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

@SuppressWarnings({ "UnstableApiUsage", "unused" })
public final class Bootstrapper implements PluginBootstrap {

    private PaperMailBoxCore core;

    @Override
    public void bootstrap(@NotNull BootstrapContext context) {
        ConfigLoader config = new ConfigLoader(context.getDataDirectory());
        config.reload();

        this.core = new PaperMailBoxCore(
                config,
                context.getDataDirectory(),
                context.getPluginMeta().getVersion(),
                context.getPluginMeta().getAuthors());

        // Stage 0: host platform pre-initialization orchestrated by common.MailBox.
        this.core.initPlatform(manager -> manager.registerScopedPlatformExtension(
                PaperBootstrapExtension.class,
                ScopedPaperBootstrapExtension.factory(context)));
    }

    @Override
    public @NotNull JavaPlugin createPlugin(@NotNull PluginProviderContext context) {
        return new MailBoxPaper(this.core);
    }
}
