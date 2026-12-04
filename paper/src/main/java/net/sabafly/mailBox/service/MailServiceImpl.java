package net.sabafly.mailBox.service;

import net.kyori.adventure.util.TriState;
import net.sabafly.mailBox.commands.arguments.MailUserArgumentType;
import net.sabafly.mailBox.configuration.Config;
import net.sabafly.mailBox.database.Database;
import net.sabafly.mailBox.mail.IAttachment;
import net.sabafly.mailBox.mail.MailImpl;
import net.sabafly.mailBox.mail.PlayerMailUser;
import net.sabafly.mailBox.utils.EconomyUtils;
import net.sabafly.mailBox.utils.PlaceholderUtils;
import net.sabafly.mailBox.utils.ThreadUtils;
import net.sabafly.mailbox.api.event.AttachmentClaimEvent;
import net.sabafly.mailbox.api.event.MailDeleteEvent;
import net.sabafly.mailbox.api.event.MailReadEvent;
import net.sabafly.mailbox.api.event.MailSendEvent;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailDraft;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.PluginUser;
import net.sabafly.mailbox.api.model.SystemUser;
import net.sabafly.mailbox.api.query.BulkClaimResult;
import net.sabafly.mailbox.api.query.BulkOperationResult;
import net.sabafly.mailbox.api.query.MailQuery;
import net.sabafly.mailbox.api.query.Page;
import net.sabafly.mailbox.api.query.ReadFilter;
import net.sabafly.mailbox.api.service.MailService;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.jspecify.annotations.NullMarked;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;

@NullMarked
public class MailServiceImpl implements MailService {

    private final Database database;
    private final AsyncExecutor executor;
    private final Supplier<Config> configSupplier;
    private final BooleanSupplier vaultEnabledSupplier;
    private final Consumer<Event> eventDispatcher;
    private final BiConsumer<Player, Runnable> playerSyncRunner;

    public MailServiceImpl(
            Database database,
            AsyncExecutor executor,
            Supplier<Config> configSupplier,
            BooleanSupplier vaultEnabledSupplier
    ) {
        this(
                database,
                executor,
                configSupplier,
                vaultEnabledSupplier,
                event -> {
                    if (Bukkit.getServer() != null) {
                        Bukkit.getPluginManager().callEvent(event);
                    }
                },
                ThreadUtils::runSync
        );
    }

    public MailServiceImpl(
            Database database,
            AsyncExecutor executor,
            Supplier<Config> configSupplier,
            BooleanSupplier vaultEnabledSupplier,
            Consumer<Event> eventDispatcher,
            BiConsumer<Player, Runnable> playerSyncRunner
    ) {
        this.database = Objects.requireNonNull(database, "database");
        this.executor = Objects.requireNonNull(executor, "executor");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.vaultEnabledSupplier = Objects.requireNonNull(vaultEnabledSupplier, "vaultEnabledSupplier");
        this.eventDispatcher = Objects.requireNonNull(eventDispatcher, "eventDispatcher");
        this.playerSyncRunner = Objects.requireNonNull(playerSyncRunner, "playerSyncRunner");
    }

    @Override
    public CompletableFuture<Mail> send(MailDraft draft) {
        Objects.requireNonNull(draft, "draft");
        return executor.supplyAsync(() -> {
            MailSendEvent event = new MailSendEvent(draft);
            eventDispatcher.accept(event);
            if (event.isCancelled()) {
                throw MailException.cancelled("MailSendEvent was cancelled");
            }

            MailUser sender = database.getOrCreateUser(draft.sender());
            MailUser receiver = database.getOrCreateUser(draft.receiver());

            if (!(sender instanceof SystemUser || sender instanceof PluginUser)) {
                int maxCount = configSupplier.get().mail.maxMailCount;
                if (maxCount > 0 && database.countMails(receiver, TriState.NOT_SET) >= maxCount) {
                    throw MailException.mailboxFull(receiver);
                }
            }

            String subject = draft.subject();
            String content = draft.content();
            if (draft.parsePlaceholders() && receiver instanceof PlayerUser playerUser) {
                subject = PlaceholderUtils.setPlaceholder(playerUser.player(), subject);
                content = PlaceholderUtils.setPlaceholder(playerUser.player(), content);
            }

            List<IAttachment<?, ?>> internalAttachments = draft.attachments().stream()
                    .map(IAttachment::fromApi)
                    .collect(Collectors.toCollection(ArrayList::new));

            MailImpl mail = new MailImpl(
                    UUID.randomUUID(),
                    sender,
                    receiver,
                    subject,
                    content,
                    internalAttachments,
                    false,
                    LocalDateTime.now()
            );
            database.createMail(mail);
            return mail;
        });
    }

