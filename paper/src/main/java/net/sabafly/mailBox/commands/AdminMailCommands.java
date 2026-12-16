package net.sabafly.mailBox.commands;

import net.sabafly.mailbox.api.storage.StoredMail;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.command.brigadier.argument.ArgumentTypes;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.util.TriState;
import net.sabafly.mailBox.MailBox;
import net.sabafly.mailBox.commands.arguments.MailUserArgumentType;
import net.sabafly.mailBox.configuration.Messages;
import net.sabafly.mailBox.mail.MailImpl;
import net.sabafly.mailBox.mail.SystemMailUser;
import net.sabafly.mailBox.service.MailServiceImpl;
import net.sabafly.mailBox.ui.core.UiComponents;
import net.sabafly.mailBox.ui.core.UiManager;
import net.sabafly.mailBox.utils.DateUtils;
import net.sabafly.mailBox.utils.EconomyUtils;
import net.sabafly.mailBox.utils.ThreadUtils;
import net.sabafly.mailbox.api.attachment.MailAttachment;
import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailMetadataKeys;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.query.AttachmentFilter;
import net.sabafly.mailbox.api.query.CodFilter;
import net.sabafly.mailbox.api.query.MailQuery;
import net.sabafly.mailbox.api.query.MailSort;
import net.sabafly.mailbox.api.query.ReadFilter;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.sabafly.mailBox.MailBox.dataStore;
import static net.sabafly.mailBox.storage.StorageFutures.await;
import static net.sabafly.mailBox.MailBox.messages;

@NullMarked
public final class AdminMailCommands {

    private static final SimpleCommandExceptionType ERROR_PLAYER_REQUIRED = new SimpleCommandExceptionType(
            () -> "Player required");
    private static final int LIST_PAGE_SIZE = 10;

    private AdminMailCommands() {
    }

    public static LiteralArgumentBuilder<CommandSourceStack> buildNode(MailServiceImpl mailService) {
        Objects.requireNonNull(mailService, "mailService");
        return Commands.literal("admin")
                .requires(source -> source.getSender().hasPermission("mailbox.inbox.others.manage"))
                .then(buildListNode(mailService))
                .then(buildInfoNode(mailService))
                .then(buildDeleteNode(mailService))
                .then(buildDeleteAllNode(mailService))
                .then(buildReadNode(mailService))
                .then(buildEditNode(mailService))
                .then(buildCodNode(mailService))
                .then(buildAttachmentNode(mailService))
                .then(buildSendNode(mailService))
                .then(buildSendAsNode(mailService))
                .then(buildMetaNode(mailService));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildListNode(MailServiceImpl mailService) {
        return Commands.literal("list")
                .then(Commands.argument("user", MailUserArgumentType.create())
                        .executes(ctx -> executeList(
                                ctx.getSource().getSender(),
                                ctx.getArgument("user", MailUser.class),
                                1,
                                "all",
                                mailService))
                        .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                .executes(ctx -> executeList(
                                        ctx.getSource().getSender(),
                                        ctx.getArgument("user", MailUser.class),
                                        ctx.getArgument("page", Integer.class),
                                        "all",
                                        mailService))
                                .then(Commands.argument("filter", StringArgumentType.word())
                                        .suggests((_, builder) -> {
                                            for (String f : List.of("all", "unread", "read", "unclaimed", "cod")) {
                                                if (f.startsWith(builder.getRemainingLowerCase())) {
                                                    builder.suggest(f);
                                                }
                                            }
                                            return builder.buildFuture();
                                        })
                                        .executes(ctx -> executeList(
                                                ctx.getSource().getSender(),
                                                ctx.getArgument("user", MailUser.class),
                                                ctx.getArgument("page", Integer.class),
                                                ctx.getArgument("filter", String.class),
                                                mailService)))));
    }

