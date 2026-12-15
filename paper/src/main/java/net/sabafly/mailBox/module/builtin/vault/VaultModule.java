package net.sabafly.mailBox.module.builtin.vault;

import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.registry.data.dialog.ActionButton;
import net.kyori.adventure.text.Component;
import net.milkbowl.vault.economy.Economy;
import net.sabafly.mailBox.MailBox;
import net.sabafly.mailBox.mail.attachments.VaultValueAttachment;
import net.sabafly.mailBox.module.extension.AttachmentCommandContributor;
import net.sabafly.mailBox.module.extension.AttachmentUiContributor;
import net.sabafly.mailBox.module.extension.ExtensionRegistration;
import net.sabafly.mailBox.module.extension.ModuleExtensions;
import net.sabafly.mailBox.module.extension.ResolvedCurrency;
import net.sabafly.mailBox.ui.dialog.DialogBuilderHelper;
import net.sabafly.mailBox.ui.dialog.TextInputDialogScreen;
import net.sabafly.mailBox.utils.ThreadUtils;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;

/**
 * Built-in module that hooks into Vault for economy support and contributes
 * currency attachment UI &amp; command extensions.
 */
@SuppressWarnings("UnstableApiUsage")
@NullMarked
public final class VaultModule implements MailBoxModule {

    public static final String ID = "vault";

    private final MailBox plugin;
    private final ModuleExtensions extensions;
    private final Object stateLock = new Object();
    private boolean active;
    private @Nullable ExtensionRegistration economyRegistration;
    private @Nullable ExtensionRegistration uiRegistration;
    private @Nullable ExtensionRegistration commandRegistration;

    public VaultModule(MailBox plugin, ModuleExtensions extensions) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.extensions = Objects.requireNonNull(extensions, "extensions");
    }

    public static ModuleDescriptor descriptor(String version, List<String> authors) {
        return ModuleDescriptor.builder(ID, "Vault Integration", version)
                .description("Provides economy support via Vault")
                .authors(authors)
                .platforms(List.of("paper"))
                .build();
    }

    @Override
    public void onLoad(ModuleContext context) {
        synchronized (stateLock) {
            if (commandRegistration == null) {
                commandRegistration = extensions.registerAttachmentCommandContributor(new CurrencyCommandContributor());
            }
        }
    }

    @Override
    public void onEnable(ModuleContext context) {
        synchronized (stateLock) {
            active = true;
        }
        ThreadUtils.runSync(() -> {
            synchronized (stateLock) {
                if (!active) {
                    return;
                }
            }
            if (plugin.getServer().getPluginManager().getPlugin("Vault") == null) {
                return;
            }
            context.logger().info("Vault found! Enabling support for it.");
            RegisteredServiceProvider<Economy> registration =
                    plugin.getServer().getServicesManager().getRegistration(Economy.class);
            if (registration == null || registration.getProvider() == null) {
                context.logger().error("Failed to load Vault economy: no Economy provider registered");
                context.logger().warn("May be caused by missing economy plugin or incorrect configuration.");
                return;
            }
            VaultEconomyProvider provider = new VaultEconomyProvider(registration.getProvider());
            synchronized (stateLock) {
                if (!active) {
                    return;
                }
                unregisterActiveExtensionsLocked();
                economyRegistration = extensions.registerEconomyProvider(provider);
                uiRegistration = extensions.registerAttachmentUiContributor(new VaultUiContributor(provider));
            }
        });
    }

    @Override
    public void onDisable() {
        synchronized (stateLock) {
            active = false;
            unregisterActiveExtensionsLocked();
        }
    }

    private void unregisterActiveExtensionsLocked() {
        if (economyRegistration != null) {
            economyRegistration.unregister();
            economyRegistration = null;
        }
        if (uiRegistration != null) {
            uiRegistration.unregister();
            uiRegistration = null;
        }
    }

    private final class VaultUiContributor implements AttachmentUiContributor {

        private final VaultEconomyProvider provider;

        private VaultUiContributor(VaultEconomyProvider provider) {
            this.provider = provider;
        }

        @Override
        public String id() {
            return "vault-currency";
        }

        @Override
        public boolean isAvailable(Player viewer, boolean codMode) {
            return !codMode
                    && viewer.hasPermission("mailbox.attachment.vault")
                    && provider.isAvailable();
        }

        @Override
        public List<ActionButton> buildButtons(Context context) {
            String currency = provider.currencyNamePlural();
            Component title = miniMessage().deserialize(
                    context.messages().attachmentAppendVault
                            .replaceAll("\\{currency}", Matcher.quoteReplacement(currency)));
            return List.of(DialogBuilderHelper.button(
                    title,
                    context.buttonWidth(),
                    (_, _) -> {
                        if (!context.canAddMore()) {
                            context.showError(miniMessage().deserialize(context.messages().composeAttachmentLimitError));
                            return;
                        }
                        context.navigator().push(new TextInputDialogScreen(
                                context.viewer(),
                                context.navigator(),
                                title,
                                raw -> {
                                    try {
                                        double amount = Double.parseDouble(raw);
                                        if (!Double.isFinite(amount) || amount <= 0) {
                                            context.showError(miniMessage().deserialize(
                                                    context.messages().composeInvalidVaultAmount));
                                            return;
                                        }
                                        context.addAttachment(VaultValueAttachment.createNew(amount));
                                    } catch (NumberFormatException e) {
                                        context.showError(miniMessage().deserialize(
                                                context.messages().composeInvalidVaultAmount));
                                    }
                                }));
                    }));
        }
    }

    private final class CurrencyCommandContributor implements AttachmentCommandContributor {

        @Override
        public String id() {
            return "vault-value-command";
        }

        @Override
        public boolean isAvailable() {
            return extensions.hasAvailableEconomy();
        }

        @Override
        public LiteralArgumentBuilder<CommandSourceStack> buildNode(CommandSupport support) {
            return Commands.literal("vault_value")
                    .requires(ctx -> ctx.getSender().hasPermission("mailbox.attachment.vault"))
                    .requires(_ -> isAvailable())
                    .then(support.withIconAndExpiration(
                            Commands.argument("amount", FloatArgumentType.floatArg(0.001f))
                                    .then(support.withIconAndExpiration(
                                            Commands.argument("currency", StringArgumentType.string())
                                                    .suggests((_, builder) -> {
                                                        String remaining = builder.getRemainingLowerCase();
                                                        for (ResolvedCurrency resolved : extensions.availableCurrencies()) {
                                                            String key = resolved.id().asString();
                                                            if (key.startsWith(remaining)) {
                                                                builder.suggest(key);
                                                            }
                                                        }
                                                        return builder.buildFuture();
                                                    }),
                                            ctx -> {
                                                float amount = ctx.getArgument("amount", Float.class);
                                                String rawCurrency = ctx.getArgument("currency", String.class);
                                                CurrencyId currencyId = CurrencyId.parse(rawCurrency);
                                                return support.attachmentFactory().vaultValue(amount, currencyId);
                                            })),
                            ctx -> {
                                float amount = ctx.getArgument("amount", Float.class);
                                return support.attachmentFactory().vaultValue(amount);
                            }));
        }
    }
}
