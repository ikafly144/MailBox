package net.sabafly.mailBox.commands;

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
import net.sabafly.mailBox.MailBox;
import net.sabafly.mailBox.notification.NotificationService;
import net.sabafly.mailBox.notification.NotificationChannel;
import net.sabafly.mailBox.notification.NotificationPermissions;
import java.util.Locale;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import net.sabafly.mailBox.module.extension.CurrencyPermissions;
import net.sabafly.mailBox.module.extension.ResolvedCurrency;
import java.math.BigDecimal;
import net.sabafly.mailBox.module.extension.AttachmentCommandContributor;
import net.sabafly.mailbox.api.attachment.AttachmentFactory;
import net.sabafly.mailBox.commands.arguments.DurationArgumentType;
import net.sabafly.mailBox.commands.arguments.MailTemplateArgumentType;
import net.sabafly.mailBox.commands.arguments.MailUserArgumentType;
import net.sabafly.mailBox.mail.IAttachment;
import net.sabafly.mailBox.mail.MailTemplateImpl;
import net.sabafly.mailBox.mail.PlayerMailUser;
import net.sabafly.mailBox.mail.SystemMailUser;
import net.sabafly.mailBox.mail.attachments.AttachmentFactoryImpl;
import net.sabafly.mailBox.mail.attachments.CurrencyAttachment;
import net.sabafly.mailBox.service.MailServiceImpl;
import net.sabafly.mailBox.ui.core.UiComponents;
import net.sabafly.mailBox.ui.core.UiManager;
import net.sabafly.mailBox.utils.DateUtils;
import net.sabafly.mailBox.utils.EconomyUtils;
import net.sabafly.mailBox.utils.ThreadUtils;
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
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.sabafly.mailBox.MailBox.database;
import static net.sabafly.mailBox.MailBox.messages;

@NullMarked
public class MailCommands implements LifecycleEventHandler<ReloadableRegistrarEvent<Commands>> {

        private static final SimpleCommandExceptionType ERROR_PLAYER_REQUIRED = new SimpleCommandExceptionType(
                        () -> "Player required");
        private static final SimpleCommandExceptionType ERROR_CANNOT_SEND_YOURSELF = new SimpleCommandExceptionType(
                        () -> "You can't send mail to yourself");

        private final MailBox plugin;
        private final MailServiceImpl mailService;

