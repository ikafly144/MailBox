package net.sabafly.mailbox.paper.commands;

import net.sabafly.mailbox.paper.storage.PaperAttachmentCodec;
import com.google.common.collect.Streams;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.command.brigadier.argument.ArgumentTypes;
import io.papermc.paper.command.brigadier.argument.resolvers.selector.PlayerSelectorArgumentResolver;
import io.papermc.paper.plugin.lifecycle.event.handler.LifecycleEventHandler;
import io.papermc.paper.plugin.lifecycle.event.registrar.ReloadableRegistrarEvent;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.format.NamedTextColor;
import net.sabafly.mailbox.api.module.ModuleContainer;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import net.sabafly.mailbox.api.module.ModuleState;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.api.extension.NotificationChannel;
import net.sabafly.mailbox.common.notification.NotificationPermissions;
import net.sabafly.mailbox.common.notification.NotificationService;
import java.util.Locale;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import net.sabafly.mailbox.api.extension.ResolvedCurrency;
import net.sabafly.mailbox.common.module.extension.CurrencyPermissions;
import java.math.BigDecimal;
import net.sabafly.mailbox.paper.module.extension.AttachmentCommandContributor;
import net.sabafly.mailbox.api.attachment.AttachmentFactory;
import net.sabafly.mailbox.paper.commands.arguments.DurationArgumentType;
import net.sabafly.mailbox.paper.commands.arguments.MailTemplateArgumentType;
import net.sabafly.mailbox.paper.commands.arguments.MailTemplateRef;
import net.sabafly.mailbox.paper.commands.arguments.MailUserArgumentType;
import net.sabafly.mailbox.paper.commands.arguments.MailUserRef;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import net.sabafly.mailbox.common.mail.MailTemplateImpl;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.common.model.SystemMailUser;
import net.sabafly.mailbox.paper.mail.attachments.AttachmentFactoryImpl;
import net.sabafly.mailbox.api.attachment.CurrencyContent;
import net.sabafly.mailbox.common.mail.attachments.CommonCurrencyAttachment;
import net.sabafly.mailbox.common.service.MailServiceImpl;
import net.sabafly.mailbox.paper.ui.core.UiComponents;
import net.sabafly.mailbox.paper.ui.core.UiManager;
import net.sabafly.mailbox.common.utils.DateUtils;
import net.sabafly.mailbox.paper.utils.EconomyUtils;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import org.bukkit.command.CommandSender;
import java.time.LocalDateTime;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.paper.PaperMailItems;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.model.MailUser;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.NullMarked;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Function;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import net.sabafly.mailbox.common.storage.StorageMapper;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.service.TemplateService;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.api.storage.TemplateStore;
import static net.sabafly.mailbox.paper.MailBoxPaper.dataStore;
import static net.sabafly.mailbox.paper.MailBoxPaper.messages;

/**
 * Brigadier command tree for MailBoxPaper.
 *
 * <p>All storage-backed command handlers execute asynchronously on storage/worker
 * futures and return {@link Command#SINGLE_SUCCESS} immediately to Brigadier before
 * async argument resolution or storage mutations complete. Player-facing replies and
 * UI opens are dispatched back onto the player's Folia entity scheduler with an
 * online check.
 */
@NullMarked
public class MailCommands implements LifecycleEventHandler<ReloadableRegistrarEvent<Commands>> {

        private static final SimpleCommandExceptionType ERROR_PLAYER_REQUIRED = new SimpleCommandExceptionType(
                        () -> "Player required");

        private final MailBoxPaper plugin;

        private static CompletableFuture<TemplateStore> templateStoreAsync(DataStore store) {
                return store.templates()
                                .map(CompletableFuture::completedFuture)
                                .orElseGet(() -> CompletableFuture.failedFuture(MailException.unsupportedOperation(
                                                "Active DataStore '" + store.id() + "' does not support templates")));
        }

        private static void dispatchToSender(CommandSender sender, Runnable task) {
                if (sender instanceof Player player) {
                        ThreadUtils.runSync(player, () -> {
                                if (player.isOnline()) {
                                        task.run();
                                }
                        });
                } else {
                        task.run();
                }
        }

        private static void sendError(CommandSender sender, Throwable err) {
                sender.sendMessage(Component.text(UiManager.describeError(err), NamedTextColor.RED));
        }
        private final MailServiceImpl mailService;

        public MailCommands(MailBoxPaper plugin, MailServiceImpl mailService) {
                this.plugin = Objects.requireNonNull(plugin, "plugin");
                this.mailService = Objects.requireNonNull(mailService, "mailService");
        }

