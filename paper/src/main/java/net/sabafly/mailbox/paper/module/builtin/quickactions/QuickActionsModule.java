package net.sabafly.mailbox.paper.module.builtin.quickactions;

import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import io.papermc.paper.registry.event.RegistryEvents;
import io.papermc.paper.registry.keys.DialogKeys;
import io.papermc.paper.registry.keys.tags.DialogTagKeys;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import net.sabafly.mailbox.api.module.ModulePhase;
import net.sabafly.mailbox.api.paper.PaperBootstrapExtension;
import net.sabafly.mailbox.common.configuration.ConfigLoader;
import org.jspecify.annotations.NullMarked;

import java.util.List;
import java.util.Objects;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;

/**
 * Built-in Paper module that registers the MailBox dialog menu and attaches it
 * to Minecraft's Quick Actions / Pause Screen dialog tags during
 * {@link #onPlatformInit(ModuleContext)}.
 */
@NullMarked
@SuppressWarnings("UnstableApiUsage")
public final class QuickActionsModule implements MailBoxModule {

    public static final String ID = "quick-actions";
    public static final Key CONTENT_DIALOG_KEY = Key.key("mailbox:mail_menu");

    private final ConfigLoader config;

    public QuickActionsModule(ConfigLoader config) {
        this.config = Objects.requireNonNull(config, "config");
    }

    public static ModuleDescriptor descriptor(String version, List<String> authors) {
        return ModuleDescriptor.builder(ID, "Quick Actions", version)
                .description("Built-in Paper dialog menu for Quick Actions and Pause Screen shortcuts")
                .authors(authors)
                .platforms(List.of("paper"))
                .restartRequired(true)
                .build();
    }

    @Override
    public void onPlatformInit(ModuleContext<ModulePhase.Platform> context) {
        context.phase().extension(PaperBootstrapExtension.class).ifPresent(ext -> {
            var lifecycle = ext.lifecycleManager();
            lifecycle.registerEventHandler(RegistryEvents.DIALOG.compose()
                    .newHandler(event -> event.registry().register(
                            DialogKeys.create(CONTENT_DIALOG_KEY),
                            builder -> builder.type(DialogType.multiAction(List.of(
                                            ActionButton.builder(miniMessage().deserialize(
                                                            config.localeManager().messages().inboxButton))
                                                    .action(DialogAction.staticAction(
                                                            ClickEvent.runCommand("/mailbox:mail inbox")))
                                                    .tooltip(miniMessage().deserialize(
                                                            config.localeManager().messages().inboxTooltip))
                                                    .build(),
                                            ActionButton.builder(miniMessage().deserialize(
                                                            config.localeManager().messages().sendMailButton))
                                                    .action(DialogAction.staticAction(
                                                            ClickEvent.runCommand("/mailbox:sendmail")))
                                                    .tooltip(miniMessage().deserialize(
                                                            config.localeManager().messages().sendMailTooltip))
                                                    .build()))
                                    .exitAction(ActionButton.builder(Component.translatable("gui.back")).build())
                                    .columns(1)
                                    .build())
                                    .base(DialogBase.builder(miniMessage().deserialize(
                                                    config.localeManager().messages().mailMenuTitle))
                                            .build()))));

            if (config.config().enableQuickAction) {
                lifecycle.registerEventHandler(LifecycleEvents.TAGS
                        .postFlatten(RegistryKey.DIALOG)
                        .newHandler(event -> event.registrar().addToTag(
                                DialogTagKeys.QUICK_ACTIONS,
                                List.of(DialogKeys.create(CONTENT_DIALOG_KEY)))));
            }
            if (config.config().enableGameMenuShortcut) {
                lifecycle.registerEventHandler(LifecycleEvents.TAGS
                        .postFlatten(RegistryKey.DIALOG)
                        .newHandler(event -> event.registrar().addToTag(
                                DialogTagKeys.PAUSE_SCREEN_ADDITIONS,
                                List.of(DialogKeys.create(CONTENT_DIALOG_KEY)))));
            }
        });
    }
}