    private static int executeList(
            CommandSender sender,
            MailUser user,
            int page,
            String filterRaw,
            MailServiceImpl mailService) {
        MailQuery.Builder queryBuilder = MailQuery.builder()
                .page(page)
                .pageSize(LIST_PAGE_SIZE)
                .sort(MailSort.NEWEST_FIRST);
        switch (filterRaw.toLowerCase(Locale.ROOT)) {
            case "unread" -> queryBuilder.readFilter(ReadFilter.UNREAD);
            case "read" -> queryBuilder.readFilter(ReadFilter.READ);
            case "unclaimed" -> queryBuilder.attachmentFilter(AttachmentFilter.HAS_UNCLAIMED);
            case "cod" -> queryBuilder.codFilter(CodFilter.PENDING);
            default -> {
            }
        }
        mailService.queryInbox(user, queryBuilder.build()).whenComplete((result, err) -> {
            if (err != null) {
                replyError(sender, err);
                return;
            }
            Messages msg = messages();
            Component header = miniMessage().deserialize(msg.adminCmdHeader)
                    .append(Component.text(
                            user.key().asMinimalString() + " (" + result.totalItems() + " total, page "
                                    + result.page() + "/" + result.totalPages() + ")",
                            NamedTextColor.YELLOW));
            reply(sender, header);
            for (Mail mail : result.items()) {
                String subject = mail.subject().isBlank() ? "(no subject)" : mail.subject();
                String flags = (mail.read() ? "READ" : "UNREAD")
                        + (mail.isCod() ? ", COD=" + mail.codStatus().name() : "")
                        + (!mail.attachments().isEmpty()
                                ? ", att=" + mail.unclaimedAttachmentCount() + "/" + mail.attachments().size()
                                : "");
                reply(sender, Component.text("  ", NamedTextColor.GRAY)
                        .append(UiComponents.copyableId(mail.id(), msg))
                        .appendSpace()
                        .append(Component.text(subject, NamedTextColor.WHITE))
                        .append(Component.text(" | from " + mail.sender().name() + " | " + flags,
                                NamedTextColor.AQUA)));
            }
        });
        return Command.SINGLE_SUCCESS;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildInfoNode(MailServiceImpl mailService) {
        return Commands.literal("info")
                .then(Commands.argument("mail_id", ArgumentTypes.uuid())
                        .executes(ctx -> {
                            CommandSender sender = ctx.getSource().getSender();
                            UUID mailId = ctx.getArgument("mail_id", UUID.class);
                            mailService.findById(mailId).whenComplete((opt, err) -> {
                                if (err != null) {
                                    replyError(sender, err);
                                    return;
                                }
                                if (opt.isEmpty()) {
                                    replyPrefixed(sender, miniMessage().deserialize(
                                            messages().adminCmdMailNotFound,
                                            Placeholder.unparsed("id", mailId.toString())));
                                    return;
                                }
                                Mail mail = opt.get();
                                Messages msg = messages();
                                LocalDateTime sent = LocalDateTime.ofInstant(mail.sentAt(), ZoneId.systemDefault());
                                reply(sender, miniMessage().deserialize(msg.adminCmdHeader)
                                        .append(Component.text("Mail ", NamedTextColor.GOLD))
                                        .append(UiComponents.copyableId(mail.id(), msg)));
                                reply(sender, Component.text("  Subject: " + mail.subject(), NamedTextColor.WHITE));
                                reply(sender, Component.text(
                                        "  From: " + mail.sender().key().asMinimalString()
                                                + " -> To: " + mail.receiver().key().asMinimalString(),
                                        NamedTextColor.GRAY));
                                reply(sender, Component.text(
                                        "  Sent: " + DateUtils.format(sent)
                                                + " | Read: " + mail.read()
                                                + " | COD: " + mail.codStatus()
                                                + (mail.isCod() ? " (" + EconomyUtils.formatSafe(mail.codPrice()) + ")"
                                                        : ""),
                                        NamedTextColor.GRAY));
                                reply(sender, Component.text("  Content: " + mail.content(), NamedTextColor.WHITE));
                                reply(sender, Component.text(
                                        "  Attachments (" + mail.attachments().size() + "):", NamedTextColor.AQUA));
                                for (MailAttachment<?> att : mail.attachments()) {
                                    reply(sender, Component.text("    - ", NamedTextColor.GRAY)
                                            .append(UiComponents.copyableId(att.id(), msg))
                                            .append(Component.text(
                                                    " [" + att.type() + "] " + att.name()
                                                            + " | claimed=" + att.claimed()
                                                            + " expired=" + att.expired(),
                                                    NamedTextColor.GRAY)));
                                }
                                reply(sender, Component.text(
                                        "  Metadata (" + mail.metadata().size() + "): " + mail.metadata().asMap(),
                                        NamedTextColor.GRAY));
                            });
                            return Command.SINGLE_SUCCESS;
                        }));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildDeleteNode(MailServiceImpl mailService) {
        return Commands.literal("delete")
                .then(Commands.argument("mail_id", ArgumentTypes.uuid())
                        .executes(ctx -> {
                            CommandSender sender = ctx.getSource().getSender();
                            UUID mailId = ctx.getArgument("mail_id", UUID.class);
                            mailService.adminDelete(MailServiceImpl.actorLabel(sender), mailId, true)
                                    .whenComplete((deleted, err) -> {
                                        if (err != null) {
                                            replyError(sender, err);
                                            return;
                                        }
                                        if (Boolean.TRUE.equals(deleted)) {
                                            replyPrefixed(sender, miniMessage().deserialize(
                                                    messages().adminCmdDeleteSuccess,
                                                    Placeholder.unparsed("id", mailId.toString())));
                                        }
                                    });
                            return Command.SINGLE_SUCCESS;
                        }));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildDeleteAllNode(MailServiceImpl mailService) {
        return Commands.literal("delete-all")
                .then(Commands.argument("user", MailUserArgumentType.create())
                        .then(Commands.literal("read")
                                .executes(ctx -> executeDeleteAll(
                                        ctx.getSource().getSender(),
                                        ctx.getArgument("user", MailUser.class),
                                        true,
                                        mailService)))
                        .then(Commands.literal("all")
                                .executes(ctx -> executeDeleteAll(
                                        ctx.getSource().getSender(),
                                        ctx.getArgument("user", MailUser.class),
                                        false,
                                        mailService))));
    }

    private static int executeDeleteAll(
            CommandSender sender,
            MailUser target,
            boolean readOnly,
            MailServiceImpl mailService) {
        String actor = MailServiceImpl.actorLabel(sender);
        MailBox.executor().supplyAsync(() -> {
            List<UUID> ids = await(dataStore().mails()
                    .getMails(target, readOnly ? TriState.TRUE : TriState.NOT_SET, Integer.MAX_VALUE, 0))
                    .stream()
                    .map(StoredMail::id)
                    .toList();
            return mailService.adminDeleteBulk(actor, target, ids, true).join();
        }).whenComplete((result, err) -> {
            if (err != null) {
                replyError(sender, err);
                return;
            }
            replyPrefixed(sender, miniMessage().deserialize(
                    messages().adminCmdDeleteAllSuccess,
                    Placeholder.unparsed("count", String.valueOf(result.succeeded())),
                    Placeholder.unparsed("target", target.key().asMinimalString()),
                    Placeholder.unparsed("skipped", String.valueOf(result.skipped()))));
        });
        return Command.SINGLE_SUCCESS;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildReadNode(MailServiceImpl mailService) {
        return Commands.literal("read")
                .then(Commands.argument("mail_id", ArgumentTypes.uuid())
                        .then(Commands.argument("read", BoolArgumentType.bool())
                                .executes(ctx -> {
                                    CommandSender sender = ctx.getSource().getSender();
                                    UUID mailId = ctx.getArgument("mail_id", UUID.class);
                                    boolean read = ctx.getArgument("read", Boolean.class);
                                    mailService.adminSetRead(MailServiceImpl.actorLabel(sender), mailId, read)
                                            .whenComplete((_, err) -> {
                                                if (err != null) {
                                                    replyError(sender, err);
                                                    return;
                                                }
                                                replyPrefixed(sender, miniMessage().deserialize(
                                                        messages().adminCmdReadSuccess,
                                                        Placeholder.unparsed("id", mailId.toString()),
                                                        Placeholder.unparsed("read", String.valueOf(read))));
                                            });
                                    return Command.SINGLE_SUCCESS;
                                })));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildEditNode(MailServiceImpl mailService) {
        return Commands.literal("edit")
                .then(Commands.argument("mail_id", ArgumentTypes.uuid())
                        .then(Commands.literal("subject")
                                .then(Commands.argument("subject", StringArgumentType.greedyString())
                                        .executes(ctx -> executeEdit(
                                                ctx.getSource().getSender(),
                                                ctx.getArgument("mail_id", UUID.class),
                                                true,
                                                ctx.getArgument("subject", String.class),
                                                mailService))))
                        .then(Commands.literal("content")
                                .then(Commands.argument("content", StringArgumentType.greedyString())
                                        .executes(ctx -> executeEdit(
                                                ctx.getSource().getSender(),
                                                ctx.getArgument("mail_id", UUID.class),
                                                false,
                                                ctx.getArgument("content", String.class),
                                                mailService)))));
    }

    private static int executeEdit(
            CommandSender sender,
            UUID mailId,
            boolean editSubject,
            String value,
            MailServiceImpl mailService) {
        String actor = MailServiceImpl.actorLabel(sender);
        mailService.findById(mailId).thenCompose(opt -> {
            if (opt.isEmpty()) {
                return CompletableFuture.failedFuture(
                        net.sabafly.mailbox.api.exception.MailException.mailNotFound(mailId));
            }
            Mail mail = opt.get();
            String nextSubject = editSubject ? value : mail.subject();
            String nextContent = editSubject ? mail.content() : value;
            return mailService.adminEditMail(actor, mailId, nextSubject, nextContent);
        }).whenComplete((_, err) -> {
            if (err != null) {
                replyError(sender, err);
                return;
            }
            replyPrefixed(sender, miniMessage().deserialize(
                    messages().adminCmdEditSuccess,
                    Placeholder.unparsed("id", mailId.toString())));
        });
        return Command.SINGLE_SUCCESS;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildCodNode(MailServiceImpl mailService) {
        return Commands.literal("cod")
                .then(Commands.literal("cancel")
                        .then(Commands.argument("mail_id", ArgumentTypes.uuid())
                                .executes(ctx -> executeCodCancel(
                                        ctx.getSource().getSender(),
                                        ctx.getArgument("mail_id", UUID.class),
                                        true,
                                        mailService))
                                .then(Commands.literal("return")
                                        .executes(ctx -> executeCodCancel(
                                                ctx.getSource().getSender(),
                                                ctx.getArgument("mail_id", UUID.class),
                                                true,
                                                mailService)))
                                .then(Commands.literal("void")
                                        .executes(ctx -> executeCodCancel(
                                                ctx.getSource().getSender(),
                                                ctx.getArgument("mail_id", UUID.class),
                                                false,
                                                mailService)))));
    }

    private static int executeCodCancel(
            CommandSender sender,
            UUID mailId,
            boolean returnToSender,
            MailServiceImpl mailService) {
        mailService.adminForceCancelCod(MailServiceImpl.actorLabel(sender), mailId, returnToSender)
                .whenComplete((_, err) -> {
                    if (err != null) {
                        replyError(sender, err);
                        return;
                    }
                    replyPrefixed(sender, miniMessage().deserialize(
                            messages().adminCmdCodCancelSuccess,
                            Placeholder.unparsed("id", mailId.toString()),
                            Placeholder.unparsed("return", String.valueOf(returnToSender))));
                });
        return Command.SINGLE_SUCCESS;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildAttachmentNode(MailServiceImpl mailService) {
        return Commands.literal("attachment")
                .then(Commands.literal("reset")
                        .then(Commands.argument("mail_id", ArgumentTypes.uuid())
                                .executes(ctx -> {
                                    CommandSender sender = ctx.getSource().getSender();
                                    UUID mailId = ctx.getArgument("mail_id", UUID.class);
                                    mailService.adminResetAllAttachments(MailServiceImpl.actorLabel(sender), mailId)
                                            .whenComplete((_, err) -> {
                                                if (err != null) {
                                                    replyError(sender, err);
                                                    return;
                                                }
                                                replyPrefixed(sender, miniMessage().deserialize(
                                                        messages().adminCmdAttachmentResetSuccess,
                                                        Placeholder.unparsed("id", mailId.toString())));
                                            });
                                    return Command.SINGLE_SUCCESS;
                                })
                                .then(Commands.argument("attachment_id", ArgumentTypes.uuid())
                                        .executes(ctx -> {
                                            CommandSender sender = ctx.getSource().getSender();
                                            UUID mailId = ctx.getArgument("mail_id", UUID.class);
                                            UUID attId = ctx.getArgument("attachment_id", UUID.class);
                                            mailService.adminResetAttachment(
                                                    MailServiceImpl.actorLabel(sender), mailId, attId, null)
                                                    .whenComplete((_, err) -> {
                                                        if (err != null) {
                                                            replyError(sender, err);
                                                            return;
                                                        }
                                                        replyPrefixed(sender, miniMessage().deserialize(
                                                                messages().adminCmdAttachmentResetSuccess,
                                                                Placeholder.unparsed("id", mailId.toString())));
                                                    });
                                            return Command.SINGLE_SUCCESS;
                                        }))))
                .then(Commands.literal("remove")
                        .then(Commands.argument("mail_id", ArgumentTypes.uuid())
                                .then(Commands.argument("attachment_id", ArgumentTypes.uuid())
                                        .executes(ctx -> {
                                            CommandSender sender = ctx.getSource().getSender();
                                            UUID mailId = ctx.getArgument("mail_id", UUID.class);
                                            UUID attId = ctx.getArgument("attachment_id", UUID.class);
                                            mailService.adminRemoveAttachment(
                                                    MailServiceImpl.actorLabel(sender), mailId, attId)
                                                    .whenComplete((_, err) -> {
                                                        if (err != null) {
                                                            replyError(sender, err);
                                                            return;
                                                        }
                                                        replyPrefixed(sender, miniMessage().deserialize(
                                                                messages().adminCmdAttachmentRemoveSuccess,
                                                                Placeholder.unparsed("id", mailId.toString()),
                                                                Placeholder.unparsed("attachment_id",
                                                                        attId.toString())));
                                                    });
                                            return Command.SINGLE_SUCCESS;
                                        }))))
                .then(Commands.literal("claim")
                        .requires(source -> source.getExecutor() instanceof Player)
                        .then(Commands.argument("mail_id", ArgumentTypes.uuid())
                                .executes(ctx -> {
                                    if (!(ctx.getSource().getExecutor() instanceof Player player)) {
                                        throw ERROR_PLAYER_REQUIRED.create();
                                    }
                                    UUID mailId = ctx.getArgument("mail_id", UUID.class);
                                    mailService.findById(mailId).thenCompose(opt -> {
                                        if (opt.isEmpty()) {
                                            return CompletableFuture.failedFuture(
                                                    net.sabafly.mailbox.api.exception.MailException
                                                            .mailNotFound(mailId));
                                        }
                                        return mailService.adminClaimAllAttachments(
                                                player, opt.get().receiver(), List.of(mailId));
                                    }).whenComplete((result, err) -> {
                                        if (err != null) {
                                            replyError(player, err);
                                            return;
                                        }
                                        replyPrefixed(player, miniMessage().deserialize(
                                                messages().adminCmdAttachmentClaimSuccess,
                                                Placeholder.unparsed("id", mailId.toString()),
                                                Placeholder.unparsed("count",
                                                        String.valueOf(result.attachmentsClaimed()))));
                                    });
                                    return Command.SINGLE_SUCCESS;
                                })
                                .then(Commands.argument("attachment_id", ArgumentTypes.uuid())
                                        .executes(ctx -> {
                                            if (!(ctx.getSource().getExecutor() instanceof Player player)) {
                                                throw ERROR_PLAYER_REQUIRED.create();
                                            }
                                            UUID mailId = ctx.getArgument("mail_id", UUID.class);
                                            UUID attId = ctx.getArgument("attachment_id", UUID.class);
                                            mailService.adminClaimAttachment(player, mailId, attId)
                                                    .whenComplete((claimed, err) -> {
                                                        if (err != null) {
                                                            replyError(player, err);
                                                            return;
                                                        }
                                                        replyPrefixed(player, miniMessage().deserialize(
                                                                messages().adminCmdAttachmentClaimSuccess,
                                                                Placeholder.unparsed("id", mailId.toString()),
                                                                Placeholder.unparsed("count",
                                                                        Boolean.TRUE.equals(claimed) ? "1" : "0")));
                                                    });
                                            return Command.SINGLE_SUCCESS;
                                        }))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildSendNode(MailServiceImpl mailService) {
        return Commands.literal("send")
                .then(Commands.argument("target", MailUserArgumentType.create())
                        .then(Commands.argument("subject", StringArgumentType.string())
                                .then(Commands.argument("content", StringArgumentType.greedyString())
                                        .executes(ctx -> executeAdminSend(
                                                ctx.getSource().getSender(),
                                                SystemMailUser.SYSTEM_USER,
                                                ctx.getArgument("target", MailUser.class),
                                                ctx.getArgument("subject", String.class),
                                                ctx.getArgument("content", String.class),
                                                mailService)))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildSendAsNode(MailServiceImpl mailService) {
        return Commands.literal("send-as")
                .then(Commands.argument("sender", MailUserArgumentType.create())
                        .then(Commands.argument("target", MailUserArgumentType.create())
                                .then(Commands.argument("subject", StringArgumentType.string())
                                        .then(Commands.argument("content", StringArgumentType.greedyString())
                                                .executes(ctx -> executeAdminSend(
                                                        ctx.getSource().getSender(),
                                                        ctx.getArgument("sender", MailUser.class),
                                                        ctx.getArgument("target", MailUser.class),
                                                        ctx.getArgument("subject", String.class),
                                                        ctx.getArgument("content", String.class),
                                                        mailService))))));
    }

    private static int executeAdminSend(
            CommandSender commandSender,
            MailUser mailSender,
            MailUser receiver,
            String subject,
            String content,
            MailServiceImpl mailService) {
        mailService.adminSendMail(
                MailServiceImpl.actorLabel(commandSender),
                mailSender,
                receiver,
                subject,
                content,
                List.of(),
                0.0).whenComplete((mail, err) -> {
                    if (err != null) {
                        replyError(commandSender, err);
                        return;
                    }
                    replyPrefixed(commandSender, miniMessage().deserialize(
                            messages().adminCmdSendSuccess,
                            Placeholder.unparsed("id", mail.id().toString()),
                            Placeholder.unparsed("sender", mail.sender().key().asMinimalString()),
                            Placeholder.unparsed("target", mail.receiver().key().asMinimalString())));
                });
        return Command.SINGLE_SUCCESS;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildMetaNode(MailServiceImpl mailService) {
        return Commands.literal("meta")
                .then(Commands.literal("list")
                        .then(Commands.argument("mail_id", ArgumentTypes.uuid())
                                .executes(ctx -> {
                                    CommandSender sender = ctx.getSource().getSender();
                                    UUID mailId = ctx.getArgument("mail_id", UUID.class);
                                    mailService.findById(mailId).whenComplete((opt, err) -> {
                                        if (err != null) {
                                            replyError(sender, err);
                                            return;
                                        }
                                        if (opt.isEmpty()) {
                                            replyPrefixed(sender, miniMessage().deserialize(
                                                    messages().adminCmdMailNotFound,
                                                    Placeholder.unparsed("id", mailId.toString())));
                                            return;
                                        }
                                        Map<Key, String> map = opt.get().metadata().asMap();
                                        replyPrefixed(sender, miniMessage().deserialize(
                                                messages().adminCmdMetaListHeader,
                                                Placeholder.unparsed("id", mailId.toString()),
                                                Placeholder.unparsed("count", String.valueOf(map.size()))));
                                        for (Map.Entry<Key, String> entry : map.entrySet()) {
                                            boolean reserved = MailMetadataKeys.isReserved(entry.getKey());
                                            reply(sender, Component.text(
                                                    "  " + entry.getKey().asString() + " = " + entry.getValue()
                                                            + (reserved ? " [readonly]" : ""),
                                                    reserved ? NamedTextColor.GOLD : NamedTextColor.AQUA));
                                        }
                                    });
                                    return Command.SINGLE_SUCCESS;
                                })))
                .then(Commands.literal("set")
                        .then(Commands.argument("mail_id", ArgumentTypes.uuid())
                                .then(Commands.argument("key", ArgumentTypes.key())
                                        .then(Commands.argument("value", StringArgumentType.greedyString())
                                                .executes(ctx -> {
                                                    CommandSender sender = ctx.getSource().getSender();
                                                    UUID mailId = ctx.getArgument("mail_id", UUID.class);
                                                    Key key = ctx.getArgument("key", Key.class);
                                                    String value = ctx.getArgument("value", String.class);
                                                    if (MailMetadataKeys.isReserved(key)) {
                                                        replyPrefixed(sender, miniMessage().deserialize(
                                                                messages().adminMetadataReservedKey));
                                                        return Command.SINGLE_SUCCESS;
                                                    }
                                                    mailService.adminSetMetadata(
                                                            MailServiceImpl.actorLabel(sender), mailId, key, value)
                                                            .whenComplete((_, err) -> {
                                                                if (err != null) {
                                                                    replyError(sender, err);
                                                                    return;
                                                                }
                                                                replyPrefixed(sender, miniMessage().deserialize(
                                                                        messages().adminMetadataUpdated,
                                                                        Placeholder.unparsed("key", key.asString())));
                                                            });
                                                    return Command.SINGLE_SUCCESS;
                                                })))))
                .then(Commands.literal("remove")
                        .then(Commands.argument("mail_id", ArgumentTypes.uuid())
                                .then(Commands.argument("key", ArgumentTypes.key())
                                        .executes(ctx -> {
                                            CommandSender sender = ctx.getSource().getSender();
                                            UUID mailId = ctx.getArgument("mail_id", UUID.class);
                                            Key key = ctx.getArgument("key", Key.class);
                                            if (MailMetadataKeys.isReserved(key)) {
                                                replyPrefixed(sender, miniMessage().deserialize(
                                                        messages().adminMetadataReservedKey));
                                                return Command.SINGLE_SUCCESS;
                                            }
                                            mailService.adminRemoveMetadata(
                                                    MailServiceImpl.actorLabel(sender), mailId, key)
                                                    .whenComplete((_, err) -> {
                                                        if (err != null) {
                                                            replyError(sender, err);
                                                            return;
                                                        }
                                                        replyPrefixed(sender, miniMessage().deserialize(
                                                                messages().adminMetadataRemoved,
                                                                Placeholder.unparsed("key", key.asString())));
                                                    });
                                            return Command.SINGLE_SUCCESS;
                                        }))));
    }

    private static void replyPrefixed(CommandSender sender, Component body) {
        reply(sender, miniMessage().deserialize(messages().adminCmdHeader).append(body));
    }

    private static void replyError(CommandSender sender, Throwable err) {
        replyPrefixed(sender, miniMessage().deserialize(
                messages().adminCmdError,
                Placeholder.unparsed("error", UiManager.describeError(err))));
    }

    private static void reply(CommandSender sender, Component message) {
        if (sender instanceof Player player) {
            ThreadUtils.runSync(player, () -> player.sendMessage(message));
        } else {
            sender.sendMessage(message);
        }
    }
}