    /**
     * Player-initiated mail send with permission, capacity, attachment requirement, and Vault fee validation.
     */
    public CompletableFuture<Mail> sendFromPlayer(
            Player sender,
            MailUser receiver,
            String subject,
            String plainContent,
            List<IAttachment<?, ?>> attachments
    ) {
        Objects.requireNonNull(sender, "sender");
        Objects.requireNonNull(receiver, "receiver");
        Objects.requireNonNull(subject, "subject");
        Objects.requireNonNull(plainContent, "plainContent");
        Objects.requireNonNull(attachments, "attachments");

        if (!MailUserArgumentType.checkPermission(sender, receiver.key())) {
            return CompletableFuture.failedFuture(MailException.permissionDenied("Cannot send mail to " + receiver.key().asMinimalString()));
        }

        Config config = configSupplier.get();

        return executor.supplyAsync(() -> {
            PlayerMailUser senderUser = database.getUser(sender.getUniqueId());
            if (senderUser == null) {
                senderUser = database.getOrCreateUser(new PlayerMailUser(sender, PlayerMailUser.keyOf(sender)));
            }
            if (config.mail.maxMailCount > 0 && database.countMails(receiver, TriState.NOT_SET) >= config.mail.maxMailCount) {
                throw MailException.mailboxFull(receiver);
            }
            return senderUser;
        }).thenCompose(senderUser -> {
            CompletableFuture<Void> consumeFuture = new CompletableFuture<>();
            playerSyncRunner.accept(sender, () -> {
                try {
                    if (!attachments.stream().allMatch(a -> a.checkRequirement(sender))) {
                        consumeFuture.completeExceptionally(MailException.missingRequirements("Missing required attachment items or funds"));
                        return;
                    }

                    int totalPrice = config.mail.mailPrice + attachments.size() * config.mail.attachmentPrice;
                    boolean charged = false;
                    if (totalPrice > 0 && vaultEnabledSupplier.getAsBoolean()) {
                        var economy = EconomyUtils.getEconomy();
                        if (!economy.withdrawPlayer(sender, totalPrice).transactionSuccess()) {
                            consumeFuture.completeExceptionally(MailException.insufficientFunds("Need " + totalPrice));
                            return;
                        }
                        charged = true;
                    }

                    if (!attachments.stream().allMatch(a -> a.consumeRequirement(sender))) {
                        if (charged) {
                            EconomyUtils.getEconomy().depositPlayer(sender, totalPrice);
                        }
                        consumeFuture.completeExceptionally(MailException.missingRequirements("Failed to consume attachment requirements"));
                        return;
                    }
                    consumeFuture.complete(null);
                } catch (Throwable t) {
                    consumeFuture.completeExceptionally(t);
                }
            });

            return consumeFuture.thenCompose(_ -> {
                MailDraft draft = MailDraft.builder()
                        .sender(senderUser)
                        .receiver(receiver)
                        .subject(subject)
                        .content(MailImpl.escapeMiniMessage(plainContent))
                        .attachments(attachments)
                        .build();
                return send(draft);
            });
        });
    }

    @Override
    public CompletableFuture<Optional<Mail>> findById(UUID mailId) {
        Objects.requireNonNull(mailId, "mailId");
        return executor.supplyAsync(() -> database.getMail(mailId).map(m -> m));
    }