        public MailCommands(MailBox plugin, MailServiceImpl mailService) {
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
                                                                        MailBox.reload();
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
                                                                        MailBox.uiManager().openTemplates(player);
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
                                                                                                                        final var template = context
                                                                                                                                        .getArgument("template",
                                                                                                                                                        MailTemplateImpl.class);
                                                                                                                        final var sendTargets = targets
                                                                                                                                        .stream()
                                                                                                                                        .map(Player::getUniqueId)
                                                                                                                                        .map(database()::<PlayerMailUser>getUser)
                                                                                                                                        .filter(Objects::nonNull)
                                                                                                                                        .toList();
                                                                                                                        if (sendTargets.size() < targets
                                                                                                                                        .size()) {
                                                                                                                                context.getSource()
                                                                                                                                                .getSender()
                                                                                                                                                .sendMessage(miniMessage()
                                                                                                                                                                .deserialize(
                                                                                                                                                                                messages().sendTemplateSomeTargetsNotFound,
                                                                                                                                                                                Placeholder.component(
                                                                                                                                                                                                "template",
                                                                                                                                                                                                miniMessage().deserialize(
                                                                                                                                                                                                                template.subject()))));
                                                                                                                        }
                                                                                                                        if (sendTargets.isEmpty()) {
                                                                                                                                context.getSource()
                                                                                                                                                .getSender()
                                                                                                                                                .sendMessage(miniMessage()
                                                                                                                                                                .deserialize(
                                                                                                                                                                                messages().sendTemplateNoTargetsFound,
                                                                                                                                                                                Placeholder.component(
                                                                                                                                                                                                "template",
                                                                                                                                                                                                miniMessage().deserialize(
                                                                                                                                                                                                                template.subject()))));
                                                                                                                                return Command.SINGLE_SUCCESS;
                                                                                                                        }
                                                                                                                        sendTargets.forEach(
                                                                                                                                        target -> MailBox
                                                                                                                                                        .api()
                                                                                                                                                        .templates()
                                                                                                                                                        .sendTemplate(template
                                                                                                                                                                        .id(),
                                                                                                                                                                        target));
                                                                                                                        context.getSource()
                                                                                                                                        .getSender()
                                                                                                                                        .sendMessage(miniMessage()
                                                                                                                                                        .deserialize(
                                                                                                                                                                        messages().sendTemplateSuccess,
                                                                                                                                                                        Placeholder.component(
                                                                                                                                                                                        "count",
                                                                                                                                                                                        Component.text(sendTargets
                                                                                                                                                                                                        .size())),
                                                                                                                                                                        Placeholder.component(
                                                                                                                                                                                        "template",
                                                                                                                                                                                        miniMessage().deserialize(
                                                                                                                                                                                                        template.subject()))));
                                                                                                                        return sendTargets
                                                                                                                                        .size();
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
                                                                                                        if (database().existsMailTemplateBySubject(subject)) {
                                                                                                                context.getSource()
                                                                                                                                .getSender()
                                                                                                                                .sendMessage(miniMessage()
                                                                                                                                                .deserialize(
                                                                                                                                                                messages().templateAlreadyExists,
                                                                                                                                                                Placeholder.component(
                                                                                                                                                                                "subject",
                                                                                                                                                                                miniMessage().deserialize(
                                                                                                                                                                                                subject)),
                                                                                                                                                                Placeholder.component(
                                                                                                                                                                                "template",
                                                                                                                                                                                miniMessage().deserialize(
                                                                                                                                                                                                subject))));
                                                                                                                return Command.SINGLE_SUCCESS;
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
                                                                                                        database().createMailTemplate(
                                                                                                                        template);
                                                                                                        context.getSource()
                                                                                                                        .getSender()
                                                                                                                        .sendMessage(miniMessage()
                                                                                                                                        .deserialize(
                                                                                                                                                        messages().templateCreateSuccess,
                                                                                                                                                        Placeholder.component(
                                                                                                                                                                        "template",
                                                                                                                                                                        miniMessage().deserialize(
                                                                                                                                                                                        template.subject()))));
                                                                                                        return Command.SINGLE_SUCCESS;
                                                                                                })))
                                                                .then(Commands.literal("delete")
                                                                                .requires(context -> context.getSender()
                                                                                                .hasPermission("mailbox.template.delete"))
                                                                                .then(Commands.argument("template",
                                                                                                new MailTemplateArgumentType())
                                                                                                .executes(context -> {
                                                                                                        var template = context
                                                                                                                        .getArgument("template",
                                                                                                                                        MailTemplateImpl.class);
                                                                                                        database().deleteMailTemplate(
                                                                                                                        template);
                                                                                                        context.getSource()
                                                                                                                        .getSender()
                                                                                                                        .sendMessage(miniMessage()
                                                                                                                                        .deserialize(
                                                                                                                                                        messages().templateDeleteSuccess,
                                                                                                                                                        Placeholder.component(
                                                                                                                                                                        "template",
                                                                                                                                                                        miniMessage().deserialize(
                                                                                                                                                                                        template.subject()))));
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
                                                                                                                                        var template = context
                                                                                                                                                        .getArgument("template",
                                                                                                                                                                        MailTemplateImpl.class);
                                                                                                                                        String oldSubject = template
                                                                                                                                                        .subject();
                                                                                                                                        String newSubject = context
                                                                                                                                                        .getArgument("new_subject",
                                                                                                                                                                        String.class);
                                                                                                                                        if (database().existsMailTemplateBySubject(newSubject)) {
                                                                                                                                                context.getSource()
                                                                                                                                                                .getSender()
                                                                                                                                                                .sendMessage(miniMessage()
                                                                                                                                                                                .deserialize(
                                                                                                                                                                                                messages().templateAlreadyExists,
                                                                                                                                                                                                Placeholder.component(
                                                                                                                                                                                                                "subject",
                                                                                                                                                                                                                miniMessage().deserialize(
                                                                                                                                                                                                                                newSubject)),
                                                                                                                                                                                                Placeholder.component(
                                                                                                                                                                                                                "template",
                                                                                                                                                                                                                miniMessage().deserialize(
                                                                                                                                                                                                                                newSubject))));
                                                                                                                                                return Command.SINGLE_SUCCESS;
                                                                                                                                        }
                                                                                                                                        template.setSubject(
                                                                                                                                                        newSubject);
                                                                                                                                        database().updateMailTemplate(
                                                                                                                                                        template);
                                                                                                                                        context.getSource()
                                                                                                                                                        .getSender()
                                                                                                                                                        .sendMessage(miniMessage()
                                                                                                                                                                        .deserialize(
                                                                                                                                                                                        messages().templateEditSubjectSuccess,
                                                                                                                                                                                        Placeholder.component(
                                                                                                                                                                                                        "template",
                                                                                                                                                                                                        miniMessage().deserialize(
                                                                                                                                                                                                                        newSubject)),
                                                                                                                                                                                        Placeholder.component(
                                                                                                                                                                                                        "old_subject",
                                                                                                                                                                                                        miniMessage().deserialize(
                                                                                                                                                                                                                        oldSubject)),
                                                                                                                                                                                        Placeholder.component(
                                                                                                                                                                                                        "new_subject",
                                                                                                                                                                                                        miniMessage().deserialize(
                                                                                                                                                                                                                        newSubject))));
                                                                                                                                        return Command.SINGLE_SUCCESS;
                                                                                                                                })))
                                                                                                .then(Commands.literal(
                                                                                                                "content")
                                                                                                                .then(Commands.argument(
                                                                                                                                "new_content",
                                                                                                                                ArgumentTypes.component())
                                                                                                                                .executes(context -> {
                                                                                                                                        var template = context
                                                                                                                                                        .getArgument("template",
                                                                                                                                                                        MailTemplateImpl.class);
                                                                                                                                        Component newContent = context
                                                                                                                                                        .getArgument("new_content",
                                                                                                                                                                        Component.class);
                                                                                                                                        template.setContent(
                                                                                                                                                        miniMessage().serialize(
                                                                                                                                                                        newContent));
                                                                                                                                        database().updateMailTemplate(
                                                                                                                                                        template);
                                                                                                                                        context.getSource()
                                                                                                                                                        .getSender()
                                                                                                                                                        .sendMessage(miniMessage()
                                                                                                                                                                        .deserialize(
                                                                                                                                                                                        messages().templateEditContentSuccess,
                                                                                                                                                                                        Placeholder.component(
                                                                                                                                                                                                        "template",
                                                                                                                                                                                                        miniMessage().deserialize(
                                                                                                                                                                                                                        template.subject()))));
                                                                                                                                        return Command.SINGLE_SUCCESS;
                                                                                                                                })))
                                                                                                .then(Commands.literal(
                                                                                                                "sender")
                                                                                                                .then(Commands.argument(
                                                                                                                                "new_sender",
                                                                                                                                MailUserArgumentType
                                                                                                                                                .create())
                                                                                                                                .executes(context -> {
                                                                                                                                        var template = context
                                                                                                                                                        .getArgument("template",
                                                                                                                                                                        MailTemplateImpl.class);
                                                                                                                                        var newSender = context
                                                                                                                                                        .getArgument("new_sender",
                                                                                                                                                                        MailUser.class);
                                                                                                                                        template.setSender(
                                                                                                                                                        newSender);
                                                                                                                                        database().updateMailTemplate(
                                                                                                                                                        template);
                                                                                                                                        context.getSource()
                                                                                                                                                        .getSender()
                                                                                                                                                        .sendMessage(miniMessage()
                                                                                                                                                                        .deserialize(
                                                                                                                                                                                        messages().templateEditSenderSuccess,
                                                                                                                                                                                        Placeholder.component(
                                                                                                                                                                                                        "template",
                                                                                                                                                                                                        miniMessage().deserialize(
                                                                                                                                                                                                                        template.subject())),
                                                                                                                                                                                        Placeholder.component(
                                                                                                                                                                                                        "sender",
                                                                                                                                                                                                        miniMessage().deserialize(
                                                                                                                                                                                                                        newSender.name()))));
                                                                                                                                        return Command.SINGLE_SUCCESS;
                                                                                                                                })))
                                                                                                .then(Commands.literal(
                                                                                                                "cod")
                                                                                                                .then(Commands.argument(
                                                                                                                                "price",
                                                                                                                                DoubleArgumentType
                                                                                                                                                .doubleArg(0.0))
                                                                                                                                .executes(context -> {
                                                                                                                                        var template = context
                                                                                                                                                        .getArgument("template",
                                                                                                                                                                        MailTemplateImpl.class);
                                                                                                                                        double price = context
                                                                                                                                                        .getArgument("price",
                                                                                                                                                                        Double.class);
                                                                                                                                        if (!Double.isFinite(
                                                                                                                                                        price)
                                                                                                                                                        || price < 0.0) {
                                                                                                                                                context.getSource()
                                                                                                                                                                .getSender()
                                                                                                                                                                .sendMessage(miniMessage()
                                                                                                                                                                                .deserialize(messages().composeInvalidCodPrice));
                                                                                                                                                return Command.SINGLE_SUCCESS;
                                                                                                                                        }
                                                                                                                                        if (price > 0.0 && database()
                                                                                                                                                        .getTemplateAttachments(
                                                                                                                                                                        template)
                                                                                                                                                        .stream()
                                                                                                                                                        .anyMatch(a -> a.getType().equals(AttachmentType.CURRENCY))) {
                                                                                                                                                context.getSource()
                                                                                                                                                                .getSender()
                                                                                                                                                                .sendMessage(miniMessage()
                                                                                                                                                                                .deserialize(messages().templateCodVaultForbidden));
                                                                                                                                                return Command.SINGLE_SUCCESS;
                                                                                                                                        }
                                                                                                                                        template.setCodPrice(
                                                                                                                                                        price);
                                                                                                                                        database().updateMailTemplate(
                                                                                                                                                        template);
                                                                                                                                        context.getSource()
                                                                                                                                                        .getSender()
                                                                                                                                                        .sendMessage(miniMessage()
                                                                                                                                                                        .deserialize(
                                                                                                                                                                                        messages().templateEditCodSuccess,
                                                                                                                                                                                        Placeholder.component(
                                                                                                                                                                                                        "template",
                                                                                                                                                                                                        miniMessage().deserialize(
                                                                                                                                                                                                                        template.subject())),
                                                                                                                                                                                        Placeholder.unparsed(
                                                                                                                                                                                                        "price",
                                                                                                                                                                                                        EconomyUtils.formatSafe(
                                                                                                                                                                                                                        price))));
                                                                                                                                        return Command.SINGLE_SUCCESS;
                                                                                                                                })))
                                                                                                .then(Commands.literal(
                                                                                                                "attachment")
                                                                                                                .then(Commands.literal(
                                                                                                                                "list")
                                                                                                                                .executes(context -> {
                                                                                                                                        var template = context
                                                                                                                                                        .getArgument("template",
                                                                                                                                                                        MailTemplateImpl.class);
                                                                                                                                        var attachments = database()
                                                                                                                                                        .getTemplateAttachments(
                                                                                                                                                                        template);
                                                                                                                                        if (attachments.isEmpty()) {
                                                                                                                                                context.getSource()
                                                                                                                                                                .getSender()
                                                                                                                                                                .sendMessage(miniMessage()
                                                                                                                                                                                .deserialize(
                                                                                                                                                                                                messages().templateNoAttachments,
                                                                                                                                                                                                Placeholder.component(
                                                                                                                                                                                                                "template",
                                                                                                                                                                                                                miniMessage().deserialize(
                                                                                                                                                                                                                                template.subject()))));
                                                                                                                                        } else {
                                                                                                                                                context.getSource()
                                                                                                                                                                .getSender()
                                                                                                                                                                .sendMessage(miniMessage()
                                                                                                                                                                                .deserialize(
                                                                                                                                                                                                messages().templateAttachmentList,
                                                                                                                                                                                                Placeholder.component(
                                                                                                                                                                                                                "template",
                                                                                                                                                                                                                miniMessage().deserialize(
                                                                                                                                                                                                                                template.subject())),
                                                                                                                                                                                                Placeholder.component(
                                                                                                                                                                                                                "attachments",
                                                                                                                                                                                                                Component.join(
                                                                                                                                                                                                                                JoinConfiguration
                                                                                                                                                                                                                                                .separator(Component
                                                                                                                                                                                                                                                                .newline()),
                                                                                                                                                                                                                                Streams.mapWithIndex(
                                                                                                                                                                                                                                                attachments.stream()
                                                                                                                                                                                                                                                                .map(Attachment::format),
                                                                                                                                                                                                                                                (element, idx) -> Component
                                                                                                                                                                                                                                                                .text((idx + 1) + ": ")
                                                                                                                                                                                                                                                                .append(element))
                                                                                                                                                                                                                                                .toList()))));
                                                                                                                                        }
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
                                                                                                                                                        var template = context
                                                                                                                                                                        .getArgument("template",
                                                                                                                                                                                        MailTemplateImpl.class);
                                                                                                                                                        int index = context
                                                                                                                                                                        .getArgument("attachment_index",
                                                                                                                                                                                        Integer.class)
                                                                                                                                                                        - 1;
                                                                                                                                                        var attachments = database()
                                                                                                                                                                        .getTemplateAttachments(
                                                                                                                                                                                        template);
                                                                                                                                                        if (index < 0 || index >= attachments
                                                                                                                                                                        .size()) {
                                                                                                                                                                context.getSource()
                                                                                                                                                                                .getSender()
                                                                                                                                                                                .sendMessage(miniMessage()
                                                                                                                                                                                                .deserialize(
                                                                                                                                                                                                                messages().invalidAttachmentIndex,
                                                                                                                                                                                                                Placeholder.component(
                                                                                                                                                                                                                                "index",
                                                                                                                                                                                                                                Component.text(index
                                                                                                                                                                                                                                                + 1))));
                                                                                                                                                                return Command.SINGLE_SUCCESS;
                                                                                                                                                        }
                                                                                                                                                        var attachment = attachments
                                                                                                                                                                        .get(index);
                                                                                                                                                        database().deleteTemplateAttachment(
                                                                                                                                                                        template,
                                                                                                                                                                        attachment);
                                                                                                                                                        context.getSource()
                                                                                                                                                                        .getSender()
                                                                                                                                                                        .sendMessage(miniMessage()
                                                                                                                                                                                        .deserialize(
                                                                                                                                                                                                        messages().templateAttachmentDeleteSuccess,
                                                                                                                                                                                                        Placeholder.component(
                                                                                                                                                                                                                        "template",
                                                                                                                                                                                                                        miniMessage().deserialize(
                                                                                                                                                                                                                                        template.subject())),
                                                                                                                                                                                                        Placeholder.component(
                                                                                                                                                                                                                        "attachment",
                                                                                                                                                                                                                        attachment.format())));
                                                                                                                                                        return Command.SINGLE_SUCCESS;
                                                                                                                                                })))))))
                                                .then(buildAnnounceNode())
                                                .then(AdminMailCommands.buildNode(mailService))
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
                                .requires(ctx -> MailBox.tryExtensions()
                                                .map(ext -> CurrencyPermissions.hasAnyCurrencyPermission(
                                                                ctx.getSender(), ext.availableCurrencies()))
                                                .orElse(false))
                                .then(attachmentIcon(
                                                Commands.argument("amount", StringArgumentType.word())
                                                                .then(attachmentIcon(
                                                                                Commands.argument("currency", StringArgumentType.string())
                                                                                                .suggests((ctx, builder) -> {
                                                                                                        String remaining = builder.getRemainingLowerCase();
                                                                                                        String stripped = remaining.startsWith("\"") ? remaining.substring(1) : remaining;
                                                                                                        MailBox.tryExtensions().ifPresent(ext -> {
                                                                                                                for (ResolvedCurrency resolved : ext.availableCurrencies()) {
                                                                                                                        if (!CurrencyPermissions.hasPermission(ctx.getSource().getSender(), resolved.id())) {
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
                MailBox.tryExtensions().ifPresent(ext -> {
                        for (AttachmentCommandContributor contributor : ext.attachmentCommandContributors()) {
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
                if (!CurrencyAttachment.isValidPlainLength(amount)) {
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
                        var template = context.getArgument("template", MailTemplateImpl.class);
                        var attachment = attachmentGetter.apply(context).build();
                        if (template.codPrice() > 0.0 && attachment.type().equals(AttachmentType.CURRENCY)) {
                                context.getSource().getSender().sendMessage(
                                                miniMessage().deserialize(messages().templateCodVaultForbidden));
                                return Command.SINGLE_SUCCESS;
                        }
                        IAttachment<?, ?> internal = IAttachment.templateFromApi(attachment);
                        if (internal instanceof CurrencyAttachment currencyAttachment) {
                                CurrencyId requestedId = currencyAttachment.content().currency();
                                CurrencyId targetId = requestedId != null
                                                ? requestedId
                                                : EconomyUtils.resolve(null).map(ResolvedCurrency::id).orElse(null);
                                if (targetId == null || !CurrencyPermissions.hasPermission(context.getSource().getSender(), targetId)) {
                                        String requiredNode = targetId != null
                                                        ? CurrencyPermissions.permissionNode(targetId)
                                                        : CurrencyPermissions.WILDCARD;
                                        throw new SimpleCommandExceptionType(
                                                        () -> "Missing permission: " + requiredNode)
                                                        .create();
                                }
                                if (requestedId == null) {
                                        internal = currencyAttachment.withCurrency(targetId);
                                }
                        }
                        database().createTemplateAttachment(template, internal);
                        context.getSource().getSender().sendMessage(miniMessage().deserialize(
                                        messages().templateAttachmentAddSuccess,
                                        Placeholder.component("template",
                                                        miniMessage().deserialize(template.subject())),
                                        Placeholder.component("attachment", attachment.format())));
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
                                                                context.getArgument("template", MailTemplateImpl.class),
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
                                                                                context.getArgument("template", MailTemplateImpl.class),
                                                                                context.getArgument("until", String.class)))));
        }

        private static int executeAnnounce(
                        CommandSender sender,
                        MailTemplateImpl template,
                        @org.jspecify.annotations.Nullable String untilRaw) {
                var msg = messages();
                LocalDateTime now = LocalDateTime.now();
                LocalDateTime endAt;
                try {
                        endAt = DateUtils.parseEndAt(untilRaw, now);
                } catch (IllegalArgumentException e) {
                        sender.sendMessage(miniMessage().deserialize(
                                        msg.templateAnnounceInvalidEndAtError,
                                        Placeholder.unparsed("format", MailBox.config().mail.dateFormat)));
                        return Command.SINGLE_SUCCESS;
                }
                if (endAt != null && !endAt.isAfter(now)) {
                        sender.sendMessage(miniMessage().deserialize(msg.templateAnnouncePastEndAtError));
                        return Command.SINGLE_SUCCESS;
                }
                MailBox.api().templates().announce(template.id(), endAt).whenComplete((announcement, err) -> {
                        Runnable replyTask = () -> {
                                if (err != null) {
                                        sender.sendMessage(Component.text(
                                                        UiManager.describeError(err),
                                                        net.kyori.adventure.text.format.NamedTextColor.RED));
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
                        };
                        if (sender instanceof Player player) {
                                ThreadUtils.runSync(player, replyTask);
                        } else {
                                replyTask.run();
                        }
                });
                return Command.SINGLE_SUCCESS;
        }

        private static LiteralArgumentBuilder<CommandSourceStack> buildInboxNode() {
                return Commands.literal("inbox")
                                .requires(source -> source.getExecutor() instanceof Player)
                                .requires(source -> source.getSender().hasPermission("mailbox.inbox"))
                                .executes(context -> {
                                        if (!(context.getSource().getExecutor() instanceof Player player)) {
                                                throw ERROR_PLAYER_REQUIRED.create();
                                        }
                                        MailBox.uiManager().openInbox(player);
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
                                                                        var user = context.getArgument("source",
                                                                                        MailUser.class);
                                                                        MailBox.uiManager().openInbox(player, user);
                                                                        return Command.SINGLE_SUCCESS;
                                                                })));
        }

        private static LiteralArgumentBuilder<CommandSourceStack> buildSendMailNode() {
                return Commands.literal("sendmail")
                                .requires(context -> context.getSender().hasPermission("mailbox.send"))
                                .executes(context -> {
                                        if (!(context.getSource().getExecutor() instanceof Player player)) {
                                                throw ERROR_PLAYER_REQUIRED.create();
                                        }
                                        MailBox.uiManager().openCompose(player, null);
                                        return Command.SINGLE_SUCCESS;
                                })
                                .then(Commands.argument("to", MailUserArgumentType.withPermission())
                                                .executes(context -> {
                                                        if (!(context.getSource()
                                                                        .getExecutor() instanceof Player player)) {
                                                                throw ERROR_PLAYER_REQUIRED.create();
                                                        }
                                                        var user = context.getArgument("to", MailUser.class);
                                                        if (player.getUniqueId().equals(user.id())
                                                                        && !player.hasPermission("mailbox.admin")) {
                                                                throw ERROR_CANNOT_SEND_YOURSELF.create();
                                                        }
                                                        MailBox.uiManager().openCompose(player, user);
                                                        return Command.SINGLE_SUCCESS;
                                                }));
        }


        private static LiteralArgumentBuilder<CommandSourceStack> buildNotifyNode() {
                return Commands.literal("notify")
                                .requires(ctx -> ctx.getExecutor() instanceof Player)
                                .executes(context -> {
                                        if (!(context.getSource().getExecutor() instanceof Player player)) {
                                                throw ERROR_PLAYER_REQUIRED.create();
                                        }
                                        MailBox.uiManager().openNotificationSettings(player);
                                        return Command.SINGLE_SUCCESS;
                                })
                                .then(Commands.literal("list")
                                                .executes(context -> {
                                                        if (!(context.getSource().getExecutor() instanceof Player player)) {
                                                                throw ERROR_PLAYER_REQUIRED.create();
                                                        }
                                                        var msg = messages();
                                                        MailBox.notificationService().listChannelStatuses(player)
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
                                        var cfg = MailBox.config();
                                        var subject = ctx.getSource().getExecutor() instanceof Player p ? p : ctx.getSource().getSender();
                                        MailBox.tryExtensions().ifPresent(ext -> {
                                                for (NotificationChannel channel : ext.availableNotificationChannels()) {
                                                        String canonicalId = channel.id().trim().toLowerCase(Locale.ROOT);
                                                        if (cfg.notification.channel(canonicalId).enabled
                                                                        && (!requirePermission || NotificationPermissions.hasPermission(subject, canonicalId))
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
                MailBox.notificationService().toggleChannel(player, channelId, null)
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
                                        Component channelName = MailBox.tryExtensions()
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
                MailBox.notificationService().requestEnableChannel(player, channelId, null)
                                .whenComplete((result, err) -> ThreadUtils.runSync(player, () -> {
                                        if (err != null) {
                                                player.sendMessage(Component.text(UiManager.describeError(err), NamedTextColor.RED));
                                                return;
                                        }
                                        Component channelName = MailBox.tryExtensions()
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
                MailBox.notificationService().disableChannel(player, channelId)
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
                                        Component channelName = MailBox.tryExtensions()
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
                for (ModuleContainer container : MailBox.api().modules().all()) {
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
                var modules = MailBox.api().modules().all().stream()
                                .sorted(java.util.Comparator.comparing(c -> c.descriptor().id()))
                                .toList();
                if (modules.isEmpty()) {
                        sender.sendMessage(Component.text("No MailBox modules registered.", NamedTextColor.GRAY));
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
                var found = MailBox.api().modules().find(id);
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
                        boolean changed = MailBox.api().modules().enable(id);
                        if (changed) {
                                sender.sendMessage(Component.text("Enabled module '" + id + "'.", NamedTextColor.GREEN));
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
                        boolean changed = MailBox.api().modules().disable(id);
                        if (changed) {
                                sender.sendMessage(Component.text("Disabled module '" + id + "'.", NamedTextColor.GREEN));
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
