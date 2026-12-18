package net.sabafly.mailbox.paper.module.builtin.registration;

import net.sabafly.mailbox.paper.ui.core.ScreenNavigator;
import net.sabafly.mailbox.paper.ui.core.UiManager;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import net.sabafly.mailbox.api.module.ModulePhase;
import net.sabafly.mailbox.api.service.PlayerRegistrationHandler;
import net.sabafly.mailbox.api.service.UserService;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Built-in module that registers a default Paper Dialog registration wizard
 * via {@link ModulePhase.Runtime#registerPlayerRegistrationHandler}.
 *
 * <p>Server operators or external modules can disable this module or register
 * a higher-priority {@link PlayerRegistrationHandler} to replace the default
 * registration flow.</p>
 */
@NullMarked
public final class RegistrationWizardModule implements MailBoxModule {

    public static final String ID = "registration-wizard";

    private final UiManager uiManager;

    public RegistrationWizardModule(UiManager uiManager) {
        this.uiManager = Objects.requireNonNull(uiManager, "uiManager");
    }

    public static ModuleDescriptor descriptor(String version, List<String> authors) {
        return ModuleDescriptor.builder(ID, "Registration Wizard", version)
                .description("Provides a built-in Paper Dialog registration wizard for unregistered players")
                .authors(authors)
                .platforms(List.of("paper"))
                .build();
    }

    @Override
    public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
        UserService userService = context.phase().api().users();
        context.phase().registerPlayerRegistrationHandler(new PlayerRegistrationHandler() {
            @Override
            public boolean openRegistration(UUID playerId, String playerName, Runnable onRegistered) {
                Player player = Bukkit.getServer() != null ? Bukkit.getPlayer(playerId) : null;
                if (player == null || !player.isOnline()) {
                    return false;
                }
                ScreenNavigator navigator = uiManager.navigator(player);
                navigator.openRoot(new RegistrationWizardDialogScreen(player, navigator, userService, onRegistered));
                return true;
            }
        });
    }
}