    @Override
    public CompletableFuture<Page<Mail>> queryInbox(MailUser owner, MailQuery query) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(query, "query");
        return executor.supplyAsync(() -> {
            long total = database.countMails(owner, query);
            List<Mail> items = List.copyOf(database.queryMails(owner, query));
            return new Page<>(items, query.page(), query.pageSize(), total);
        });
    }

    @Override
    public CompletableFuture<Long> count(MailUser owner, ReadFilter readFilter) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(readFilter, "readFilter");
        TriState state = switch (readFilter) {
            case ALL -> TriState.NOT_SET;
            case UNREAD -> TriState.FALSE;
            case READ -> TriState.TRUE;
        };
        return executor.supplyAsync(() -> (long) database.countMails(owner, state));
    }

    @Override
    public CompletableFuture<Mail> markRead(UUID mailId, boolean read) {
        Objects.requireNonNull(mailId, "mailId");
        return executor.supplyAsync(() -> {
            MailImpl mail = database.getMail(mailId)
                    .orElseThrow(() -> MailException.mailNotFound(mailId));
            if (mail.read() != read) {
                database.markMailsRead(List.of(mailId), read);
                mail.setRead(read);
                eventDispatcher.accept(new MailReadEvent(mail, read));
            }
            return mail;
        });
    }

    @Override
    public CompletableFuture<BulkOperationResult> markReadBulk(Collection<UUID> mailIds, boolean read) {
        Objects.requireNonNull(mailIds, "mailIds");
        if (mailIds.isEmpty()) {
            return CompletableFuture.completedFuture(BulkOperationResult.empty());
        }
        return executor.supplyAsync(() -> {
            List<MailImpl> mails = database.getMailsByIds(mailIds);
            List<UUID> changedIds = new ArrayList<>();
            List<UUID> skippedIds = new ArrayList<>();
            List<MailImpl> changedMails = new ArrayList<>();

            for (MailImpl mail : mails) {
                if (mail.read() == read) {
                    skippedIds.add(mail.id());
                } else {
                    changedIds.add(mail.id());
                    changedMails.add(mail);
                }
            }
            if (!changedIds.isEmpty()) {
                database.markMailsRead(changedIds, read);
                for (MailImpl mail : changedMails) {
                    mail.setRead(read);
                    eventDispatcher.accept(new MailReadEvent(mail, read));
                }
            }
            return new BulkOperationResult(changedIds.size(), skippedIds.size(), changedIds, skippedIds);
        });
    }

    @Override
    public CompletableFuture<Boolean> claimAttachment(Player player, UUID mailId, UUID attachmentId) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(mailId, "mailId");
        Objects.requireNonNull(attachmentId, "attachmentId");

        return executor.supplyAsync(() -> {
            MailImpl mail = database.getMail(mailId)
                    .orElseThrow(() -> MailException.mailNotFound(mailId));
            IAttachment<?, ?> attachment = mail.attachmentsInternal().stream()
                    .filter(a -> a.getId().equals(attachmentId))
                    .findFirst()
                    .orElseThrow(() -> MailException.attachmentNotFound(attachmentId));
            if (!attachment.canOpen()) {
                String reason = attachment.isExpired() ? "expired" : "already claimed";
                throw MailException.attachmentUnclaimable(reason);
            }
            return new MailAttachmentPair(mail, attachment);
        }).thenCompose(pair -> {
            CompletableFuture<Boolean> syncResult = new CompletableFuture<>();
            playerSyncRunner.accept(player, () -> {
                try {
                    AttachmentClaimEvent event = new AttachmentClaimEvent(player, pair.mail(), pair.attachment());
                    eventDispatcher.accept(event);
                    if (event.isCancelled()) {
                        syncResult.complete(false);
                        return;
                    }
                    pair.attachment().apply(player);
                    pair.attachment().setOpened(true);
                    syncResult.complete(true);
                } catch (Throwable t) {
                    syncResult.completeExceptionally(t);
                }
            });
            return syncResult.thenCompose(claimed -> {
                if (!claimed) {
                    return CompletableFuture.completedFuture(false);
                }
                return executor.supplyAsync(() -> {
                    database.updateMailAttachment(pair.mail(), pair.attachment());
                    return true;
                });
            });
        });
    }

    @Override
    public CompletableFuture<BulkClaimResult> claimAllAttachments(Player player, Collection<UUID> mailIds) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(mailIds, "mailIds");
        if (mailIds.isEmpty()) {
            return CompletableFuture.completedFuture(BulkClaimResult.empty());
        }

        return executor.supplyAsync(() -> {
            List<MailImpl> mails = database.getMailsByIds(mailIds);
            List<MailAttachmentPair> claimable = new ArrayList<>();
            int preSkipped = 0;

            for (MailImpl mail : mails) {
                for (IAttachment<?, ?> attachment : mail.attachmentsInternal()) {
                    if (attachment.opened()) {
                        continue;
                    }
                    if (attachment.canOpen()) {
                        claimable.add(new MailAttachmentPair(mail, attachment));
                    } else {
                        preSkipped++;
                    }
                }
            }
            return new PreparedBulkClaim(claimable, preSkipped);
        }).thenCompose(prepared -> {
            if (prepared.claimable().isEmpty()) {
                return CompletableFuture.completedFuture(new BulkClaimResult(0, 0, prepared.preSkipped()));
            }

            CompletableFuture<ExecutedBulkClaim> syncFuture = new CompletableFuture<>();
            playerSyncRunner.accept(player, () -> {
                try {
                    List<MailAttachmentPair> claimedPairs = new ArrayList<>();
                    Set<UUID> affectedMailIds = new LinkedHashSet<>();
                    int skipped = prepared.preSkipped();

                    for (MailAttachmentPair pair : prepared.claimable()) {
                        AttachmentClaimEvent event = new AttachmentClaimEvent(player, pair.mail(), pair.attachment());
                        eventDispatcher.accept(event);
                        if (((Cancellable) event).isCancelled()) {
                            skipped++;
                            continue;
                        }
                        pair.attachment().apply(player);
                        pair.attachment().setOpened(true);
                        claimedPairs.add(pair);
                        affectedMailIds.add(pair.mail().id());
                    }
                    syncFuture.complete(new ExecutedBulkClaim(claimedPairs, affectedMailIds.size(), skipped));
                } catch (Throwable t) {
                    syncFuture.completeExceptionally(t);
                }
            });

            return syncFuture.thenCompose(executed -> {
                if (executed.claimedPairs().isEmpty()) {
                    return CompletableFuture.completedFuture(new BulkClaimResult(0, 0, executed.skipped()));
                }
                return executor.supplyAsync(() -> {
                    for (MailAttachmentPair pair : executed.claimedPairs()) {
                        database.updateMailAttachment(pair.mail(), pair.attachment());
                    }
                    return new BulkClaimResult(
                            executed.mailsAffected(),
                            executed.claimedPairs().size(),
                            executed.skipped()
                    );
                });
            });
        });
    }

    @Override
    public CompletableFuture<Boolean> delete(UUID mailId, boolean force) {
        Objects.requireNonNull(mailId, "mailId");
        return executor.supplyAsync(() -> {
            MailImpl mail = database.getMail(mailId)
                    .orElseThrow(() -> MailException.mailNotFound(mailId));
            if (!force && mail.hasUnclaimedAttachments()) {
                throw MailException.attachmentUnclaimable("Mail has unclaimed attachments");
            }
            MailDeleteEvent event = new MailDeleteEvent(mail);
            eventDispatcher.accept(event);
            if (event.isCancelled()) {
                return false;
            }
            database.deleteMails(List.of(mailId));
            return true;
        });
    }

    @Override
    public CompletableFuture<BulkOperationResult> deleteBulk(Collection<UUID> mailIds, boolean skipWithUnclaimedAttachments) {
        Objects.requireNonNull(mailIds, "mailIds");
        if (mailIds.isEmpty()) {
            return CompletableFuture.completedFuture(BulkOperationResult.empty());
        }
        return executor.supplyAsync(() -> {
            List<MailImpl> mails = database.getMailsByIds(mailIds);
            List<UUID> deletableIds = new ArrayList<>();
            List<UUID> skippedIds = new ArrayList<>();

            for (MailImpl mail : mails) {
                if (skipWithUnclaimedAttachments && mail.hasUnclaimedAttachments()) {
                    skippedIds.add(mail.id());
                    continue;
                }
                MailDeleteEvent event = new MailDeleteEvent(mail);
                eventDispatcher.accept(event);
                if (event.isCancelled()) {
                    skippedIds.add(mail.id());
                    continue;
                }
                deletableIds.add(mail.id());
            }

            if (!deletableIds.isEmpty()) {
                database.deleteMails(deletableIds);
            }
            return new BulkOperationResult(deletableIds.size(), skippedIds.size(), deletableIds, skippedIds);
        });
    }

    public CompletableFuture<Void> clearNotifications(MailUser owner) {
        Objects.requireNonNull(owner, "owner");
        return executor.runAsync(() -> database.deleteAllUserNotification(owner));
    }

    private record MailAttachmentPair(MailImpl mail, IAttachment<?, ?> attachment) {
    }

    private record PreparedBulkClaim(List<MailAttachmentPair> claimable, int preSkipped) {
    }

    private record ExecutedBulkClaim(List<MailAttachmentPair> claimedPairs, int mailsAffected, int skipped) {
    }
}