        public void registerCommands() {
                plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, this);
        }

        @Override
        public void run(ReloadableRegistrarEvent<Commands> event) {
                event.registrar().register(
                                Commands.literal("mail")
                                                .then(Commands.literal("reload")
                                                                .requires(context -> context.getSender()
                                                                                .hasPermission("mailbox.admin"))
                                                                .executes(context -> {
                                                                        MailBoxPaper.reload();
                                                                        context.getSource().getSender().sendMessage(
                                                                                        miniMessage().deserialize(
                                                                                                        messages().reloadSuccess));
                                                                        return Command.SINGLE_SUCCESS;
                                                                }))
                                                .then(buildModuleNode())
                                                .then(buildNotifyNode())
                                                .then(Commands.literal("template")
                                                                .requires(context -> context.getSender()
                                                                                .hasPermission("mailbox.template"))
                                                                .executes(context -> {
                                                                        if (!(context.getSource()
                                                                                        .getExecutor() instanceof Player player)) {
                                                                                throw ERROR_PLAYER_REQUIRED.create();
                                                                        }
                                                                        MailBoxPaper.uiManager().openTemplates(player);
                                                                        return Command.SINGLE_SUCCESS;
                                                                })
                                                                .then(Commands.literal("send")
                                                                                .requires(context -> context.getSender()
                                                                                                .hasPermission("mailbox.template.send"))
                                                                                .then(Commands.argument("target",
                                                                                                ArgumentTypes.players())
                                                                                                .then(Commands.argument(
                                                                                                                "template",
                                                                                                                new MailTemplateArgumentType())
                                                                                                                .executes(context -> {
                                                                                                                        final var targets = context
                                                                                                                                        .getArgument("target",
                                                                                                                                                        PlayerSelectorArgumentResolver.class)
                                                                                                                                        .resolve(context.getSource());
                                                                                                                        final var targetUuids = targets.stream()
                                                                                                                                        .map(Player::getUniqueId)
                                                                                                                                        .toList();
                                                                                                                        final var templateRef = context
                                                                                                                                        .getArgument("template",
                                                                                                                                                        MailTemplateRef.class);
                                                                                                                        executeTemplateSendAsync(
                                                                                                                                        context.getSource().getSender(),
                                                                                                                                        targetUuids,
                                                                                                                                        templateRef,
                                                                                                                                        dataStore(),
                                                                                                                                        PaperAttachmentCodec.DEFAULT_MAPPER,
                                                                                                                                        MailBoxPaper.api().templates(),
                                                                                                                                        messages(),
                                                                                                                                        MailCommands::dispatchToSender);
                                                                                                                        return Command.SINGLE_SUCCESS;
                                                                                                                }))))
                                                                .then(Commands.literal("create")
                                                                                .requires(context -> context.getSender()
                                                                                                .hasPermission("mailbox.template.create"))
                                                                                .then(Commands.argument("subject",
                                                                                                StringArgumentType
                                                                                                                .string())
                                                                                                .executes(context -> {
                                                                                                        String subject = context
                                                                                                                        .getArgument("subject",
                                                                                                                                        String.class);
                                                                                                        executeTemplateCreateAsync(
                                                                                                                        context.getSource().getSender(),
                                                                                                                        subject,
                                                                                                                        dataStore(),
                                                                                                                        PaperAttachmentCodec.DEFAULT_MAPPER,
                                                                                                                        messages(),
                                                                                                                        MailCommands::dispatchToSender);
                                                                                                        return Command.SINGLE_SUCCESS;
                                                                                                })))
                                                                .then(Commands.literal("delete")
                                                                                .requires(context -> context.getSender()
                                                                                                .hasPermission("mailbox.template.delete"))
                                                                                .then(Commands.argument("template",
                                                                                                new MailTemplateArgumentType())
                                                                                                .executes(context -> {
                                                                                                        var templateRef = context
                                                                                                                        .getArgument("template",
                                                                                                                                        MailTemplateRef.class);
                                                                                                        executeTemplateDeleteAsync(
                                                                                                                        context.getSource().getSender(),
                                                                                                                        templateRef,
                                                                                                                        dataStore(),
                                                                                                                        PaperAttachmentCodec.DEFAULT_MAPPER,
                                                                                                                        messages(),
                                                                                                                        MailCommands::dispatchToSender);
                                                                                                        return Command.SINGLE_SUCCESS;
                                                                                                })))
                                                                .then(Commands.literal("edit")
                                                                                .requires(context -> context.getSender()
                                                                                                .hasPermission("mailbox.template.edit"))
                                                                                .then(Commands.argument("template",
                                                                                                new MailTemplateArgumentType())
                                                                                                .then(Commands.literal(
                                                                                                                "subject")
                                                                                                                .then(Commands.argument(
                                                                                                                                "new_subject",
                                                                                                                                StringArgumentType
                                                                                                                                                .string())
                                                                                                                                .executes(context -> {
                                                                                                                                        var templateRef = context
                                                                                                                                                        .getArgument("template",
                                                                                                                                                                        MailTemplateRef.class);
                                                                                                                                        String newSubject = context
                                                                                                                                                        .getArgument("new_subject",
                                                                                                                                                                        String.class);
                                                                                                                                        executeTemplateEditSubjectAsync(
                                                                                                                                                        context.getSource().getSender(),
                                                                                                                                                        templateRef,
                                                                                                                                                        newSubject,
                                                                                                                                                        dataStore(),
                                                                                                                                                        PaperAttachmentCodec.DEFAULT_MAPPER,
                                                                                                                                                        messages(),
                                                                                                                                                        MailCommands::dispatchToSender);
                                                                                                                                        return Command.SINGLE_SUCCESS;
                                                                                                                                })))
                                                                                                .then(Commands.literal(
                                                                                                                "content")
                                                                                                                .then(Commands.argument(
                                                                                                                                "new_content",
                                                                                                                                ArgumentTypes.component())
                                                                                                                                .executes(context -> {
                                                                                                                                        var templateRef = context
                                                                                                                                                        .getArgument("template",
                                                                                                                                                                        MailTemplateRef.class);
                                                                                                                                        Component newContent = context
                                                                                                                                                        .getArgument("new_content",
                                                                                                                                                                        Component.class);
                                                                                                                                        String serializedContent = miniMessage().serialize(newContent);
                                                                                                                                        executeTemplateEditContentAsync(
                                                                                                                                                        context.getSource().getSender(),
                                                                                                                                                        templateRef,
                                                                                                                                                        serializedContent,
                                                                                                                                                        dataStore(),
                                                                                                                                                        PaperAttachmentCodec.DEFAULT_MAPPER,
                                                                                                                                                        messages(),
                                                                                                                                                        MailCommands::dispatchToSender);
                                                                                                                                        return Command.SINGLE_SUCCESS;
                                                                                                                                })))
                                                                                                .then(Commands.literal(
                                                                                                                "sender")
                                                                                                                .then(Commands.argument(
                                                                                                                                "new_sender",
                                                                                                                                MailUserArgumentType
                                                                                                                                                .create())
                                                                                                                                .executes(context -> {
                                                                                                                                        var templateRef = context
                                                                                                                                                        .getArgument("template",
                                                                                                                                                                        MailTemplateRef.class);
                                                                                                                                        var newSenderRef = context
                                                                                                                                                        .getArgument("new_sender",
                                                                                                                                                                        MailUserRef.class);
                                                                                                                                        executeTemplateEditSenderAsync(
                                                                                                                                                        context.getSource().getSender(),
                                                                                                                                                        templateRef,
                                                                                                                                                        newSenderRef,
                                                                                                                                                        dataStore(),
                                                                                                                                                        PaperAttachmentCodec.DEFAULT_MAPPER,
                                                                                                                                                        messages(),
                                                                                                                                                        MailCommands::dispatchToSender);
                                                                                                                                        return Command.SINGLE_SUCCESS;
                                                                                                                                })))
                                                                                                .then(Commands.literal(
                                                                                                                "cod")
                                                                                                                .then(Commands.argument(
                                                                                                                                "price",
                                                                                                                                DoubleArgumentType
                                                                                                                                                .doubleArg(0.0))
                                                                                                                                .executes(context -> {
                                                                                                                                        var templateRef = context
                                                                                                                                                        .getArgument("template",
                                                                                                                                                                        MailTemplateRef.class);
                                                                                                                                        double price = context
                                                                                                                                                        .getArgument("price",
                                                                                                                                                                        Double.class);
                                                                                                                                        executeTemplateEditCodAsync(
                                                                                                                                                        context.getSource().getSender(),
                                                                                                                                                        templateRef,
                                                                                                                                                        price,
                                                                                                                                                        dataStore(),
                                                                                                                                                        PaperAttachmentCodec.DEFAULT_MAPPER,
                                                                                                                                                        messages(),
                                                                                                                                                        MailCommands::dispatchToSender);
                                                                                                                                        return Command.SINGLE_SUCCESS;
                                                                                                                                })))
                                                                                                .then(Commands.literal(
                                                                                                                "attachment")
                                                                                                                .then(Commands.literal(
                                                                                                                                "list")
                                                                                                                                .executes(context -> {
                                                                                                                                        var templateRef = context
                                                                                                                                                        .getArgument("template",
                                                                                                                                                                        MailTemplateRef.class);
                                                                                                                                        executeTemplateAttachmentListAsync(
                                                                                                                                                        context.getSource().getSender(),
                                                                                                                                                        templateRef,
                                                                                                                                                        dataStore(),
                                                                                                                                                        PaperAttachmentCodec.DEFAULT_MAPPER,
                                                                                                                                                        messages(),
                                                                                                                                                        MailCommands::dispatchToSender);
                                                                                                                                        return Command.SINGLE_SUCCESS;
                                                                                                                                }))
                                                                                                                .then(addAttachmentNode(
                                                                                                                                Commands.literal(
                                                                                                                                                "add")))
                                                                                                                .then(Commands.literal(
                                                                                                                                "delete")
                                                                                                                                .then(Commands.argument(
                                                                                                                                                "attachment_index",
                                                                                                                                                IntegerArgumentType
                                                                                                                                                                .integer(1))
                                                                                                                                                .executes(context -> {
                                                                                                                                                        var templateRef = context
                                                                                                                                                                        .getArgument("template",
                                                                                                                                                                                        MailTemplateRef.class);
                                                                                                                                                        int index = context
                                                                                                                                                                        .getArgument("attachment_index",
                                                                                                                                                                                        Integer.class)
                                                                                                                                                                        - 1;
                                                                                                                                                        executeTemplateAttachmentDeleteAsync(
                                                                                                                                                                        context.getSource().getSender(),
                                                                                                                                                                        templateRef,
                                                                                                                                                                        index,
                                                                                                                                                                        dataStore(),
                                                                                                                                                                        PaperAttachmentCodec.DEFAULT_MAPPER,
                                                                                                                                                                        messages(),
                                                                                                                                                                        MailCommands::dispatchToSender);
                                                                                                                                                        return Command.SINGLE_SUCCESS;
                                                                                                                                                })))))))
                                                .then(buildAnnounceNode())
                                                .then(AdminMailCommands.buildNode(mailService))
                                                .then(buildRegisterNode())
                                                .then(buildInboxNode())
                                                .build(),
                                List.of("mailbox"));
                event.registrar().register(buildInboxNode().build());
                event.registrar().register(buildSendMailNode().build());
        }

        private static <A extends ArgumentBuilder<CommandSourceStack, A>> A addAttachmentNode(A node) {
                var factory = new AttachmentFactoryImpl();
                var typeNode = Commands.literal("type")
                                .then(Commands.literal("item")
                                                .requires(context -> context.getSender()
                                                                .hasPermission("mailbox.attachment.item"))
                                                .then(Commands.argument("add_item", ArgumentTypes.itemStack())
                                                                .then(
                                                                                attachmentIcon(
                                                                                                Commands.argument(
                                                                                                                "amount",
                                                                                                                IntegerArgumentType
                                                                                                                                .integer(1, 6400)),
                                                                                                c -> {
                                                                                                        var item = c.getArgument(
                                                                                                                        "add_item",
                                                                                                                        ItemStack.class);
                                                                                                        var amount = c.getArgument(
                                                                                                                        "amount",
                                                                                                                        Integer.class);
                                                                                                        item.setAmount(amount);
                                                                                                        return factory.item(
                                                                                                                        PaperMailItems.fromItemStack(item));
                                                                                                }))))
                                .then(Commands.literal("command")
                                                .requires(context -> context.getSender()
                                                                .hasPermission("mailbox.attachment.command"))
                                                .then(
                                                                attachmentName(
                                                                                Commands.argument("command",
                                                                                                StringArgumentType
                                                                                                                .string()),
                                                                                c -> {
                                                                                        var command = c.getArgument(
                                                                                                        "command",
                                                                                                        String.class);
                                                                                        return factory.command(command);
                                                                                })))
                                .then(Commands.literal("message")
                                                .requires(context -> context.getSender()
                                                                .hasPermission("mailbox.attachment.message"))
                                                .then(
                                                                attachmentName(
                                                                                Commands.argument("message",
                                                                                                ArgumentTypes.component()),
                                                                                c -> {
                                                                                        var message = c.getArgument(
                                                                                                        "message",
                                                                                                        Component.class);
                                                                                        return factory.message(message);
                                                                                })));
                typeNode.then(Commands.literal("money")
                                .requires(_ -> EconomyUtils.isAvailable())
                                .requires(ctx -> MailBoxPaper.tryExtensions()
                                                .map(ext -> CurrencyPermissions.hasAnyCurrencyPermission(
                                                                ctx.getSender()::permissionValue, ext.availableCurrencies()))
                                                .orElse(false))
                                .then(attachmentIcon(
                                                Commands.argument("amount", StringArgumentType.word())
                                                                .then(attachmentIcon(
                                                                                Commands.argument("currency", StringArgumentType.string())
                                                                                                .suggests((ctx, builder) -> {
                                                                                                        String remaining = builder.getRemainingLowerCase();
                                                                                                        String stripped = remaining.startsWith("\"") ? remaining.substring(1) : remaining;
                                                                                                        MailBoxPaper.tryExtensions().ifPresent(ext -> {
                                                                                                                for (ResolvedCurrency resolved : ext.availableCurrencies()) {
                                                                                                                        if (!CurrencyPermissions.hasPermission(ctx.getSource().getSender()::permissionValue, resolved.id())) {
                                                                                                                                continue;
                                                                                                                        }
                                                                                                                        String key = resolved.id().asString();
                                                                                                                        if (key.startsWith(stripped)) {
                                                                                                                                builder.suggest(StringArgumentType.escapeIfRequired(key));
                                                                                                                        }
                                                                                                                }
                                                                                                        });
                                                                                                        return builder.buildFuture();
                                                                                                }),
                                                                                c -> {
                                                                                        BigDecimal amount = parsePositiveAmount(c.getArgument("amount", String.class));
                                                                                        CurrencyId currencyId = CurrencyId.parse(c.getArgument("currency", String.class));
                                                                                        return factory.currency(amount, currencyId);
                                                                                })),
                                                c -> {
                                                        BigDecimal amount = parsePositiveAmount(c.getArgument("amount", String.class));
                                                        return factory.currency(amount);
                                                })));
                                AttachmentCommandContributor.CommandSupport support = new AttachmentCommandContributor.CommandSupport() {
                        @Override
                        public AttachmentFactory attachmentFactory() {
                                return factory;
                        }

                        @Override
                        public <B extends ArgumentBuilder<CommandSourceStack, B>> B withIconAndExpiration(
                                        B argNode,
                                        Function<CommandContext<CommandSourceStack>, Attachment.Builder<?>> builderSupplier) {
                                return attachmentIcon(argNode, builderSupplier);
                        }

                        @Override
                        public <B extends ArgumentBuilder<CommandSourceStack, B>> B withNameIconAndExpiration(
                                        B argNode,
                                        Function<CommandContext<CommandSourceStack>, Attachment.Builder<?>> builderSupplier) {
                                return attachmentName(argNode, builderSupplier);
                        }
                };
                MailBoxPaper.tryAttachmentContributors().ifPresent(ext -> {
                        for (AttachmentCommandContributor contributor : ext.commandContributors()) {
                                typeNode.then(contributor.buildNode(support));
                        }
                });
                return node.then(typeNode);
        }

        private static BigDecimal parsePositiveAmount(String raw) {
                BigDecimal amount;
                try {
                        amount = new BigDecimal(raw.trim());
                } catch (NumberFormatException e) {
                        throw new IllegalArgumentException("Invalid currency amount: " + raw, e);
                }
                if (amount.compareTo(BigDecimal.ZERO) <= 0) {
                        throw new IllegalArgumentException("Currency amount must be positive: " + raw);
                }
                if (!CommonCurrencyAttachment.isValidPlainLength(amount)) {
                        throw new IllegalArgumentException("Currency amount exceeds maximum supported length: " + raw);
                }
                return amount;
        }

        private static <A extends ArgumentBuilder<CommandSourceStack, A>> A attachmentName(
                        A node, Function<CommandContext<CommandSourceStack>, Attachment.Builder<?>> attachmentGetter) {
                return node.then(Commands.literal("name")
                                .then(
                                                attachmentIcon(
                                                                Commands.argument("name", ArgumentTypes.component()),
                                                                context -> {
                                                                        var name = context.getArgument("name",
                                                                                        Component.class);
                                                                        var builder = attachmentGetter.apply(context);
                                                                        builder.name(miniMessage().serialize(name));
                                                                        return builder;
                                                                })));
        }

        private static <A extends ArgumentBuilder<CommandSourceStack, A>> A attachmentIcon(
                        A node, Function<CommandContext<CommandSourceStack>, Attachment.Builder<?>> attachmentGetter) {
                return node.then(Commands.literal("icon")
                                .then(
                                                attachmentExpires(
                                                                Commands.argument("icon_item",
                                                                                ArgumentTypes.itemStack()),
                                                                context -> {
                                                                        var item = context.getArgument("icon_item",
                                                                                        ItemStack.class);
                                                                        var builder = attachmentGetter.apply(context);
                                                                        builder.icon(PaperMailItems.fromItemStack(item));
                                                                        return builder;
                                                                }))
                                .executes(attachmentExpires(node, attachmentGetter).build().getCommand()));
        }

        private static <A extends ArgumentBuilder<CommandSourceStack, A>> A attachmentExpires(
                        A node, Function<CommandContext<CommandSourceStack>, Attachment.Builder<?>> attachmentGetter) {
                return node.then(Commands.literal("expires")
                                .then(
                                                buildAttachment(
                                                                Commands.argument("duration",
                                                                                DurationArgumentType.duration()),
                                                                context -> {
                                                                        var duration = context.getArgument("duration",
                                                                                        Duration.class);
                                                                        var builder = attachmentGetter.apply(context);
                                                                        builder.expireDuration(duration);
                                                                        return builder;
                                                                }))
                                .executes(buildAttachment(node, attachmentGetter).build().getCommand()));
        }

        private static <A extends ArgumentBuilder<CommandSourceStack, A>> A buildAttachment(
                        A node, Function<CommandContext<CommandSourceStack>, Attachment.Builder<?>> attachmentGetter) {
                return node.executes(context -> {
                        var sender = context.getSource().getSender();
                        var templateRef = context.getArgument("template", MailTemplateRef.class);
                        var attachment = attachmentGetter.apply(context).build();
                        CommonAttachment<?> internal = PaperAttachmentCodec.DEFAULT_MAPPER.templateFromApiAttachment(attachment);
                        if (internal.content() instanceof CurrencyContent currencyContent) {
                                CurrencyId requestedId = currencyContent.currency();
                                CurrencyId targetId = requestedId != null
                                                ? requestedId
                                                : EconomyUtils.resolve(null).map(ResolvedCurrency::id).orElse(null);
                                if (targetId == null || !CurrencyPermissions.hasPermission(sender::permissionValue, targetId)) {
                                        String requiredNode = targetId != null
                                                        ? CurrencyPermissions.permissionNode(targetId)
                                                        : CurrencyPermissions.WILDCARD;
                                        throw new SimpleCommandExceptionType(
                                                        () -> "Missing permission: " + requiredNode)
                                                        .create();
                                }
                                if (requestedId == null) {
                                        internal = internal.withCurrency(targetId);
                                }
                        }
                        executeTemplateAttachmentAddAsync(
                                        sender,
                                        templateRef,
                                        attachment,
                                        internal,
                                        dataStore(),
                                        PaperAttachmentCodec.DEFAULT_MAPPER,
                                        messages(),
                                        MailCommands::dispatchToSender);
                        return Command.SINGLE_SUCCESS;
                });
        }

        private static LiteralArgumentBuilder<CommandSourceStack> buildAnnounceNode() {
                return Commands.literal("announce")
                                .requires(context -> context.getSender()
                                                .hasPermission("mailbox.template.announce"))
                                .then(Commands.argument("template", new MailTemplateArgumentType())
                                                .executes(context -> executeAnnounce(
                                                                context.getSource().getSender(),
                                                                context.getArgument("template", MailTemplateRef.class),
                                                                null))
                                                .then(Commands.argument("until", StringArgumentType.greedyString())
                                                                .suggests((_, builder) -> {
                                                                        String remaining = builder.getRemainingLowerCase();
                                                                        for (String s : List.of("1h", "12h", "24h", "3d", "7d", "30d")) {
                                                                                if (s.startsWith(remaining)) {
                                                                                        builder.suggest(s);
                                                                                }
                                                                        }
                                                                        return builder.buildFuture();
                                                                })
                                                                .executes(context -> executeAnnounce(
                                                                                context.getSource().getSender(),
                                                                                context.getArgument("template", MailTemplateRef.class),
                                                                                context.getArgument("until", String.class)))));
        }

        private static int executeAnnounce(
                        CommandSender sender,
                        MailTemplateRef templateRef,
                        @org.jspecify.annotations.Nullable String untilRaw) {
                executeAnnounceAsync(
                                sender,
                                templateRef,
                                untilRaw,
                                dataStore(),
                                PaperAttachmentCodec.DEFAULT_MAPPER,
                                MailBoxPaper.api().templates(),
                                messages(),
                                MailBoxPaper.config().mail.dateFormat,
                                MailCommands::dispatchToSender);
                return Command.SINGLE_SUCCESS;
        }

        static CompletableFuture<Void> executeAnnounceAsync(
                        CommandSender sender,
                        MailTemplateRef templateRef,
                        @org.jspecify.annotations.Nullable String untilRaw,
                        DataStore store,
                        StorageMapper mapper,
                        TemplateService templateService,
                        Messages msg,
                        String dateFormat,
                        BiConsumer<CommandSender, Runnable> dispatcher) {
                LocalDateTime now = LocalDateTime.now();
                LocalDateTime endAt;
                try {
                        endAt = DateUtils.parseEndAt(untilRaw, now);
                } catch (IllegalArgumentException e) {
                        sender.sendMessage(miniMessage().deserialize(
                                        msg.templateAnnounceInvalidEndAtError,
                                        Placeholder.unparsed("format", dateFormat)));
                        return CompletableFuture.completedFuture(null);
                }
                if (endAt != null && !endAt.isAfter(now)) {
                        sender.sendMessage(miniMessage().deserialize(msg.templateAnnouncePastEndAtError));
                        return CompletableFuture.completedFuture(null);
                }
                return templateRef.resolveRequired(store, mapper)
                                .thenCompose(template -> templateService.announce(template.id(), endAt))
                                .handle((announcement, err) -> {
                                        dispatcher.accept(sender, () -> {
                                                if (err != null) {
                                                        sendError(sender, err);
                                                        return;
                                                }
                                                Component base = announcement.endAt() != null
                                                                ? miniMessage().deserialize(
                                                                                msg.templateAnnounceSuccessWithEndAt,
                                                                                Placeholder.unparsed("template", announcement.subject()),
                                                                                Placeholder.unparsed("count", String.valueOf(announcement.deliveredCount())),
                                                                                Placeholder.unparsed("end_at", DateUtils.format(announcement.endAt())))
                                                                : miniMessage().deserialize(
                                                                                msg.templateAnnounceSuccess,
                                                                                Placeholder.unparsed("template", announcement.subject()),
                                                                                Placeholder.unparsed("count", String.valueOf(announcement.deliveredCount())));
                                                sender.sendMessage(base.appendSpace().append(UiComponents.copyableId(announcement.id(), msg)));
                                        });
                                        return null;
                                });
        }

        static CompletableFuture<Void> executeTemplateSendAsync(
                        CommandSender sender,
                        List<UUID> targetUuids,
                        MailTemplateRef templateRef,
                        DataStore store,
                        StorageMapper mapper,
                        TemplateService templateService,
                        Messages msg,
                        BiConsumer<CommandSender, Runnable> dispatcher) {
                record SendPlan(MailTemplateImpl template, List<PlayerUser> sendTargets, boolean partialMiss) {
                }
                return templateRef.resolveRequired(store, mapper)
                                .thenCompose(template -> {
                                        CompletableFuture<Map<UUID, MailUser>> usersFuture = targetUuids.isEmpty()
                                                        ? CompletableFuture.completedFuture(Map.of())
                                                        : store.users().getUsersByIds(targetUuids);
                                        return usersFuture.thenCompose(usersById -> {
                                                List<PlayerUser> sendTargets = targetUuids.stream()
                                                                .map(usersById::get)
                                                                .filter(PlayerUser.class::isInstance)
                                                                .map(PlayerUser.class::cast)
                                                                .toList();
                                                boolean partialMiss = !sendTargets.isEmpty() && sendTargets.size() < targetUuids.size();
                                                if (sendTargets.isEmpty()) {
                                                        return CompletableFuture.completedFuture(new SendPlan(template, sendTargets, false));
                                                }
                                                CompletableFuture<?>[] deliveries = sendTargets.stream()
                                                                .map(target -> templateService.sendTemplate(template.id(), target))
                                                                .toArray(CompletableFuture[]::new);
                                                return CompletableFuture.allOf(deliveries)
                                                                .thenApply(_ -> new SendPlan(template, sendTargets, partialMiss));
                                        });
                                })
                                .handle((plan, err) -> {
                                        dispatcher.accept(sender, () -> {
                                                if (err != null) {
                                                        sendError(sender, err);
                                                        return;
                                                }
                                                Component templateName = miniMessage().deserialize(plan.template().subject());
                                                if (plan.sendTargets().isEmpty()) {
                                                        sender.sendMessage(miniMessage().deserialize(
                                                                        msg.sendTemplateNoTargetsFound,
                                                                        Placeholder.component("template", templateName)));
                                                        return;
                                                }
                                                if (plan.partialMiss()) {
                                                        sender.sendMessage(miniMessage().deserialize(
                                                                        msg.sendTemplateSomeTargetsNotFound,
                                                                        Placeholder.component("template", templateName)));
                                                }
                                                sender.sendMessage(miniMessage().deserialize(
                                                                msg.sendTemplateSuccess,
                                                                Placeholder.component("count", Component.text(plan.sendTargets().size())),
                                                                Placeholder.component("template", templateName)));
                                        });
                                        return null;
                                });
        }

        static CompletableFuture<Void> executeTemplateCreateAsync(
                        CommandSender sender,
                        String subject,
                        DataStore store,
                        StorageMapper mapper,
                        Messages msg,
                        BiConsumer<CommandSender, Runnable> dispatcher) {
                return templateStoreAsync(store)
                                .thenCompose(ts -> ts.existsTemplateBySubject(subject).thenCompose(exists -> {
                                        if (Boolean.TRUE.equals(exists)) {
                                                return CompletableFuture.completedFuture(Boolean.FALSE);
                                        }
                                        var template = new MailTemplateImpl(
                                                        UUID.randomUUID(),
                                                        subject,
                                                        "",
                                                        List.of(),
                                                        false,
                                                        SystemMailUser.SYSTEM_USER,
                                                        null,
                                                        null,
                                                        null,
                                                        null);
                                        return ts.createTemplate(mapper.toStoredTemplate(template))
                                                        .thenApply(_ -> Boolean.TRUE);
                                }))
                                .handle((created, err) -> {
                                        dispatcher.accept(sender, () -> {
                                                if (err != null) {
                                                        sendError(sender, err);
                                                        return;
                                                }
                                                Component subjectComponent = miniMessage().deserialize(subject);
                                                if (!Boolean.TRUE.equals(created)) {
                                                        sender.sendMessage(miniMessage().deserialize(
                                                                        msg.templateAlreadyExists,
                                                                        Placeholder.component("subject", subjectComponent),
                                                                        Placeholder.component("template", subjectComponent)));
                                                        return;
                                                }
                                                sender.sendMessage(miniMessage().deserialize(
                                                                msg.templateCreateSuccess,
                                                                Placeholder.component("template", subjectComponent)));
                                        });
                                        return null;
                                });
        }

        static CompletableFuture<Void> executeTemplateDeleteAsync(
                        CommandSender sender,
                        MailTemplateRef templateRef,
                        DataStore store,
                        StorageMapper mapper,
                        Messages msg,
                        BiConsumer<CommandSender, Runnable> dispatcher) {
                return templateRef.resolveRequired(store, mapper)
                                .thenCompose(template -> templateStoreAsync(store)
                                                .thenCompose(ts -> ts.deleteTemplate(template.id()))
                                                .thenApply(_ -> template))
                                .handle((template, err) -> {
                                        dispatcher.accept(sender, () -> {
                                                if (err != null) {
                                                        sendError(sender, err);
                                                        return;
                                                }
                                                sender.sendMessage(miniMessage().deserialize(
                                                                msg.templateDeleteSuccess,
                                                                Placeholder.component("template",
                                                                                miniMessage().deserialize(template.subject()))));
                                        });
                                        return null;
                                });
        }

        static CompletableFuture<Void> executeTemplateEditSubjectAsync(
                        CommandSender sender,
                        MailTemplateRef templateRef,
                        String newSubject,
                        DataStore store,
                        StorageMapper mapper,
                        Messages msg,
                        BiConsumer<CommandSender, Runnable> dispatcher) {
                record EditSubjectOutcome(boolean alreadyExists, String oldSubject) {
                }
                return templateRef.resolveRequired(store, mapper)
                                .thenCompose(template -> templateStoreAsync(store).thenCompose(ts -> ts
                                                .existsTemplateBySubject(newSubject)
                                                .thenCompose(exists -> {
                                                        String oldSubject = template.subject();
                                                        if (Boolean.TRUE.equals(exists)) {
                                                                return CompletableFuture.completedFuture(
                                                                                new EditSubjectOutcome(true, oldSubject));
                                                        }
                                                        template.setSubject(newSubject);
                                                        return ts.updateTemplate(mapper.toStoredTemplate(template))
                                                                        .thenApply(_ -> new EditSubjectOutcome(false, oldSubject));
                                                })))
                                .handle((outcome, err) -> {
                                        dispatcher.accept(sender, () -> {
                                                if (err != null) {
                                                        sendError(sender, err);
                                                        return;
                                                }
                                                Component newSubjectComponent = miniMessage().deserialize(newSubject);
                                                if (outcome.alreadyExists()) {
                                                        sender.sendMessage(miniMessage().deserialize(
                                                                        msg.templateAlreadyExists,
                                                                        Placeholder.component("subject", newSubjectComponent),
                                                                        Placeholder.component("template", newSubjectComponent)));
                                                        return;
                                                }
                                                sender.sendMessage(miniMessage().deserialize(
                                                                msg.templateEditSubjectSuccess,
                                                                Placeholder.component("template", newSubjectComponent),
                                                                Placeholder.component("old_subject",
                                                                                miniMessage().deserialize(outcome.oldSubject())),
                                                                Placeholder.component("new_subject", newSubjectComponent)));
                                        });
                                        return null;
                                });
        }

        static CompletableFuture<Void> executeTemplateEditContentAsync(
                        CommandSender sender,
                        MailTemplateRef templateRef,
                        String serializedContent,
                        DataStore store,
                        StorageMapper mapper,
                        Messages msg,
                        BiConsumer<CommandSender, Runnable> dispatcher) {
                return templateRef.resolveRequired(store, mapper)
                                .thenCompose(template -> {
                                        template.setContent(serializedContent);
                                        return templateStoreAsync(store)
                                                        .thenCompose(ts -> ts.updateTemplate(mapper.toStoredTemplate(template)))
                                                        .thenApply(_ -> template);
                                })
                                .handle((template, err) -> {
                                        dispatcher.accept(sender, () -> {
                                                if (err != null) {
                                                        sendError(sender, err);
                                                        return;
                                                }
                                                sender.sendMessage(miniMessage().deserialize(
                                                                msg.templateEditContentSuccess,
                                                                Placeholder.component("template",
                                                                                miniMessage().deserialize(template.subject()))));
                                        });
                                        return null;
                                });
        }

        static CompletableFuture<Void> executeTemplateEditSenderAsync(
                        CommandSender sender,
                        MailTemplateRef templateRef,
                        MailUserRef newSenderRef,
                        DataStore store,
                        StorageMapper mapper,
                        Messages msg,
                        BiConsumer<CommandSender, Runnable> dispatcher) {
                record EditSenderOutcome(MailTemplateImpl template, MailUser newSender) {
                }
                return templateRef.resolveRequired(store, mapper)
                                .thenCompose(template -> newSenderRef.resolveRequired(store)
                                                .thenCompose(newSender -> {
                                                        template.setSender(newSender);
                                                        return templateStoreAsync(store)
                                                                        .thenCompose(ts -> ts.updateTemplate(mapper.toStoredTemplate(template)))
                                                                        .thenApply(_ -> new EditSenderOutcome(template, newSender));
                                                }))
                                .handle((outcome, err) -> {
                                        dispatcher.accept(sender, () -> {
                                                if (err != null) {
                                                        sendError(sender, err);
                                                        return;
                                                }
                                                sender.sendMessage(miniMessage().deserialize(
                                                                msg.templateEditSenderSuccess,
                                                                Placeholder.component("template",
                                                                                miniMessage().deserialize(outcome.template().subject())),
                                                                Placeholder.component("sender",
                                                                                miniMessage().deserialize(outcome.newSender().name()))));
                                        });
                                        return null;
                                });
        }

        static CompletableFuture<Void> executeTemplateEditCodAsync(
                        CommandSender sender,
                        MailTemplateRef templateRef,
                        double price,
                        DataStore store,
                        StorageMapper mapper,
                        Messages msg,
                        BiConsumer<CommandSender, Runnable> dispatcher) {
                if (!Double.isFinite(price) || price < 0.0) {
                        sender.sendMessage(miniMessage().deserialize(msg.composeInvalidCodPrice));
                        return CompletableFuture.completedFuture(null);
                }
                record EditCodOutcome(MailTemplateImpl template, boolean forbiddenCurrency) {
                }
                return templateRef.resolveRequired(store, mapper)
                                .thenCompose(template -> {
                                        CompletableFuture<Boolean> hasCurrency = price > 0.0
                                                        ? store.attachments().getTemplateAttachments(template.id())
                                                                        .thenApply(atts -> atts.stream()
                                                                                        .anyMatch(a -> a.type().equals(AttachmentType.CURRENCY)))
                                                        : CompletableFuture.completedFuture(Boolean.FALSE);
                                        return hasCurrency.thenCompose(forbidden -> {
                                                if (Boolean.TRUE.equals(forbidden)) {
                                                        return CompletableFuture.completedFuture(new EditCodOutcome(template, true));
                                                }
                                                template.setCodPrice(price);
                                                return templateStoreAsync(store)
                                                                .thenCompose(ts -> ts.updateTemplate(mapper.toStoredTemplate(template)))
                                                                .thenApply(_ -> new EditCodOutcome(template, false));
                                        });
                                })
                                .handle((outcome, err) -> {
                                        dispatcher.accept(sender, () -> {
                                                if (err != null) {
                                                        sendError(sender, err);
                                                        return;
                                                }
                                                if (outcome.forbiddenCurrency()) {
                                                        sender.sendMessage(miniMessage().deserialize(msg.templateCodVaultForbidden));
                                                        return;
                                                }
                                                sender.sendMessage(miniMessage().deserialize(
                                                                msg.templateEditCodSuccess,
                                                                Placeholder.component("template",
                                                                                miniMessage().deserialize(outcome.template().subject())),
                                                                Placeholder.unparsed("price", EconomyUtils.formatSafe(price))));
                                        });
                                        return null;
                                });
        }

        static CompletableFuture<Void> executeTemplateAttachmentListAsync(
                        CommandSender sender,
                        MailTemplateRef templateRef,
                        DataStore store,
                        StorageMapper mapper,
                        Messages msg,
                        BiConsumer<CommandSender, Runnable> dispatcher) {
                record AttachmentListOutcome(MailTemplateImpl template, List<CommonAttachment<?>> attachments) {
                }
                return templateRef.resolveRequired(store, mapper)
                                .thenCompose(template -> store.attachments().getTemplateAttachments(template.id())
                                                .thenApply(stored -> new AttachmentListOutcome(
                                                                template, mapper.fromStoredAttachments(stored))))
                                .handle((outcome, err) -> {
                                        dispatcher.accept(sender, () -> {
                                                if (err != null) {
                                                        sendError(sender, err);
                                                        return;
                                                }
                                                Component templateName = miniMessage().deserialize(outcome.template().subject());
                                                if (outcome.attachments().isEmpty()) {
                                                        sender.sendMessage(miniMessage().deserialize(
                                                                        msg.templateNoAttachments,
                                                                        Placeholder.component("template", templateName)));
                                                        return;
                                                }
                                                sender.sendMessage(miniMessage().deserialize(
                                                                msg.templateAttachmentList,
                                                                Placeholder.component("template", templateName),
                                                                Placeholder.component("attachments",
                                                                                Component.join(
                                                                                                JoinConfiguration.separator(Component.newline()),
                                                                                                Streams.mapWithIndex(
                                                                                                                outcome.attachments().stream().map(Attachment::format),
                                                                                                                (element, idx) -> Component.text((idx + 1) + ": ").append(element))
                                                                                                                .toList()))));
                                        });
                                        return null;
                                });
        }

        static CompletableFuture<Void> executeTemplateAttachmentDeleteAsync(
                        CommandSender sender,
                        MailTemplateRef templateRef,
                        int index,
                        DataStore store,
                        StorageMapper mapper,
                        Messages msg,
                        BiConsumer<CommandSender, Runnable> dispatcher) {
                record AttachmentDeleteOutcome(
                                MailTemplateImpl template,
                                @org.jspecify.annotations.Nullable CommonAttachment<?> deleted) {
                }
                return templateRef.resolveRequired(store, mapper)
                                .thenCompose(template -> store.attachments().getTemplateAttachments(template.id())
                                                .thenCompose(stored -> {
                                                        var attachments = mapper.fromStoredAttachments(stored);
                                                        if (index < 0 || index >= attachments.size()) {
                                                                return CompletableFuture.completedFuture(
                                                                                new AttachmentDeleteOutcome(template, null));
                                                        }
                                                        var attachment = attachments.get(index);
                                                        return store.attachments()
                                                                        .deleteTemplateAttachment(template.id(), attachment.getId())
                                                                        .thenApply(_ -> new AttachmentDeleteOutcome(template, attachment));
                                                }))
                                .handle((outcome, err) -> {
                                        dispatcher.accept(sender, () -> {
                                                if (err != null) {
                                                        sendError(sender, err);
                                                        return;
                                                }
                                                if (outcome.deleted() == null) {
                                                        sender.sendMessage(miniMessage().deserialize(
                                                                        msg.invalidAttachmentIndex,
                                                                        Placeholder.component("index", Component.text(index + 1))));
                                                        return;
                                                }
                                                sender.sendMessage(miniMessage().deserialize(
                                                                msg.templateAttachmentDeleteSuccess,
                                                                Placeholder.component("template",
                                                                                miniMessage().deserialize(outcome.template().subject())),
                                                                Placeholder.component("attachment", outcome.deleted().format())));
                                        });
                                        return null;
                                });
        }

        static CompletableFuture<Void> executeTemplateAttachmentAddAsync(
                        CommandSender sender,
                        MailTemplateRef templateRef,
                        Attachment<?> attachment,
                        CommonAttachment<?> internal,
                        DataStore store,
                        StorageMapper mapper,
                        Messages msg,
                        BiConsumer<CommandSender, Runnable> dispatcher) {
                record AttachmentAddOutcome(MailTemplateImpl template, boolean forbiddenCurrency) {
                }
                return templateRef.resolveRequired(store, mapper)
                                .thenCompose(template -> {
                                        if (template.codPrice() > 0.0 && attachment.type().equals(AttachmentType.CURRENCY)) {
                                                return CompletableFuture.completedFuture(new AttachmentAddOutcome(template, true));
                                        }
                                        return store.attachments()
                                                        .createTemplateAttachment(template.id(), mapper.toStoredAttachment(internal))
                                                        .thenApply(_ -> new AttachmentAddOutcome(template, false));
                                })
                                .handle((outcome, err) -> {
                                        dispatcher.accept(sender, () -> {
                                                if (err != null) {
                                                        sendError(sender, err);
                                                        return;
                                                }
                                                if (outcome.forbiddenCurrency()) {
                                                        sender.sendMessage(miniMessage().deserialize(msg.templateCodVaultForbidden));
                                                        return;
                                                }
                                                sender.sendMessage(miniMessage().deserialize(
                                                                msg.templateAttachmentAddSuccess,
                                                                Placeholder.component("template",
                                                                                miniMessage().deserialize(outcome.template().subject())),
                                                                Placeholder.component("attachment", attachment.format())));
                                        });
                                        return null;
                                });
        }

        private static LiteralArgumentBuilder<CommandSourceStack> buildRegisterNode() {
                return Commands.literal("register")
                                .requires(source -> source.getExecutor() instanceof Player)
                                .executes(context -> {
                                        if (!(context.getSource().getExecutor() instanceof Player player)) {
                                                throw ERROR_PLAYER_REQUIRED.create();
                                        }
                                        MailBoxPaper.uiManager().openRegistration(player);
                                        return Command.SINGLE_SUCCESS;
                                });
        }

        private static LiteralArgumentBuilder<CommandSourceStack> buildInboxNode() {
                return Commands.literal("inbox")
                                .requires(source -> source.getExecutor() instanceof Player)
                                .requires(source -> source.getSender().hasPermission("mailbox.inbox"))
                                .executes(context -> {
                                        if (!(context.getSource().getExecutor() instanceof Player player)) {
                                                throw ERROR_PLAYER_REQUIRED.create();
                                        }
                                        MailBoxPaper.uiManager().openInbox(player);
                                        return Command.SINGLE_SUCCESS;
                                })
                                .then(Commands.literal("of")
                                                .requires(source -> source.getSender()
                                                                .hasPermission("mailbox.inbox.others"))
                                                .then(Commands.argument("source", MailUserArgumentType.create())
                                                                .executes(context -> {
                                                                        if (!(context.getSource()
                                                                                        .getExecutor() instanceof Player player)) {
                                                                                throw ERROR_PLAYER_REQUIRED.create();
                                                                        }
                                                                        var sourceRef = context.getArgument("source",
                                                                                        MailUserRef.class);
                                                                        executeInboxOfAsync(
                                                                                        player,
                                                                                        sourceRef,
                                                                                        dataStore(),
                                                                                        MailBoxPaper.uiManager()::openInbox,
                                                                                        MailCommands::dispatchToSender);
                                                                        return Command.SINGLE_SUCCESS;
                                                                })));
        }

        static CompletableFuture<Void> executeInboxOfAsync(
                        Player player,
                        MailUserRef sourceRef,
                        DataStore store,
                        BiConsumer<Player, MailUser> inboxOpener,
                        BiConsumer<CommandSender, Runnable> dispatcher) {
                return sourceRef.resolveRequired(store)
                                .handle((user, err) -> {
                                        dispatcher.accept(player, () -> {
                                                if (!player.isOnline()) {
                                                        return;
                                                }
                                                if (err != null) {
                                                        sendError(player, err);
                                                        return;
                                                }
                                                inboxOpener.accept(player, user);
                                        });
                                        return null;
                                });
        }

        private static LiteralArgumentBuilder<CommandSourceStack> buildSendMailNode() {
                return Commands.literal("sendmail")
                                .requires(context -> context.getSender().hasPermission("mailbox.send"))
                                .executes(context -> {
                                        if (!(context.getSource().getExecutor() instanceof Player player)) {
                                                throw ERROR_PLAYER_REQUIRED.create();
                                        }
                                        MailBoxPaper.uiManager().openCompose(player, null);
                                        return Command.SINGLE_SUCCESS;
                                })
                                .then(Commands.argument("to", MailUserArgumentType.withPermission())
                                                .executes(context -> {
                                                        if (!(context.getSource()
                                                                        .getExecutor() instanceof Player player)) {
                                                                throw ERROR_PLAYER_REQUIRED.create();
                                                        }
                                                        var toRef = context.getArgument("to", MailUserRef.class);
                                                        boolean isAdmin = player.hasPermission("mailbox.admin");
                                                        executeSendMailAsync(
                                                                        player,
                                                                        toRef,
                                                                        isAdmin,
                                                                        dataStore(),
                                                                        messages(),
                                                                        MailBoxPaper.uiManager()::openCompose,
                                                                        MailCommands::dispatchToSender);
                                                        return Command.SINGLE_SUCCESS;
                                                }));
        }

        static CompletableFuture<Void> executeSendMailAsync(
                        Player player,
                        MailUserRef toRef,
                        boolean isAdmin,
                        DataStore store,
                        Messages msg,
                        BiConsumer<Player, MailUser> composeOpener,
                        BiConsumer<CommandSender, Runnable> dispatcher) {
                return toRef.resolveRequired(store)
                                .handle((user, err) -> {
                                        dispatcher.accept(player, () -> {
                                                if (!player.isOnline()) {
                                                        return;
                                                }
                                                if (err != null) {
                                                        sendError(player, err);
                                                        return;
                                                }
                                                if (player.getUniqueId().equals(user.id()) && !isAdmin) {
                                                        player.sendMessage(miniMessage().deserialize(msg.composeSendSelfError));
                                                        return;
                                                }
                                                composeOpener.accept(player, user);
                                        });
                                        return null;
                                });
        }


        private static LiteralArgumentBuilder<CommandSourceStack> buildNotifyNode() {
                return Commands.literal("notify")
                                .requires(ctx -> ctx.getExecutor() instanceof Player)
                                .executes(context -> {
                                        if (!(context.getSource().getExecutor() instanceof Player player)) {
                                                throw ERROR_PLAYER_REQUIRED.create();
                                        }
                                        MailBoxPaper.uiManager().openNotificationSettings(player);
                                        return Command.SINGLE_SUCCESS;
                                })
                                .then(Commands.literal("list")
                                                .executes(context -> {
                                                        if (!(context.getSource().getExecutor() instanceof Player player)) {
                                                                throw ERROR_PLAYER_REQUIRED.create();
                                                        }
                                                        var msg = messages();
                                                        MailBoxPaper.notificationService().listChannelStatuses(player.getUniqueId())
                                                                        .whenComplete((statuses, err) -> ThreadUtils.runSync(player, () -> {
                                                                                if (err != null) {
                                                                                        player.sendMessage(Component.text(UiManager.describeError(err), NamedTextColor.RED));
                                                                                        return;
                                                                                }
                                                                                if (statuses.isEmpty()) {
                                                                                        player.sendMessage(miniMessage().deserialize(msg.notifySettingsEmpty));
                                                                                        return;
                                                                                }
                                                                                player.sendMessage(miniMessage().deserialize(msg.notifyListHeader));
                                                                                for (NotificationService.ChannelStatus status : statuses) {
                                                                                        Component state = status.enabled()
                                                                                                        ? miniMessage().deserialize(msg.notifyStateOn)
                                                                                                        : miniMessage().deserialize(msg.notifyStateOff);
                                                                                        player.sendMessage(miniMessage().deserialize(
                                                                                                        msg.notifyListEntry,
                                                                                                        Placeholder.component("state", state),
                                                                                                        Placeholder.component("channel", status.channel().displayName()),
                                                                                                        Placeholder.unparsed("id", status.channel().id())));
                                                                                }
                                                                        }));
                                                        return Command.SINGLE_SUCCESS;
                                                }))
                                .then(Commands.literal("enable")
                                                .then(notifyChannelArgument(true)
                                                                .executes(context -> {
                                                                        if (!(context.getSource().getExecutor() instanceof Player player)) {
                                                                                throw ERROR_PLAYER_REQUIRED.create();
                                                                        }
                                                                        String channelId = context.getArgument("channel", String.class);
                                                                        executeNotifyEnable(player, channelId);
                                                                        return Command.SINGLE_SUCCESS;
                                                                })))
                                .then(Commands.literal("disable")
                                                .then(notifyChannelArgument(false)
                                                                .executes(context -> {
                                                                        if (!(context.getSource().getExecutor() instanceof Player player)) {
                                                                                throw ERROR_PLAYER_REQUIRED.create();
                                                                        }
                                                                        String channelId = context.getArgument("channel", String.class);
                                                                        executeNotifyDisable(player, channelId);
                                                                        return Command.SINGLE_SUCCESS;
                                                                })))
                                .then(Commands.literal("toggle")
                                                .then(notifyChannelArgument(true)
                                                                .executes(context -> {
                                                                        if (!(context.getSource().getExecutor() instanceof Player player)) {
                                                                                throw ERROR_PLAYER_REQUIRED.create();
                                                                        }
                                                                        String channelId = context.getArgument("channel", String.class);
                                                                        executeNotifyToggle(player, channelId);
                                                                        return Command.SINGLE_SUCCESS;
                                                                })));
        }

        private static RequiredArgumentBuilder<CommandSourceStack, String> notifyChannelArgument(boolean requirePermission) {
                return Commands.argument("channel", StringArgumentType.word())
                                .suggests((ctx, builder) -> {
                                        String remaining = builder.getRemainingLowerCase();
                                        var cfg = MailBoxPaper.config();
                                        var subject = ctx.getSource().getExecutor() instanceof Player p ? p : ctx.getSource().getSender();
                                        MailBoxPaper.tryExtensions().ifPresent(ext -> {
                                                for (NotificationChannel channel : ext.availableNotificationChannels()) {
                                                        String canonicalId = channel.id().trim().toLowerCase(Locale.ROOT);
                                                        if (cfg.notification.channel(canonicalId).enabled
                                                                        && (!requirePermission || NotificationPermissions.hasPermission(subject::permissionValue, canonicalId))
                                                                        && canonicalId.startsWith(remaining)) {
                                                                builder.suggest(canonicalId);
                                                        }
                                                }
                                        });
                                        return builder.buildFuture();
                                });
        }

        private static void executeNotifyToggle(Player player, String channelId) {
                var msg = messages();
                MailBoxPaper.notificationService().toggleChannel(player.getUniqueId(), channelId, null)
                                .whenComplete((toggleResult, err) -> ThreadUtils.runSync(player, () -> {
                                        if (err != null) {
                                                player.sendMessage(Component.text(UiManager.describeError(err), NamedTextColor.RED));
                                                return;
                                        }
                                        if (!toggleResult.found()) {
                                                player.sendMessage(miniMessage().deserialize(
                                                                msg.notifyUnknownChannel,
                                                                Placeholder.unparsed("channel", channelId)));
                                                return;
                                        }
                                        if (toggleResult.superseded()) {
                                                return;
                                        }
                                        Component channelName = MailBoxPaper.tryExtensions()
                                                        .flatMap(ext -> ext.notificationChannel(channelId))
                                                        .map(NotificationChannel::displayName)
                                                        .orElse(Component.text(channelId));
                                        if (toggleResult.disabled()) {
                                                player.sendMessage(miniMessage().deserialize(
                                                                msg.notifyChannelDisabled,
                                                                Placeholder.component("channel", channelName)));
                                                return;
                                        }
                                        var result = toggleResult.activationResult();
                                        if (result == null) {
                                                return;
                                        }
                                        Component response = switch (result.status()) {
                                                case ACTIVATED -> result.message() != null
                                                                ? result.message()
                                                                : miniMessage().deserialize(msg.notifyChannelEnabled,
                                                                                Placeholder.component("channel", channelName));
                                                case PENDING -> result.message() != null
                                                                ? result.message()
                                                                : miniMessage().deserialize(msg.notifyChannelPending,
                                                                                Placeholder.component("channel", channelName));
                                                case DENIED -> result.message() != null
                                                                ? result.message()
                                                                : miniMessage().deserialize(msg.notifyChannelDenied,
                                                                                Placeholder.component("channel", channelName));
                                        };
                                        player.sendMessage(response);
                                }));
        }

        private static void executeNotifyEnable(Player player, String channelId) {
                var msg = messages();
                MailBoxPaper.notificationService().requestEnableChannel(player.getUniqueId(), channelId, null)
                                .whenComplete((result, err) -> ThreadUtils.runSync(player, () -> {
                                        if (err != null) {
                                                player.sendMessage(Component.text(UiManager.describeError(err), NamedTextColor.RED));
                                                return;
                                        }
                                        Component channelName = MailBoxPaper.tryExtensions()
                                                        .flatMap(ext -> ext.notificationChannel(channelId))
                                                        .map(NotificationChannel::displayName)
                                                        .orElse(Component.text(channelId));
                                        Component response = switch (result.status()) {
                                                case ACTIVATED -> result.message() != null
                                                                ? result.message()
                                                                : miniMessage().deserialize(msg.notifyChannelEnabled,
                                                                                Placeholder.component("channel", channelName));
                                                case PENDING -> result.message() != null
                                                                ? result.message()
                                                                : miniMessage().deserialize(msg.notifyChannelPending,
                                                                                Placeholder.component("channel", channelName));
                                                case DENIED -> result.message() != null
                                                                ? result.message()
                                                                : miniMessage().deserialize(msg.notifyChannelDenied,
                                                                                Placeholder.component("channel", channelName));
                                        };
                                        player.sendMessage(response);
                                }));
        }

        private static void executeNotifyDisable(Player player, String channelId) {
                var msg = messages();
                MailBoxPaper.notificationService().disableChannel(player.getUniqueId(), channelId)
                                .whenComplete((found, err) -> ThreadUtils.runSync(player, () -> {
                                        if (err != null) {
                                                player.sendMessage(Component.text(UiManager.describeError(err), NamedTextColor.RED));
                                                return;
                                        }
                                        if (!Boolean.TRUE.equals(found)) {
                                                player.sendMessage(miniMessage().deserialize(
                                                                msg.notifyUnknownChannel,
                                                                Placeholder.unparsed("channel", channelId)));
                                                return;
                                        }
                                        Component channelName = MailBoxPaper.tryExtensions()
                                                        .flatMap(ext -> ext.notificationChannel(channelId))
                                                        .map(NotificationChannel::displayName)
                                                        .orElse(Component.text(channelId));
                                        player.sendMessage(miniMessage().deserialize(
                                                        msg.notifyChannelDisabled,
                                                        Placeholder.component("channel", channelName)));
                                }));
        }

        private static LiteralArgumentBuilder<CommandSourceStack> buildModuleNode() {
                return Commands.literal("module")
                                .requires(context -> context.getSender().hasPermission("mailbox.module"))
                                .executes(context -> executeModuleList(context.getSource().getSender()))
                                .then(Commands.literal("list")
                                                .executes(context -> executeModuleList(context.getSource().getSender())))
                                .then(Commands.literal("info")
                                                .then(Commands.argument("id", StringArgumentType.word())
                                                                .suggests((_, builder) -> suggestModules(builder, null))
                                                                .executes(context -> executeModuleInfo(
                                                                                context.getSource().getSender(),
                                                                                context.getArgument("id", String.class)))))
                                .then(Commands.literal("enable")
                                                .then(Commands.argument("id", StringArgumentType.word())
                                                                .suggests((_, builder) -> suggestModules(builder, ModuleState.DISABLED))
                                                                .executes(context -> executeModuleEnable(
                                                                                context.getSource().getSender(),
                                                                                context.getArgument("id", String.class)))))
                                .then(Commands.literal("disable")
                                                .then(Commands.argument("id", StringArgumentType.word())
                                                                .suggests((_, builder) -> suggestModules(builder, ModuleState.ENABLED))
                                                                .executes(context -> executeModuleDisable(
                                                                                context.getSource().getSender(),
                                                                                context.getArgument("id", String.class)))));
        }

        private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestModules(
                        com.mojang.brigadier.suggestion.SuggestionsBuilder builder,
                        @org.jspecify.annotations.Nullable ModuleState filterState) {
                String remaining = builder.getRemainingLowerCase();
                for (ModuleContainer container : MailBoxPaper.api().modules().all()) {
                        if (filterState != null && container.state() != filterState) {
                                continue;
                        }
                        String id = container.descriptor().id();
                        if (id.startsWith(remaining)) {
                                builder.suggest(id);
                        }
                }
                return builder.buildFuture();
        }

        private static int executeModuleList(CommandSender sender) {
                var modules = MailBoxPaper.api().modules().all().stream()
                                .sorted(java.util.Comparator.comparing(c -> c.descriptor().id()))
                                .toList();
                if (modules.isEmpty()) {
                        sender.sendMessage(Component.text("No MailBoxPaper modules registered.", NamedTextColor.GRAY));
                        return Command.SINGLE_SUCCESS;
                }
                sender.sendMessage(Component.text("MailBox Modules (" + modules.size() + "):", NamedTextColor.GOLD));
                for (ModuleContainer container : modules) {
                        ModuleDescriptor d = container.descriptor();
                        sender.sendMessage(Component.text(" - ", NamedTextColor.DARK_GRAY)
                                        .append(Component.text("[" + container.state().name() + "]", stateColor(container.state())))
                                        .appendSpace()
                                        .append(Component.text(d.id(), NamedTextColor.WHITE))
                                        .append(Component.text(" v" + d.version() + " (" + container.source().name().toLowerCase(java.util.Locale.ROOT) + ")", NamedTextColor.GRAY)));
                }
                return Command.SINGLE_SUCCESS;
        }

        private static int executeModuleInfo(CommandSender sender, String id) {
                var found = MailBoxPaper.api().modules().find(id);
                if (found.isEmpty()) {
                        sender.sendMessage(Component.text("Unknown module: " + id, NamedTextColor.RED));
                        return Command.SINGLE_SUCCESS;
                }
                ModuleContainer container = found.get();
                ModuleDescriptor d = container.descriptor();
                sender.sendMessage(Component.text("Module: " + d.name() + " (" + d.id() + ")", NamedTextColor.GOLD));
                sender.sendMessage(Component.text("  Version: ", NamedTextColor.GRAY)
                                .append(Component.text(d.version(), NamedTextColor.WHITE)));
                sender.sendMessage(Component.text("  State: ", NamedTextColor.GRAY)
                                .append(Component.text(container.state().name(), stateColor(container.state()))));
                sender.sendMessage(Component.text("  Source: ", NamedTextColor.GRAY)
                                .append(Component.text(container.source().name(), NamedTextColor.WHITE)));
                if (!d.description().isEmpty()) {
                        sender.sendMessage(Component.text("  Description: ", NamedTextColor.GRAY)
                                        .append(Component.text(d.description(), NamedTextColor.WHITE)));
                }
                if (!d.authors().isEmpty()) {
                        sender.sendMessage(Component.text("  Authors: ", NamedTextColor.GRAY)
                                        .append(Component.text(String.join(", ", d.authors()), NamedTextColor.WHITE)));
                }
                if (!d.depends().isEmpty()) {
                        sender.sendMessage(Component.text("  Depends: ", NamedTextColor.GRAY)
                                        .append(Component.text(String.join(", ", d.depends()), NamedTextColor.WHITE)));
                }
                if (!d.softDepends().isEmpty()) {
                        sender.sendMessage(Component.text("  Soft-Depends: ", NamedTextColor.GRAY)
                                        .append(Component.text(String.join(", ", d.softDepends()), NamedTextColor.WHITE)));
                }
                if (!d.platforms().isEmpty()) {
                        sender.sendMessage(Component.text("  Platforms: ", NamedTextColor.GRAY)
                                        .append(Component.text(String.join(", ", d.platforms()), NamedTextColor.WHITE)));
                }
                if (d.required()) {
                        sender.sendMessage(Component.text("  Required: ", NamedTextColor.GRAY)
                                        .append(Component.text("true", NamedTextColor.YELLOW)));
                }
                if (d.restartRequired()) {
                        sender.sendMessage(Component.text("  Restart Required: ", NamedTextColor.GRAY)
                                        .append(Component.text("true", NamedTextColor.YELLOW)));
                }
                Throwable cause = container.failureCause();
                if (cause != null) {
                        String reason = cause.getMessage() != null ? cause.getMessage() : cause.getClass().getSimpleName();
                        sender.sendMessage(Component.text("  Failure: ", NamedTextColor.RED)
                                        .append(Component.text(reason, NamedTextColor.RED)));
                }
                return Command.SINGLE_SUCCESS;
        }

        private static int executeModuleEnable(CommandSender sender, String id) {
                try {
                        boolean restartRequired = MailBoxPaper.api().modules().find(id)
                                        .map(c -> c.descriptor().restartRequired())
                                        .orElse(false);
                        boolean changed = MailBoxPaper.api().modules().enable(id);
                        if (changed && restartRequired) {
                                sender.sendMessage(Component.text(
                                                "Scheduled module '" + id + "' to be enabled on next restart.",
                                                NamedTextColor.YELLOW));
                        } else if (changed) {
                                sender.sendMessage(Component.text("Enabled module '" + id + "'.", NamedTextColor.GREEN));
                        } else if (restartRequired) {
                                sender.sendMessage(Component.text(
                                                "Module '" + id + "' is already scheduled to be enabled.",
                                                NamedTextColor.YELLOW));
                        } else {
                                sender.sendMessage(Component.text("Module '" + id + "' is already enabled.", NamedTextColor.YELLOW));
                        }
                } catch (IllegalArgumentException | IllegalStateException e) {
                        sender.sendMessage(Component.text(e.getMessage() != null ? e.getMessage() : "Failed to enable module.", NamedTextColor.RED));
                }
                return Command.SINGLE_SUCCESS;
        }

        private static int executeModuleDisable(CommandSender sender, String id) {
                try {
                        boolean restartRequired = MailBoxPaper.api().modules().find(id)
                                        .map(c -> c.descriptor().restartRequired())
                                        .orElse(false);
                        boolean changed = MailBoxPaper.api().modules().disable(id);
                        if (changed && restartRequired) {
                                sender.sendMessage(Component.text(
                                                "Scheduled module '" + id + "' to be disabled on next restart.",
                                                NamedTextColor.YELLOW));
                        } else if (changed) {
                                sender.sendMessage(Component.text("Disabled module '" + id + "'.", NamedTextColor.GREEN));
                        } else if (restartRequired) {
                                sender.sendMessage(Component.text(
                                                "Module '" + id + "' is already scheduled to be disabled.",
                                                NamedTextColor.YELLOW));
                        } else {
                                sender.sendMessage(Component.text("Module '" + id + "' is already disabled.", NamedTextColor.YELLOW));
                        }
                } catch (IllegalArgumentException | IllegalStateException e) {
                        sender.sendMessage(Component.text(e.getMessage() != null ? e.getMessage() : "Failed to disable module.", NamedTextColor.RED));
                }
                return Command.SINGLE_SUCCESS;
        }

        private static NamedTextColor stateColor(ModuleState state) {
                return switch (state) {
                        case ENABLED -> NamedTextColor.GREEN;
                        case DISABLED -> NamedTextColor.GRAY;
                        case FAILED -> NamedTextColor.RED;
                        case LOADED, DISCOVERED -> NamedTextColor.YELLOW;
                };
        }
}
