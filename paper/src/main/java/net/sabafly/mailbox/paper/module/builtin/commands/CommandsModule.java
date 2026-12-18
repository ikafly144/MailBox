package net.sabafly.mailbox.paper.module.builtin.commands;

import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import net.sabafly.mailbox.api.module.ModulePhase;
import net.sabafly.mailbox.api.paper.PaperBootstrapExtension;
import net.sabafly.mailbox.paper.commands.MailCommands;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Built-in Paper module owning MailBox's Brigadier command tree registration.
 *
 * <p>Registers a {@link LifecycleEvents#COMMANDS} handler during
 * {@link #onPlatformInit(ModuleContext)} via {@link PaperBootstrapExtension},
 * and binds the active {@link MailCommands} instance in
 * {@link #onEnable(ModuleContext)} once core services are ready.</p>
 */
@NullMarked
@SuppressWarnings("UnstableApiUsage")
public final class CommandsModule implements MailBoxModule {

    public static final String ID = "commands";

    private volatile @Nullable Supplier<MailCommands> commandsSupplier;
    private volatile @Nullable MailCommands activeCommands;
    private volatile boolean registeredInBootstrap;

    public static ModuleDescriptor descriptor(String version, List<String> authors) {
        return ModuleDescriptor.builder(ID, "Commands", version)
                .description("Built-in Paper Brigadier command registration for MailBox")
                .authors(authors)
                .platforms(List.of("paper"))
                .required(true)
                .build();
    }

    public void bindCommandsSupplier(Supplier<MailCommands> commandsSupplier) {
        this.commandsSupplier = Objects.requireNonNull(commandsSupplier, "commandsSupplier");
    }

    @Override
    public void onPlatformInit(ModuleContext<ModulePhase.Platform> context) {
        context.phase().extension(PaperBootstrapExtension.class).ifPresent(ext -> {
            ext.lifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
                MailCommands commands = this.activeCommands;
                if (commands != null) {
                    commands.run(event);
                }
            });
            this.registeredInBootstrap = true;
        });
    }

    @Override
    public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
        Supplier<MailCommands> supplier = this.commandsSupplier;
        if (supplier == null) {
            context.logger().warn("CommandsModule enabled without a bound MailCommands supplier");
            return;
        }
        MailCommands commands = Objects.requireNonNull(supplier.get(), "MailCommands supplier returned null");
        this.activeCommands = commands;
        if (!registeredInBootstrap) {
            commands.registerCommands();
        }
    }

    @Override
    public void onDisable() {
        this.activeCommands = null;
    }
}
