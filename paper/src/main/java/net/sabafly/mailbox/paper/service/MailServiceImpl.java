package net.sabafly.mailbox.paper.service;

import net.sabafly.mailbox.paper.storage.PaperAttachmentCodec;
import net.sabafly.mailbox.common.concurrent.AsyncExecutor;
import net.sabafly.mailbox.common.service.UserLifecycleGuard;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CompletionException;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.util.TriState;
import com.google.common.base.Preconditions;
import net.sabafly.mailbox.paper.commands.arguments.MailUserArgumentType;
import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.common.storage.StorageMapper;
import net.sabafly.mailbox.api.storage.DataStore;
import static net.sabafly.mailbox.common.storage.StorageFutures.await;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import net.sabafly.mailbox.paper.mail.IAttachment;
import net.sabafly.mailbox.common.mail.MailImpl;
import net.sabafly.mailbox.paper.mail.PlayerMailUser;
import net.sabafly.mailbox.common.model.SystemMailUser;
import net.sabafly.mailbox.paper.mail.attachments.ItemAttachment;
import net.sabafly.mailbox.paper.mail.attachments.CurrencyAttachment;
import net.sabafly.mailbox.paper.mail.attachments.UnknownAttachment;
import net.sabafly.mailbox.api.extension.ResolvedCurrency;
import net.sabafly.mailbox.common.module.extension.CurrencyPermissions;
import net.sabafly.mailbox.paper.utils.EconomyUtils;
import net.sabafly.mailbox.paper.utils.PlaceholderUtils;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import net.sabafly.mailbox.api.event.AttachmentClaimEvent;
import net.sabafly.mailbox.api.event.MailCodExpireEvent;
import net.sabafly.mailbox.api.event.MailCodPayEvent;
import net.sabafly.mailbox.api.event.MailCodRejectEvent;
import net.sabafly.mailbox.api.event.MailDeleteEvent;
import net.sabafly.mailbox.api.event.MailMetadataUpdateEvent;
import net.sabafly.mailbox.api.event.EventBus;
import net.sabafly.mailbox.api.event.MailBoxEvent;
import net.sabafly.mailbox.api.event.MailReadEvent;
import net.sabafly.mailbox.api.event.MailSendEvent;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.CodStatus;
import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailDraft;
import net.sabafly.mailbox.api.model.MailMetadata;
import net.sabafly.mailbox.api.model.MailMetadataKeys;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.PluginUser;
import net.sabafly.mailbox.api.model.SystemUser;
import net.sabafly.mailbox.api.query.BulkClaimResult;
import net.sabafly.mailbox.api.query.BulkOperationResult;
import net.sabafly.mailbox.api.query.MailQuery;
import net.sabafly.mailbox.api.query.MailSort;
import net.sabafly.mailbox.api.query.MetadataFilter;
import net.sabafly.mailbox.api.query.Page;
import net.sabafly.mailbox.api.query.ReadFilter;
import net.sabafly.mailbox.api.service.MailService;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@NullMarked
public class MailServiceImpl implements MailService {

  private static final Logger AUDIT_LOGGER = LoggerFactory.getLogger(MailServiceImpl.class);

  public interface EconomyOperations {
    boolean has(Player player, double amount);

    boolean withdraw(Player player, double amount);

    boolean deposit(Player player, double amount);

    String format(double amount);

    default @Nullable ResolvedCurrency capturePrimaryCurrency() {
      return null;
    }

    static EconomyOperations vaultDefault() {
      return new EconomyOperations() {
        @Override
        public @Nullable ResolvedCurrency capturePrimaryCurrency() {
          return EconomyUtils.resolve(null).orElse(null);
        }

        @Override
        public boolean has(Player player, double amount) {
          return EconomyUtils.primary().has(player.getUniqueId(), BigDecimal.valueOf(amount));
        }

        @Override
        public boolean withdraw(Player player, double amount) {
          return EconomyUtils.primary().withdraw(player.getUniqueId(), BigDecimal.valueOf(amount));
        }

        @Override
        public boolean deposit(Player player, double amount) {
          return EconomyUtils.primary().deposit(player.getUniqueId(), BigDecimal.valueOf(amount));
        }

        @Override
        public String format(double amount) {
          return EconomyUtils.formatSafe(amount);
        }
      };
    }
  }

  @FunctionalInterface
  public interface PayoutAttachmentFactory {
    IAttachment<?, ?> create(double amount, @Nullable Duration expireDuration);

    default IAttachment<?, ?> create(double amount, @Nullable CurrencyId currency, @Nullable Duration expireDuration) {
      return create(amount, expireDuration);
    }

    static PayoutAttachmentFactory vaultDefault() {
      return new PayoutAttachmentFactory() {
        @Override
        public IAttachment<?, ?> create(double amount, @Nullable Duration expireDuration) {
          return create(amount, null, expireDuration);
        }

        @Override
        public IAttachment<?, ?> create(double amount, @Nullable CurrencyId currency, @Nullable Duration expireDuration) {
          CurrencyAttachment attachment = CurrencyAttachment.createNew(BigDecimal.valueOf(amount), currency);
          attachment.setExpireDuration(expireDuration);
          return attachment;
        }
      };
    }
  }

  private final DataStore dataStore;
  private final StorageMapper mapper;
  private final AsyncExecutor executor;
  private final Supplier<Config> configSupplier;
  private final BooleanSupplier vaultEnabledSupplier;
  private final Consumer<MailBoxEvent> eventDispatcher;
  @FunctionalInterface
  public interface PlayerSyncScheduler {
    boolean schedule(Player player, Runnable task, Runnable retired);
  }

  private volatile PlayerSyncScheduler playerSyncScheduler;

  public void setPlayerSyncScheduler(PlayerSyncScheduler playerSyncScheduler) {
    this.playerSyncScheduler = Objects.requireNonNull(playerSyncScheduler, "playerSyncScheduler");
  }

  private void runPlayerSync(Player player, Runnable task) {
    playerSyncScheduler.schedule(player, task, () -> {});
  }
  private final Supplier<Messages> messagesSupplier;
  private final EconomyOperations economyOperations;
  private final PayoutAttachmentFactory payoutAttachmentFactory;
  private final Consumer<UUID> statsInvalidator;
  private final Object[] metadataLocks = createMetadataLocks();
  private volatile UserLifecycleGuard lifecycleGuard = new UserLifecycleGuard();

  public void setLifecycleGuard(UserLifecycleGuard lifecycleGuard) {
    this.lifecycleGuard = Objects.requireNonNull(lifecycleGuard, "lifecycleGuard");
  }

  private static Object[] createMetadataLocks() {
    Object[] locks = new Object[64];
    for (int i = 0; i < locks.length; i++) {
      locks[i] = new Object();
    }
    return locks;
  }

  private Object metadataLock(UUID mailId) {
    return metadataLocks[Math.floorMod(mailId.hashCode(), metadataLocks.length)];
  }

  public MailServiceImpl(DataStore dataStore, AsyncExecutor executor,
      Supplier<Config> configSupplier,
      BooleanSupplier vaultEnabledSupplier) {
    this(dataStore, executor, configSupplier, vaultEnabledSupplier, _ -> {},
        (player, task) -> ThreadUtils.runSync(player, task));
    this.playerSyncScheduler = ThreadUtils::runSync;
  }

  public MailServiceImpl(DataStore dataStore, AsyncExecutor executor,
      Supplier<Config> configSupplier,
      BooleanSupplier vaultEnabledSupplier,
      Consumer<MailBoxEvent> eventDispatcher,
      BiConsumer<Player, Runnable> playerSyncRunner) {
    this(dataStore, executor, configSupplier, vaultEnabledSupplier,
        eventDispatcher, playerSyncRunner,
        () -> net.sabafly.mailbox.paper.MailBoxPaper.tryMessages().orElseGet(
            Messages::new),
        EconomyOperations.vaultDefault(),
        PayoutAttachmentFactory.vaultDefault());
  }

  public MailServiceImpl(DataStore dataStore, AsyncExecutor executor,
      Supplier<Config> configSupplier,
      BooleanSupplier vaultEnabledSupplier,
      Consumer<MailBoxEvent> eventDispatcher,
      BiConsumer<Player, Runnable> playerSyncRunner,
      Supplier<Messages> messagesSupplier,
      EconomyOperations economyOperations,
      PayoutAttachmentFactory payoutAttachmentFactory) {
    this(dataStore, executor, configSupplier, vaultEnabledSupplier,
        eventDispatcher, playerSyncRunner, messagesSupplier,
        economyOperations, payoutAttachmentFactory, _ -> {});
  }

  public MailServiceImpl(DataStore dataStore, AsyncExecutor executor,
      Supplier<Config> configSupplier,
      BooleanSupplier vaultEnabledSupplier,
      Consumer<MailBoxEvent> eventDispatcher,
      BiConsumer<Player, Runnable> playerSyncRunner,
      Supplier<Messages> messagesSupplier,
      EconomyOperations economyOperations,
      PayoutAttachmentFactory payoutAttachmentFactory,
      Consumer<UUID> statsInvalidator) {
    this(dataStore, PaperAttachmentCodec.DEFAULT_MAPPER, executor, configSupplier, vaultEnabledSupplier,
        eventDispatcher, playerSyncRunner, messagesSupplier, economyOperations,
        payoutAttachmentFactory, statsInvalidator);
  }

  public MailServiceImpl(DataStore dataStore, StorageMapper mapper, AsyncExecutor executor,
      Supplier<Config> configSupplier,
      BooleanSupplier vaultEnabledSupplier,
      Consumer<MailBoxEvent> eventDispatcher,
      BiConsumer<Player, Runnable> playerSyncRunner,
      Supplier<Messages> messagesSupplier,
      EconomyOperations economyOperations,
      PayoutAttachmentFactory payoutAttachmentFactory,
      Consumer<UUID> statsInvalidator) {
    this.dataStore = Objects.requireNonNull(dataStore, "dataStore");
    this.mapper = Objects.requireNonNull(mapper, "mapper");
    this.executor = Objects.requireNonNull(executor, "executor");
    this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
    this.vaultEnabledSupplier = Objects.requireNonNull(vaultEnabledSupplier, "vaultEnabledSupplier");
    this.eventDispatcher = Objects.requireNonNull(eventDispatcher, "eventDispatcher");
    Objects.requireNonNull(playerSyncRunner, "playerSyncRunner");
    this.playerSyncScheduler = (player, task, retired) -> {
      playerSyncRunner.accept(player, task);
      return true;
    };
    this.messagesSupplier = Objects.requireNonNull(messagesSupplier, "messagesSupplier");
    this.economyOperations = Objects.requireNonNull(economyOperations, "economyOperations");
    this.payoutAttachmentFactory = Objects.requireNonNull(
        payoutAttachmentFactory, "payoutAttachmentFactory");
    this.statsInvalidator = Objects.requireNonNull(statsInvalidator, "statsInvalidator");
  }

  public MailServiceImpl(DataStore dataStore, AsyncExecutor executor,
      Supplier<Config> configSupplier,
      BooleanSupplier vaultEnabledSupplier,
      EventBus eventBus,
      Consumer<UUID> statsInvalidator) {
    this(dataStore, executor, configSupplier, vaultEnabledSupplier,
        Objects.requireNonNull(eventBus, "eventBus")::post,
        (player, task) -> ThreadUtils.runSync(player, task),
        () -> net.sabafly.mailbox.paper.MailBoxPaper.tryMessages().orElseGet(Messages::new),
        EconomyOperations.vaultDefault(),
        PayoutAttachmentFactory.vaultDefault(),
        statsInvalidator);
    this.playerSyncScheduler = ThreadUtils::runSync;
  }

  @Override
  public CompletableFuture<Mail> send(MailDraft draft) {
    Objects.requireNonNull(draft, "draft");
    return sendInternal(draft, MailMetadata.of(MailMetadataKeys.SOURCE, MailMetadataKeys.SOURCE_API));
  }

  public CompletableFuture<Mail> sendFromTemplate(MailDraft draft, UUID templateId) {
    Objects.requireNonNull(draft, "draft");
    Objects.requireNonNull(templateId, "templateId");
    MailMetadata systemMetadata = MailMetadata.builder()
        .put(MailMetadataKeys.SOURCE, MailMetadataKeys.SOURCE_TEMPLATE)
        .put(MailMetadataKeys.TEMPLATE_ID, templateId)
        .build();
    return sendInternal(draft, systemMetadata);
  }

  private CompletableFuture<Mail> sendInternal(MailDraft draft, MailMetadata systemMetadata) {
    Objects.requireNonNull(draft, "draft");
    Objects.requireNonNull(systemMetadata, "systemMetadata");
    return executor.supplyAsync(() -> {
      Config cfg = configSupplier.get();
      boolean isCod = draft.codPrice() > 0.0;
      if (isCod && (!cfg.cod.enabled || !vaultEnabledSupplier.getAsBoolean())) {
        throw MailException.codDisabled(
            "Cash on Delivery requires Vault economy and cod.enabled=true");
      }

      MailMetadata mergedMetadata = draft.metadata().toBuilder()
          .putAll(systemMetadata)
          .build();

      MailSendEvent event = new MailSendEvent(draft, mergedMetadata);
      eventDispatcher.accept(event);
      if (event.isCancelled()) {
        throw MailException.cancelled("MailSendEvent was cancelled");
      }

      UUID senderId = resolveCanonicalUserId(draft.sender());
      UUID receiverId = resolveCanonicalUserId(draft.receiver());
      UserLifecycleGuard guard = this.lifecycleGuard;
      guard.acquireSend(senderId, receiverId);
      try {
        MailUser sender = resolveActiveUser(draft.sender(), senderId);
        MailUser receiver = resolveActiveUser(draft.receiver(), receiverId);

        if (!(sender instanceof SystemUser || sender instanceof PluginUser)) {
          int maxCount = cfg.mail.maxMailCount;
          if (maxCount > 0 &&
              await(dataStore.mails().countMails(receiver, TriState.NOT_SET)) >= maxCount) {
            throw MailException.mailboxFull(receiver);
          }
        }

        String subject = draft.subject();
        String content = draft.content();
        if (draft.parsePlaceholders() && receiver instanceof PlayerUser playerUser) {
          OfflinePlayer offlinePlayer = playerUser instanceof PlayerMailUser pmu
              ? pmu.player()
              : (Bukkit.getServer() != null ? Bukkit.getOfflinePlayer(playerUser.id()) : null);
          if (offlinePlayer != null) {
            subject = PlaceholderUtils.setPlaceholder(offlinePlayer, subject);
            content = PlaceholderUtils.setPlaceholder(offlinePlayer, content);
          }
        }

        List<IAttachment<?, ?>> internalAttachments = draft.attachments()
            .stream()
            .map(IAttachment::fromApi)
            .collect(Collectors.toCollection(ArrayList::new));

        LocalDateTime now = LocalDateTime.now();
        CodStatus codStatus = isCod ? CodStatus.PENDING : CodStatus.NONE;
        @Nullable
        LocalDateTime codExpiresAt = null;
        if (isCod) {
          Duration expireDuration = draft.codExpireDuration() != null
              ? draft.codExpireDuration()
              : cfg.cod.getExpirationDuration();
          if (expireDuration != null) {
            codExpiresAt = now.plus(expireDuration);
          }
        }

        MailImpl mail = new MailImpl(UUID.randomUUID(), sender, receiver, subject, content,
            internalAttachments, false, now, draft.codPrice(),
            codStatus, codExpiresAt, null, mergedMetadata);
        await(dataStore.mails().createMail(mapper.toStoredMail(mail)));
        statsInvalidator.accept(mail.receiver().id());
        return mail;
      } finally {
        guard.releaseSend(senderId, receiverId);
      }
    });
  }

  /**
   * Player-initiated mail send with permission, capacity, attachment
   * requirement, and Vault fee validation.
   */
  public CompletableFuture<Mail> sendFromPlayer(Player sender, MailUser receiver, String subject,
      String plainContent, List<IAttachment<?, ?>> attachments) {
    return sendFromPlayer(sender, receiver, subject, plainContent, attachments,
        0.0, null);
  }

  /**
   * Player-initiated mail send with optional Cash on Delivery (COD) price.
   */
  public CompletableFuture<Mail> sendFromPlayer(Player sender, MailUser receiver, String subject,
      String plainContent, List<IAttachment<?, ?>> attachments,
      double codPrice) {
    return sendFromPlayer(sender, receiver, subject, plainContent, attachments, codPrice, null);
  }

  /**
   * Player-initiated mail send with optional Cash on Delivery (COD) price and
   * reply target mail ID.
   */
  public CompletableFuture<Mail> sendFromPlayer(Player sender, MailUser receiver, String subject,
      String plainContent, List<IAttachment<?, ?>> attachments,
      double codPrice, @Nullable UUID replyToMailId) {
    Objects.requireNonNull(sender, "sender");
    Objects.requireNonNull(receiver, "receiver");
    Objects.requireNonNull(subject, "subject");
    Objects.requireNonNull(plainContent, "plainContent");
    Objects.requireNonNull(attachments, "attachments");

    if (!Double.isFinite(codPrice) || codPrice < 0.0) {
      return CompletableFuture.failedFuture(
          MailException.codInvalidAmount("COD price must be >= 0"));
    }

    if (!MailUserArgumentType.checkPermission(sender, receiver.key())) {
      return CompletableFuture.failedFuture(MailException.permissionDenied(
          "Cannot send mail to " + receiver.key().asMinimalString()));
    }

    for (IAttachment<?, ?> attachment : attachments) {
      if (attachment instanceof CurrencyAttachment currencyAttachment) {
        @Nullable CurrencyId requestedId = currencyAttachment.content().currency();
        @Nullable CurrencyId targetId = requestedId != null
            ? requestedId
            : EconomyUtils.resolve(null).map(ResolvedCurrency::id).orElse(null);
        if (targetId != null && !CurrencyPermissions.hasPermission(sender::permissionValue, targetId)) {
          return CompletableFuture.failedFuture(MailException.permissionDenied(
              "Missing " + CurrencyPermissions.permissionNode(targetId) + " permission"));
        }
      }
    }

    Config config = configSupplier.get();
    boolean isCod = codPrice > 0.0;
    if (isCod) {
      if (!config.cod.enabled || !vaultEnabledSupplier.getAsBoolean()) {
        return CompletableFuture.failedFuture(
            MailException.codDisabled("Cash on Delivery is disabled"));
      }
      if (!sender.hasPermission("mailbox.cod.send")) {
        return CompletableFuture.failedFuture(MailException.permissionDenied(
            "Missing mailbox.cod.send permission"));
      }
      if (codPrice < config.cod.minPrice ||
          (config.cod.maxPrice > 0.0 && codPrice > config.cod.maxPrice)) {
        return CompletableFuture.failedFuture(MailException.codInvalidAmount(
            "COD price must be >= " + config.cod.minPrice +
                (config.cod.maxPrice > 0.0 ? " and <= " + config.cod.maxPrice
                    : "")));
      }
      if (attachments.isEmpty()) {
        return CompletableFuture.failedFuture(MailException.missingRequirements(
            "COD mail requires at least one attachment"));
      }
      if (attachments.stream().anyMatch(
          a -> a.getType().equals(AttachmentType.CURRENCY))) {
        return CompletableFuture.failedFuture(MailException.codInvalidAmount(
            "COD mail cannot include currency attachments"));
      }
    }

    return executor
        .supplyAsync(() -> {
          PlayerUser senderUser = requireActivePlayerUser(sender.getUniqueId());
          MailUser resolvedReceiver = resolveActiveUser(receiver);
          if (config.mail.maxMailCount > 0 &&
              await(dataStore.mails().countMails(resolvedReceiver, TriState.NOT_SET)) >= config.mail.maxMailCount) {
            throw MailException.mailboxFull(resolvedReceiver);
          }
          return senderUser;
        })
        .thenCompose(senderUser -> {
          CompletableFuture<ConsumedSendResources> consumeFuture = new CompletableFuture<>();
          runPlayerSync(sender, () -> {
            try {
              if (!attachments.stream().allMatch(
                  a -> a.checkRequirement(sender))) {
                consumeFuture.completeExceptionally(
                    MailException.missingRequirements(
                        "Missing required attachment items or funds"));
                return;
              }

              World world = sender.getWorld();
              @Nullable
              String senderWorld = world != null ? world.getName() : null;

              double sendFee = (isCod && !sender.hasPermission("mailbox.cod.fee.bypass"))
                  ? Math.max(0.0, config.cod.sendFee)
                  : 0.0;
              double totalPrice = config.mail.mailPrice +
                  attachments.size() * config.mail.attachmentPrice + sendFee;
              boolean charged = false;
              @Nullable ResolvedCurrency feeCurrency = null;
              if (totalPrice > 0.0 && vaultEnabledSupplier.getAsBoolean()) {
                feeCurrency = economyOperations.capturePrimaryCurrency();
                boolean withdrewFee = feeCurrency != null
                    ? feeCurrency.withdraw(sender.getUniqueId(), senderWorld, totalPrice)
                    : economyOperations.withdraw(sender, totalPrice);
                if (!withdrewFee) {
                  consumeFuture.completeExceptionally(
                      MailException.insufficientFunds(
                          "Need " + (feeCurrency != null
                              ? feeCurrency.format(totalPrice)
                              : economyOperations.format(totalPrice))));
                  return;
                }
                charged = true;
              }

              List<IAttachment<?, ?>> consumed = new ArrayList<>();
              List<IAttachment<?, ?>> deliveredAttachments = new ArrayList<>(attachments.size());
              Map<IAttachment<?, ?>, ResolvedCurrency> attachmentCurrencies = new java.util.IdentityHashMap<>();
              for (IAttachment<?, ?> attachment : attachments) {
                boolean ok;
                @Nullable ResolvedCurrency attCurrency = null;
                if (attachment instanceof CurrencyAttachment va) {
                  attCurrency = EconomyUtils.resolve(va.content().currency()).orElse(null);
                  if (attCurrency != null && !CurrencyPermissions.hasPermission(sender::permissionValue, attCurrency.id())) {
                    rollbackSendResources(sender, charged ? totalPrice : 0.0, feeCurrency,
                        consumed, attachmentCurrencies, senderWorld);
                    consumeFuture.completeExceptionally(
                        MailException.permissionDenied(
                            "Missing " + CurrencyPermissions.permissionNode(attCurrency.id()) + " permission"));
                    return;
                  }
                  ok = attCurrency != null
                      && attCurrency.withdraw(sender.getUniqueId(), senderWorld, va.content().amount());
                } else {
                  ok = attachment.consumeRequirement(sender);
                }
                if (!ok) {
                  rollbackSendResources(sender, charged ? totalPrice : 0.0, feeCurrency,
                      consumed, attachmentCurrencies, senderWorld);
                  consumeFuture.completeExceptionally(
                      MailException.missingRequirements(
                          "Failed to consume attachment requirements"));
                  return;
                }
                consumed.add(attachment);
                if (attCurrency != null) {
                  attachmentCurrencies.put(attachment, attCurrency);
                }
                if (attachment instanceof CurrencyAttachment va
                        && va.content().currency() == null
                        && attCurrency != null) {
                  deliveredAttachments.add(va.withCurrency(attCurrency.id()));
                } else {
                  deliveredAttachments.add(attachment);
                }
              }
              consumeFuture.complete(new ConsumedSendResources(
                  charged ? totalPrice : 0.0, feeCurrency, consumed, deliveredAttachments,
                  attachmentCurrencies, senderWorld));
            } catch (Throwable t) {
              consumeFuture.completeExceptionally(t);
            }
          });

          return consumeFuture.thenCompose(resources -> {
            MailDraft draft = MailDraft.builder()
                .sender(senderUser)
                .receiver(receiver)
                .subject(subject)
                .content(MailImpl.escapeMiniMessage(plainContent))
                .attachments(resources.deliveredAttachments())
                .codPrice(codPrice)
                .build();
            MailMetadata.Builder metaBuilder = MailMetadata.builder()
                .put(MailMetadataKeys.SOURCE, MailMetadataKeys.SOURCE_PLAYER)
                .put(MailMetadataKeys.SEND_FEE, resources.chargedAmount());
            if (resources.senderWorld() != null && !resources.senderWorld().isBlank()) {
              metaBuilder.put(MailMetadataKeys.SENDER_WORLD, resources.senderWorld());
            }
            if (replyToMailId != null) {
              metaBuilder.put(MailMetadataKeys.REPLY_TO, replyToMailId);
            }
            CompletableFuture<Mail> result = new CompletableFuture<>();
            sendInternal(draft, metaBuilder.build()).whenComplete((mail, err) -> {
              if (err == null) {
                result.complete(mail);
                return;
              }
              if (resources.chargedAmount() > 0.0 ||
                  !resources.consumedAttachments().isEmpty()) {
                CompletableFuture<Void> refundFuture = new CompletableFuture<>();
                runPlayerSync(sender, () -> {
                  try {
                    rollbackSendResources(sender, resources.chargedAmount(),
                        resources.feeCurrency(), resources.consumedAttachments(),
                        resources.attachmentCurrencies(), resources.senderWorld());
                  } finally {
                    refundFuture.complete(null);
                  }
                });
                refundFuture.whenComplete(
                    (_,
                        _) -> result.completeExceptionally(unwrapCompletion(err)));
              } else {
                result.completeExceptionally(unwrapCompletion(err));
              }
            });
            return result;
          });
        });
  }

  private void rollbackSendResources(
      Player sender,
      double chargedAmount,
      @Nullable ResolvedCurrency feeCurrency,
      List<IAttachment<?, ?>> consumed,
      Map<IAttachment<?, ?>, ResolvedCurrency> attachmentCurrencies,
      @Nullable String withdrawalWorld) {
    if (chargedAmount > 0.0) {
      try {
        if (feeCurrency != null) {
          feeCurrency.deposit(sender.getUniqueId(), withdrawalWorld, chargedAmount);
        } else {
          economyOperations.deposit(sender, chargedAmount);
        }
      } catch (Throwable t) {
        net.sabafly.mailbox.paper.MailBoxPaper.logger().error("Failed to refund mail send fee ({}) to {}", chargedAmount, sender.getUniqueId(), t);
      }
    }
    for (IAttachment<?, ?> attachment : consumed) {
      if (attachment instanceof ItemAttachment itemAttachment) {
        sender.give(itemAttachment.itemStack().clone());
      } else if (attachment instanceof CurrencyAttachment vaultAttachment) {
        try {
          ResolvedCurrency captured = attachmentCurrencies.get(vaultAttachment);
          if (captured != null) {
            captured.deposit(sender.getUniqueId(), withdrawalWorld, vaultAttachment.content().amount());
          } else {
            economyOperations.deposit(sender, vaultAttachment.content().amount().doubleValue());
          }
        } catch (Throwable t) {
          net.sabafly.mailbox.paper.MailBoxPaper.logger().error("Failed to refund vault attachment ({}) to {}",
              vaultAttachment.content().amount(), sender.getUniqueId(), t);
        }
      }
    }
  }

  @Override
  public CompletableFuture<Optional<Mail>> findById(UUID mailId) {
    Objects.requireNonNull(mailId, "mailId");
    return dataStore.mails().getMail(mailId).thenApply(opt -> opt.map(mapper::fromStoredMail).map(m -> (Mail) m));
  }

  @Override
  public CompletableFuture<Page<Mail>> queryInbox(MailUser owner,
      MailQuery query) {
    Objects.requireNonNull(owner, "owner");
    Objects.requireNonNull(query, "query");
    return executor.supplyAsync(() -> {
      long total = await(dataStore.mails().countMails(owner, query));
      List<Mail> items = List.copyOf(mapper.fromStoredMails(await(dataStore.mails().queryMails(owner, query))));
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
    return dataStore.mails().countMails(owner, state).thenApply(Integer::longValue);
  }

  @Override
  public CompletableFuture<Mail> markRead(UUID mailId, boolean read) {
    Objects.requireNonNull(mailId, "mailId");
    return executor.supplyAsync(() -> {
      MailImpl mail = await(dataStore.mails().getMail(mailId)).map(mapper::fromStoredMail).orElseThrow(
          () -> MailException.mailNotFound(mailId));
      if (mail.read() != read) {
        await(dataStore.mails().markMailsRead(List.of(mailId), read));
        mail.setRead(read);
        statsInvalidator.accept(mail.receiver().id());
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
      List<MailImpl> mails = mapper.fromStoredMails(await(dataStore.mails().getMailsByIds(mailIds)));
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
        await(dataStore.mails().markMailsRead(changedIds, read));
        Set<UUID> affectedReceivers = new LinkedHashSet<>();
        for (MailImpl mail : changedMails) {
          mail.setRead(read);
          affectedReceivers.add(mail.receiver().id());
          eventDispatcher.accept(new MailReadEvent(mail, read));
        }
        affectedReceivers.forEach(statsInvalidator);
      }
      return new BulkOperationResult(changedIds.size(), skippedIds.size(),
          changedIds, skippedIds);
    });
  }

  private static @Nullable Player findOnlinePlayer(UUID playerId) {
    return Bukkit.getServer() != null ? Bukkit.getPlayer(playerId) : null;
  }

  @Override
  public CompletableFuture<Boolean> claimAttachment(UUID playerId, UUID mailId,
      UUID attachmentId) {
    Objects.requireNonNull(playerId, "playerId");
    Objects.requireNonNull(mailId, "mailId");
    Objects.requireNonNull(attachmentId, "attachmentId");
    Player player = findOnlinePlayer(playerId);
    if (player == null) {
      return CompletableFuture.failedFuture(MailException.userNotFound("Online player " + playerId));
    }
    return claimAttachment(player, mailId, attachmentId);
  }

  public CompletableFuture<Boolean> claimAttachment(Player player, UUID mailId,
      UUID attachmentId) {
    return claimAttachmentInternal(player, mailId, attachmentId, true);
  }

  private CompletableFuture<Boolean> claimAttachmentInternal(Player player, UUID mailId,
      UUID attachmentId, boolean requireActiveUser) {
    Objects.requireNonNull(player, "player");
    Objects.requireNonNull(mailId, "mailId");
    Objects.requireNonNull(attachmentId, "attachmentId");

    return executor
        .supplyAsync(() -> {
          if (requireActiveUser) {
            requireActivePlayerUser(player.getUniqueId());
          }
          MailImpl mail = await(dataStore.mails().getMail(mailId)).map(mapper::fromStoredMail).orElseThrow(
              () -> MailException.mailNotFound(mailId));
          if (mail.isCodPending()) {
            throw MailException.codPaymentRequired(mailId);
          }
          if (!mail.canClaimAttachments()) {
            throw MailException.codStateInvalid(
                "Attachments cannot be claimed when COD status is " +
                    mail.codStatus());
          }
          CommonAttachment<?> attachment = mail.attachmentsInternal()
              .stream()
              .filter(a -> a.getId().equals(attachmentId))
              .findFirst()
              .orElseThrow(
                  () -> MailException.attachmentNotFound(attachmentId));
          if (!attachment.canOpen()) {
            String reason = attachment.isExpired() ? "expired" : "already claimed";
            throw MailException.attachmentUnclaimable(reason);
          }
          if (!await(dataStore.attachments().tryClaimMailAttachment(attachmentId))) {
            throw MailException.attachmentUnclaimable("already claimed");
          }
          return new MailAttachmentPair(mail, attachment);
        })
        .thenCompose(pair -> {
          CompletableFuture<Boolean> syncResult = new CompletableFuture<>();
          try {
            runPlayerSync(player, () -> {
              try {
                AttachmentClaimEvent event = new AttachmentClaimEvent(
                    player.getUniqueId(), pair.mail(), pair.attachment());
                eventDispatcher.accept(event);
                if (event.isCancelled()) {
                  syncResult.complete(false);
                  return;
                }
                IAttachment.asPaper(pair.attachment()).apply(player);
                pair.attachment().setOpened(true);
                syncResult.complete(true);
              } catch (Throwable t) {
                syncResult.completeExceptionally(t);
              }
            });
          } catch (Throwable t) {
            syncResult.completeExceptionally(t);
          }
          return syncResult.handle((claimed, err) -> {
            if (err != null) {
              return executor.supplyAsync(() -> {
                try {
                  await(dataStore.attachments().setMailAttachmentOpened(pair.attachment().getId(), false));
                } catch (Throwable rollbackErr) {
                  err.addSuppressed(rollbackErr);
                }
                return err;
              }).thenCompose(CompletableFuture::<Boolean>failedFuture);
            }
            if (!Boolean.TRUE.equals(claimed)) {
              return executor.supplyAsync(() -> {
                await(dataStore.attachments().setMailAttachmentOpened(pair.attachment().getId(), false));
                return false;
              });
            }
            return executor.supplyAsync(() -> {
              statsInvalidator.accept(pair.mail().receiver().id());
              return true;
            });
          }).thenCompose(Function.identity());
        });
  }

  @Override
  public CompletableFuture<BulkClaimResult> claimAllAttachments(UUID playerId, Collection<UUID> mailIds) {
    Objects.requireNonNull(playerId, "playerId");
    Objects.requireNonNull(mailIds, "mailIds");
    Player player = findOnlinePlayer(playerId);
    if (player == null) {
      return CompletableFuture.failedFuture(MailException.userNotFound("Online player " + playerId));
    }
    return claimAllAttachments(player, mailIds);
  }

  public CompletableFuture<BulkClaimResult> claimAllAttachments(Player player, Collection<UUID> mailIds) {
    return claimAllAttachmentsInternal(player, mailIds, true);
  }

  private CompletableFuture<BulkClaimResult> claimAllAttachmentsInternal(
      Player player, Collection<UUID> mailIds, boolean requireActiveUser) {
    Objects.requireNonNull(player, "player");
    Objects.requireNonNull(mailIds, "mailIds");
    if (mailIds.isEmpty()) {
      return CompletableFuture.completedFuture(BulkClaimResult.empty());
    }

    return executor
        .supplyAsync(() -> {
          if (requireActiveUser) {
            requireActivePlayerUser(player.getUniqueId());
          }
          List<MailImpl> mails = mapper.fromStoredMails(await(dataStore.mails().getMailsByIds(mailIds)));
          List<MailAttachmentPair> claimable = new ArrayList<>();
          int preSkipped = 0;

          try {
            for (MailImpl mail : mails) {
              if (!mail.canClaimAttachments()) {
                for (CommonAttachment<?> attachment : mail.attachmentsInternal()) {
                  if (!attachment.opened()) {
                    preSkipped++;
                  }
                }
                continue;
              }
              for (CommonAttachment<?> attachment : mail.attachmentsInternal()) {
                if (attachment.opened()) {
                  continue;
                }
                if (attachment.canOpen()) {
                  if (await(dataStore.attachments().tryClaimMailAttachment(attachment.getId()))) {
                    claimable.add(new MailAttachmentPair(mail, attachment));
                  } else {
                    preSkipped++;
                  }
                } else {
                  preSkipped++;
                }
              }
            }
          } catch (Throwable t) {
            for (MailAttachmentPair reserved : claimable) {
              try {
                await(dataStore.attachments().setMailAttachmentOpened(reserved.attachment().getId(), false));
              } catch (Throwable rollbackErr) {
                t.addSuppressed(rollbackErr);
              }
            }
            throw t;
          }
          return new PreparedBulkClaim(claimable, preSkipped);
        })
        .thenCompose(prepared -> {
          if (prepared.claimable().isEmpty()) {
            return CompletableFuture.completedFuture(
                new BulkClaimResult(0, 0, prepared.preSkipped()));
          }

          CompletableFuture<ExecutedBulkClaim> syncFuture = new CompletableFuture<>();
          try {
            runPlayerSync(player, () -> {
              List<MailAttachmentPair> claimedPairs = new ArrayList<>();
              List<MailAttachmentPair> rollbackPairs = new ArrayList<>();
              Set<UUID> affectedMailIds = new LinkedHashSet<>();
              int skipped = prepared.preSkipped();
              @Nullable Throwable failure = null;
              int index = 0;
              boolean currentApplied = false;
              try {
                for (; index < prepared.claimable().size(); index++) {
                  currentApplied = false;
                  MailAttachmentPair pair = prepared.claimable().get(index);
                  AttachmentClaimEvent event = new AttachmentClaimEvent(
                      player.getUniqueId(), pair.mail(), pair.attachment());
                  eventDispatcher.accept(event);
                  if (event.isCancelled()) {
                    skipped++;
                    rollbackPairs.add(pair);
                    continue;
                  }
                  IAttachment.asPaper(pair.attachment()).apply(player);
                  currentApplied = true;
                  pair.attachment().setOpened(true);
                  claimedPairs.add(pair);
                  affectedMailIds.add(pair.mail().id());
                }
              } catch (Throwable t) {
                failure = t;
                int rollbackStart = currentApplied ? index + 1 : index;
                for (int remaining = rollbackStart; remaining < prepared.claimable().size(); remaining++) {
                  rollbackPairs.add(prepared.claimable().get(remaining));
                }
              }
              syncFuture.complete(new ExecutedBulkClaim(
                  claimedPairs, rollbackPairs, affectedMailIds.size(), skipped, failure));
            });
          } catch (Throwable t) {
            syncFuture.complete(new ExecutedBulkClaim(
                List.of(), prepared.claimable(), 0, prepared.preSkipped(), t));
          }

          return syncFuture.thenCompose(executed -> {
            if (executed.claimedPairs().isEmpty() && executed.rollbackPairs().isEmpty()) {
              if (executed.failure() != null) {
                return CompletableFuture.failedFuture(executed.failure());
              }
              return CompletableFuture.completedFuture(
                  new BulkClaimResult(0, 0, executed.skipped()));
            }
            return executor.supplyAsync(() -> {
              @Nullable Throwable rollbackFailure = null;
              for (MailAttachmentPair pair : executed.rollbackPairs()) {
                try {
                  await(dataStore.attachments().setMailAttachmentOpened(pair.attachment().getId(), false));
                } catch (Throwable t) {
                  if (rollbackFailure == null) {
                    rollbackFailure = t;
                  } else {
                    rollbackFailure.addSuppressed(t);
                  }
                }
              }
              Set<UUID> affectedReceivers = new LinkedHashSet<>();
              for (MailAttachmentPair pair : executed.claimedPairs()) {
                affectedReceivers.add(pair.mail().receiver().id());
              }
              affectedReceivers.forEach(statsInvalidator);
              if (rollbackFailure != null) {
                if (executed.failure() != null) {
                  executed.failure().addSuppressed(rollbackFailure);
                } else {
                  return rollbackFailure;
                }
              }
              return executed.failure();
            }).thenCompose(err -> err != null
                ? CompletableFuture.failedFuture(err)
                : CompletableFuture.completedFuture(new BulkClaimResult(
                    executed.mailsAffected(),
                    executed.claimedPairs().size(),
                    executed.skipped())));
          });
        });
  }

  @Override
  public CompletableFuture<Boolean> delete(UUID mailId, boolean force) {
    Objects.requireNonNull(mailId, "mailId");
    return executor.supplyAsync(() -> {
      MailImpl mail = await(dataStore.mails().getMail(mailId)).map(mapper::fromStoredMail).orElseThrow(
          () -> MailException.mailNotFound(mailId));
      if (!force && mail.isCodPending()) {
        throw MailException.codPaymentRequired(mailId);
      }
      if (!force && mail.hasUnclaimedAttachments()) {
        throw MailException.attachmentUnclaimable(
            "Mail has unclaimed attachments");
      }
      MailDeleteEvent event = new MailDeleteEvent(mail);
      eventDispatcher.accept(event);
      if (event.isCancelled()) {
        return false;
      }
      await(dataStore.mails().deleteMails(List.of(mailId)));
      statsInvalidator.accept(mail.receiver().id());
      return true;
    });
  }

  @Override
  public CompletableFuture<BulkOperationResult> deleteBulk(Collection<UUID> mailIds,
      boolean skipWithUnclaimedAttachments) {
    Objects.requireNonNull(mailIds, "mailIds");
    if (mailIds.isEmpty()) {
      return CompletableFuture.completedFuture(BulkOperationResult.empty());
    }
    return executor.supplyAsync(() -> {
      List<MailImpl> mails = mapper.fromStoredMails(await(dataStore.mails().getMailsByIds(mailIds)));
      List<UUID> deletableIds = new ArrayList<>();
      List<UUID> skippedIds = new ArrayList<>();
      Set<UUID> affectedReceivers = new LinkedHashSet<>();

      for (MailImpl mail : mails) {
        if (skipWithUnclaimedAttachments &&
            (mail.isCodPending() || mail.hasUnclaimedAttachments())) {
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
        affectedReceivers.add(mail.receiver().id());
      }

      if (!deletableIds.isEmpty()) {
        await(dataStore.mails().deleteMails(deletableIds));
        affectedReceivers.forEach(statsInvalidator);
      }
      return new BulkOperationResult(deletableIds.size(), skippedIds.size(),
          deletableIds, skippedIds);
    });
  }

  @Override
  public CompletableFuture<Mail> payCod(UUID payerId, UUID mailId) {
    Objects.requireNonNull(payerId, "payerId");
    Objects.requireNonNull(mailId, "mailId");
    Player payer = findOnlinePlayer(payerId);
    if (payer == null) {
      return CompletableFuture.failedFuture(MailException.userNotFound("Online player " + payerId));
    }
    return payCod(payer, mailId);
  }

  public CompletableFuture<Mail> payCod(Player payer, UUID mailId) {
    Objects.requireNonNull(payer, "payer");
    Objects.requireNonNull(mailId, "mailId");

    UUID payerId = payer.getUniqueId();
    UserLifecycleGuard guard = this.lifecycleGuard;
    AtomicReference<@Nullable UUID> guardedSenderId = new AtomicReference<>();
    try {
      guard.acquireSend(payerId, payerId);
    } catch (MailException e) {
      return CompletableFuture.failedFuture(e);
    }

    CompletableFuture<Mail> internalFuture = executor
        .supplyAsync(() -> {
          requireActivePlayerUser(payer.getUniqueId());
          Config cfg = configSupplier.get();
          if (!cfg.cod.enabled || !vaultEnabledSupplier.getAsBoolean()) {
            throw MailException.codDisabled(
                "Cash on Delivery requires Vault economy and cod.enabled=true");
          }
          MailImpl mail = await(dataStore.mails().getMail(mailId)).map(mapper::fromStoredMail).orElseThrow(
              () -> MailException.mailNotFound(mailId));
          if (!mail.receiver().id().equals(payer.getUniqueId())) {
            throw MailException.permissionDenied(
                "Only the mail receiver can pay COD");
          }
          if (mail.codStatus() != CodStatus.PENDING) {
            throw MailException.codStateInvalid("COD status is " +
                mail.codStatus());
          }
          LocalDateTime now = LocalDateTime.now();
          if (mail.codExpiresTime() != null &&
              !mail.codExpiresTime().isAfter(now)) {
            throw MailException.codStateInvalid("COD mail has expired");
          }
          boolean hasUnsupportedAttachment = mail.attachments().stream()
              .anyMatch(attachment -> attachment instanceof UnknownAttachment);
          if (hasUnsupportedAttachment) {
            throw MailException.codStateInvalid(
                "COD mail contains unsupported attachments that cannot be claimed");
          }
          double price = mail.codPrice();
          if (!Double.isFinite(price) || price <= 0.0) {
            throw MailException.codInvalidAmount("Invalid COD price on mail: " +
                price);
          }
          double clampedTaxRate = Math.max(0.0, Math.min(100.0, cfg.cod.taxRate));
          double tax = Math.round(price * clampedTaxRate) / 100.0;
          double netAmount = Math.max(0.0, Math.round((price - tax) * 100.0) / 100.0);
          if (mail.sender() instanceof PlayerUser && netAmount > 0.0) {
            UUID senderId = mail.sender().id();
            if (!senderId.equals(payerId)) {
              guard.acquireSend(senderId, senderId);
              guardedSenderId.set(senderId);
            }
          }
          return new PreparedCodPayment(mail, price, tax, netAmount, cfg);
        })
        .thenCompose(prepared -> {
          CompletableFuture<PaidCodContext> withdrawFuture = new CompletableFuture<>();
          Runnable failWithdrawRetired = () -> withdrawFuture.completeExceptionally(
              MailException.userNotFound("Online player " + payerId));
          boolean withdrawScheduled = playerSyncScheduler.schedule(payer, () -> {
            try {
              MailCodPayEvent event = new MailCodPayEvent(payer.getUniqueId(), prepared.mail(), prepared.price(),
                  prepared.tax(), prepared.netAmount());
              eventDispatcher.accept(event);
              if (event.isCancelled()) {
                withdrawFuture.completeExceptionally(
                    MailException.cancelled("MailCodPayEvent was cancelled"));
                return;
              }
              World world = payer.getWorld();
              @Nullable String payerWorld = world != null ? world.getName() : null;
              @Nullable ResolvedCurrency paidCurrency = economyOperations.capturePrimaryCurrency();
              boolean paid = paidCurrency != null
                  ? (paidCurrency.has(payer.getUniqueId(), payerWorld, BigDecimal.valueOf(prepared.price()))
                      && paidCurrency.withdraw(payer.getUniqueId(), payerWorld, prepared.price()))
                  : (economyOperations.has(payer, prepared.price())
                      && economyOperations.withdraw(payer, prepared.price()));
              if (!paid) {
                withdrawFuture.completeExceptionally(
                    MailException.insufficientFunds(
                        "Need " + (paidCurrency != null
                            ? paidCurrency.format(prepared.price())
                            : economyOperations.format(prepared.price()))));
                return;
              }
              withdrawFuture.complete(new PaidCodContext(paidCurrency, payerWorld));
            } catch (Throwable t) {
              withdrawFuture.completeExceptionally(t);
            }
          }, failWithdrawRetired);
          if (!withdrawScheduled) {
            failWithdrawRetired.run();
          }

          return withdrawFuture
              .thenCompose(paidCtx -> executor.supplyAsync(() -> {
                LocalDateTime paidAt = LocalDateTime.now();
                boolean transitioned = await(dataStore.mails().transitionCodStatus(
                    mailId, CodStatus.PENDING, CodStatus.PAID, paidAt, paidAt));
                if (!transitioned) {
                  return Optional.<Mail>empty();
                }
                await(dataStore.attachments().resetMailAttachmentsReceiveTime(mailId, paidAt));
                if (prepared.mail().sender() instanceof PlayerUser &&
                    prepared.netAmount() > 0.0) {
                  sendCodPayoutMail(prepared.mail(), payer, prepared.price(),
                      prepared.tax(), prepared.netAmount(),
                      paidCtx.currency(), prepared.cfg());
                }
                statsInvalidator.accept(payer.getUniqueId());
                return Optional.<Mail>of(await(dataStore.mails().getMail(mailId)).map(mapper::fromStoredMail).orElseThrow(
                    () -> MailException.mailNotFound(mailId)));
              }).thenCompose(optUpdated -> {
                if (optUpdated.isPresent()) {
                  return CompletableFuture.completedFuture(optUpdated.get());
                }
                CompletableFuture<Void> refundFuture = new CompletableFuture<>();
                AtomicBoolean refunded = new AtomicBoolean(false);
                Runnable performRefund = () -> {
                  if (!refunded.compareAndSet(false, true)) {
                    return;
                  }
                  try {
                    if (paidCtx.currency() != null) {
                      paidCtx.currency().deposit(payer.getUniqueId(), paidCtx.worldName(), prepared.price());
                    } else {
                      economyOperations.deposit(payer, prepared.price());
                    }
                  } catch (Throwable t) {
                    AUDIT_LOGGER.warn("Failed to refund COD payment for player {} on mail {}", payerId, mailId, t);
                  } finally {
                    refundFuture.complete(null);
                  }
                };
                boolean refundScheduled = playerSyncScheduler.schedule(payer, performRefund, performRefund);
                if (!refundScheduled) {
                  performRefund.run();
                }
                return refundFuture.thenCompose(
                    _ -> CompletableFuture.failedFuture(
                        MailException.codStateInvalid(
                            "COD mail is no longer pending or has expired")));
              }));
        })
        .whenComplete((_, _) -> {
          UUID senderId = guardedSenderId.getAndSet(null);
          if (senderId != null) {
            guard.releaseSend(senderId, senderId);
          }
          guard.releaseSend(payerId, payerId);
        });
    return internalFuture.copy();
  }

  @Override
  public CompletableFuture<Mail> rejectCod(UUID receiverId, UUID mailId) {
    Objects.requireNonNull(receiverId, "receiverId");
    Objects.requireNonNull(mailId, "mailId");
    Player receiver = findOnlinePlayer(receiverId);
    if (receiver == null) {
      return CompletableFuture.failedFuture(MailException.userNotFound("Online player " + receiverId));
    }
    return rejectCod(receiver, mailId);
  }

  public CompletableFuture<Mail> rejectCod(Player receiver, UUID mailId) {
    Objects.requireNonNull(receiver, "receiver");
    Objects.requireNonNull(mailId, "mailId");

    return executor
        .supplyAsync(() -> {
          requireActivePlayerUser(receiver.getUniqueId());
          MailImpl mail = await(dataStore.mails().getMail(mailId)).map(mapper::fromStoredMail).orElseThrow(
              () -> MailException.mailNotFound(mailId));
          if (!mail.receiver().id().equals(receiver.getUniqueId())) {
            throw MailException.permissionDenied(
                "Only the mail receiver can reject COD");
          }
          if (mail.codStatus() != CodStatus.PENDING) {
            throw MailException.codStateInvalid("COD status is " +
                mail.codStatus());
          }
          return mail;
        })
        .thenCompose(mail -> {
          CompletableFuture<Void> eventFuture = new CompletableFuture<>();
          runPlayerSync(receiver, () -> {
            try {
              MailCodRejectEvent event = new MailCodRejectEvent(receiver.getUniqueId(), mail);
              eventDispatcher.accept(event);
              if (event.isCancelled()) {
                eventFuture.completeExceptionally(MailException.cancelled(
                    "MailCodRejectEvent was cancelled"));
                return;
              }
              eventFuture.complete(null);
            } catch (Throwable t) {
              eventFuture.completeExceptionally(t);
            }
          });

          return eventFuture.thenCompose(_ -> executor.supplyAsync(() -> {
            @Nullable MailImpl returnMail = shouldReturnCodToSender(mail)
                ? buildCodReturnMail(mail, false, configSupplier.get())
                : null;
            boolean transitioned = await(dataStore.mails().cancelCodAndCreateReturnMail(
                mailId, CodStatus.PENDING, CodStatus.REJECTED,
                returnMail != null ? mapper.toStoredMail(returnMail) : null));
            if (!transitioned) {
              throw MailException.codStateInvalid(
                  "COD mail is no longer pending");
            }
            if (returnMail != null) {
              statsInvalidator.accept(mail.sender().id());
            }
            statsInvalidator.accept(receiver.getUniqueId());
            return (Mail) await(dataStore.mails().getMail(mailId)).map(mapper::fromStoredMail).orElseThrow(
                () -> MailException.mailNotFound(mailId));
          }));
        });
  }

  public int processExpiredCodMails() {
    List<MailImpl> expiredMails = mapper.fromStoredMails(await(dataStore.mails().getExpiredPendingCodMails(LocalDateTime.now())));
    if (expiredMails.isEmpty()) {
      return 0;
    }
    Config cfg = configSupplier.get();
    int processed = 0;
    for (MailImpl mail : expiredMails) {
      @Nullable MailImpl returnMail = shouldReturnCodToSender(mail)
          ? buildCodReturnMail(mail, true, cfg)
          : null;
      if (!await(dataStore.mails().cancelCodAndCreateReturnMail(
          mail.id(), CodStatus.PENDING, CodStatus.EXPIRED,
          returnMail != null ? mapper.toStoredMail(returnMail) : null))) {
        continue;
      }
      mail.setCodStatus(CodStatus.EXPIRED);
      eventDispatcher.accept(new MailCodExpireEvent(mail));
      if (returnMail != null) {
        statsInvalidator.accept(mail.sender().id());
      }
      statsInvalidator.accept(mail.receiver().id());
      processed++;
    }
    return processed;
  }

  private void sendCodPayoutMail(MailImpl original, Player buyer, double price,
      double tax, double netAmount, @Nullable ResolvedCurrency paidCurrency, Config cfg) {
    Messages msg = messagesSupplier.get();
    String subject = plainText().serialize(miniMessage().deserialize(
        msg.codPayoutMailSubject,
        Placeholder.unparsed("subject", original.subject())));
    String formattedPrice = paidCurrency != null ? paidCurrency.format(price) : economyOperations.format(price);
    String formattedTax = paidCurrency != null ? paidCurrency.format(tax) : economyOperations.format(tax);
    String formattedNet = paidCurrency != null ? paidCurrency.format(netAmount) : economyOperations.format(netAmount);
    String content = miniMessage().serialize(miniMessage().deserialize(
        msg.codPayoutMailContent,
        Placeholder.unparsed("subject", original.subject()),
        Placeholder.unparsed("buyer", buyer.getName()),
        Placeholder.unparsed("price", formattedPrice),
        Placeholder.unparsed("tax", formattedTax),
        Placeholder.unparsed("net", formattedNet)));
    IAttachment<?, ?> payoutAttachment = payoutAttachmentFactory.create(
        netAmount,
        paidCurrency != null ? paidCurrency.id() : null,
        cfg.cod.getReturnExpirationDuration());
    MailUser existingSystem = await(dataStore.users().getUser(SystemMailUser.SYSTEM_UUID)).orElse(null);
    MailUser systemSender = existingSystem != null
        ? existingSystem
        : await(dataStore.users().getOrCreateUser(SystemMailUser.SYSTEM_USER));
    MailMetadata payoutMetadata = MailMetadata.builder()
        .put(MailMetadataKeys.SOURCE, MailMetadataKeys.SOURCE_COD_PAYOUT)
        .put(MailMetadataKeys.RELATED_MAIL_ID, original.id())
        .put(MailMetadataKeys.COD_BUYER_ID, buyer.getUniqueId())
        .put(MailMetadataKeys.COD_GROSS_AMOUNT, price)
        .put(MailMetadataKeys.COD_TAX_AMOUNT, tax)
        .put(MailMetadataKeys.COD_NET_AMOUNT, netAmount)
        .build();
    MailImpl payoutMail = new MailImpl(
        UUID.randomUUID(), systemSender, original.sender(), subject, content,
        List.of(payoutAttachment), false, LocalDateTime.now(),
        0.0, CodStatus.NONE, null, null, payoutMetadata);
    await(dataStore.mails().createMail(mapper.toStoredMail(payoutMail)));
    statsInvalidator.accept(original.sender().id());
  }

  private static boolean shouldReturnCodToSender(MailImpl mail) {
    return !(mail.sender() instanceof SystemUser)
        && !SystemMailUser.SYSTEM_UUID.equals(mail.sender().id());
  }

  private MailImpl buildCodReturnMail(MailImpl original, boolean expired,
      Config cfg) {
    Messages msg = messagesSupplier.get();
    String subjectTemplate = expired ? msg.codReturnExpiredMailSubject
        : msg.codReturnRejectedMailSubject;
    String contentTemplate = expired ? msg.codReturnExpiredMailContent
        : msg.codReturnRejectedMailContent;
    String subject = clampSubject(plainText().serialize(miniMessage().deserialize(
        subjectTemplate, Placeholder.unparsed("subject", original.subject()))));
    String content = miniMessage().serialize(miniMessage().deserialize(
        contentTemplate, Placeholder.unparsed("subject", original.subject()),
        Placeholder.unparsed("receiver", original.receiver().name()),
        Placeholder.unparsed("price",
            economyOperations.format(original.codPrice()))));
    @Nullable
    Duration returnExpiration = cfg.cod.getReturnExpirationDuration();
    List<CommonAttachment<?>> returnedAttachments = original.attachmentsInternal()
        .stream()
        .map(att -> {
          CommonAttachment<?> cloned = att.create(false);
          cloned.setExpireDuration(returnExpiration);
          return cloned;
        })
        .collect(Collectors.toCollection(ArrayList::new));
    MailUser existingSystem = await(dataStore.users().getUser(SystemMailUser.SYSTEM_UUID)).orElse(null);
    MailUser systemSender = existingSystem != null
        ? existingSystem
        : await(dataStore.users().getOrCreateUser(SystemMailUser.SYSTEM_USER));
    MailMetadata returnMetadata = MailMetadata.builder()
        .put(MailMetadataKeys.SOURCE, MailMetadataKeys.SOURCE_COD_RETURN)
        .put(MailMetadataKeys.RELATED_MAIL_ID, original.id())
        .put(MailMetadataKeys.COD_RETURN_REASON,
            expired ? MailMetadataKeys.COD_RETURN_REASON_EXPIRED
                : MailMetadataKeys.COD_RETURN_REASON_REJECTED)
        .build();
    MailImpl returnMail = new MailImpl(
        UUID.randomUUID(), systemSender, original.sender(), subject, content,
        returnedAttachments, false, LocalDateTime.now(),
        0.0, CodStatus.NONE, null, null, returnMetadata);
    return returnMail;
  }

  @Override
  public CompletableFuture<Mail> setMetadata(UUID mailId, Key key, String value) {
    Objects.requireNonNull(mailId, "mailId");
    Key normalized = MailMetadata.normalizeKey(key);
    MailMetadataKeys.requireNotReserved(normalized);
    Objects.requireNonNull(value, "value");
    return executor.supplyAsync(() -> {
      synchronized (metadataLock(mailId)) {
        MailImpl mail = await(dataStore.mails().getMail(mailId)).map(mapper::fromStoredMail).orElseThrow(
            () -> MailException.mailNotFound(mailId));
        MailMetadata previous = mail.metadata();
        await(dataStore.mails().setMailMetadata(mailId, normalized, value));
        MailMetadata updated = previous.toBuilder().put(normalized, value).build();
        if (!updated.equals(previous)) {
          mail.setMetadata(updated);
          eventDispatcher.accept(new MailMetadataUpdateEvent(mail, previous, updated));
        }
        return mail;
      }
    });
  }

  @Override
  public CompletableFuture<Mail> removeMetadata(UUID mailId, Key key) {
    Objects.requireNonNull(mailId, "mailId");
    Key normalized = MailMetadata.normalizeKey(key);
    MailMetadataKeys.requireNotReserved(normalized);
    return executor.supplyAsync(() -> {
      synchronized (metadataLock(mailId)) {
        MailImpl mail = await(dataStore.mails().getMail(mailId)).map(mapper::fromStoredMail).orElseThrow(
            () -> MailException.mailNotFound(mailId));
        MailMetadata previous = mail.metadata();
        if (await(dataStore.mails().removeMailMetadata(mailId, normalized))) {
          MailMetadata updated = previous.toBuilder().remove(normalized).build();
          mail.setMetadata(updated);
          eventDispatcher.accept(new MailMetadataUpdateEvent(mail, previous, updated));
        }
        return mail;
      }
    });
  }

  @Override
  public CompletableFuture<Mail> updateMetadata(UUID mailId,
      Consumer<MailMetadata.Builder> mutator) {
    Objects.requireNonNull(mailId, "mailId");
    Objects.requireNonNull(mutator, "mutator");
    return executor.supplyAsync(() -> {
      synchronized (metadataLock(mailId)) {
        MailImpl mail = await(dataStore.mails().getMail(mailId)).map(mapper::fromStoredMail).orElseThrow(
            () -> MailException.mailNotFound(mailId));
        MailMetadata previous = mail.metadata();
        MailMetadata.Builder builder = previous.toBuilder();
        mutator.accept(builder);
        MailMetadata updated = builder.build();
        Preconditions.checkArgument(
            updated.byNamespace(MailMetadataKeys.NAMESPACE)
                .equals(previous.byNamespace(MailMetadataKeys.NAMESPACE)),
            "Metadata namespace '%s' is reserved for internal MailBox use and cannot be modified or removed",
            MailMetadataKeys.NAMESPACE);
        if (!updated.equals(previous)) {
          await(dataStore.mails().replaceMailMetadata(mailId, updated));
          mail.setMetadata(updated);
          eventDispatcher.accept(new MailMetadataUpdateEvent(mail, previous, updated));
        }
        return mail;
      }
    });
  }

  @Override
  public CompletableFuture<Page<Mail>> findByMetadata(
      Collection<MetadataFilter> filters,
      MailSort sort,
      int page,
      int pageSize) {
    Objects.requireNonNull(filters, "filters");
    Objects.requireNonNull(sort, "sort");
    Preconditions.checkArgument(page >= 1, "page must be >= 1: " + page);
    Preconditions.checkArgument(pageSize >= 1, "pageSize must be >= 1: " + pageSize);
    List<MetadataFilter> filterList = List.copyOf(filters);
    Preconditions.checkArgument(!filterList.isEmpty(), "filters must not be empty");
    return executor.supplyAsync(() -> {
      if (!dataStore.capabilities().supportsMetadataQuery()) {
        throw MailException.unsupportedOperation("Active DataStore '" + dataStore.id() + "' does not support metadata queries");
      }
      long total = await(dataStore.mails().countMailsByMetadata(filterList));
      List<Mail> items = total == 0L
          ? List.of()
          : List.copyOf(mapper.fromStoredMails(await(dataStore.mails().queryMailsByMetadata(filterList, sort, page, pageSize))));
      return new Page<>(items, page, pageSize, total);
    });
  }

  private static Throwable unwrapCompletion(Throwable throwable) {
    return throwable instanceof CompletionException ce && ce.getCause() != null
        ? ce.getCause()
        : throwable;
  }

  public CompletableFuture<Void> clearNotifications(MailUser owner) {
    Objects.requireNonNull(owner, "owner");
    return dataStore.notifications().deleteAllUserNotifications(owner);
  }

  public static String actorLabel(CommandSender sender) {
    Objects.requireNonNull(sender, "sender");
    if (sender instanceof Player player) {
      return player.getName() + "(" + player.getUniqueId() + ")";
    }
    return sender.getName();
  }

  private void audit(
      String actor,
      String action,
      @Nullable MailUser target,
      @Nullable UUID mailId,
      String details) {
    String targetStr = target != null
        ? target.key().asMinimalString() + "(" + target.id() + ")"
        : "unknown";
    AUDIT_LOGGER.info(
        "[AdminAudit] actor={} action={} target={} mail={} details={}",
        actor,
        action,
        targetStr,
        mailId != null ? mailId : "-",
        details);
  }

  public CompletableFuture<Boolean> adminDelete(String actor, UUID mailId, boolean force) {
    Objects.requireNonNull(actor, "actor");
    Objects.requireNonNull(mailId, "mailId");
    return findById(mailId).thenCompose(optMail -> delete(mailId, force).thenApply(deleted -> {
      if (deleted) {
        audit(actor, force ? "FORCE_DELETE" : "DELETE",
            optMail.map(Mail::receiver).orElse(null),
            mailId,
            optMail.map(m -> "subject=" + m.subject()).orElse(""));
      }
      return deleted;
    }));
  }

  public CompletableFuture<BulkOperationResult> adminDeleteBulk(
      String actor,
      MailUser owner,
      Collection<UUID> mailIds,
      boolean force) {
    Objects.requireNonNull(actor, "actor");
    Objects.requireNonNull(owner, "owner");
    Objects.requireNonNull(mailIds, "mailIds");
    return deleteBulk(mailIds, !force).thenApply(result -> {
      if (result.succeeded() > 0) {
        audit(actor, force ? "BULK_FORCE_DELETE" : "BULK_DELETE",
            owner,
            null,
            "deleted=" + result.succeeded() + ", skipped=" + result.skipped());
      }
      return result;
    });
  }

  public CompletableFuture<Mail> adminSetRead(String actor, UUID mailId, boolean read) {
    Objects.requireNonNull(actor, "actor");
    Objects.requireNonNull(mailId, "mailId");
    return markRead(mailId, read).thenApply(mail -> {
      audit(actor, "SET_READ", mail.receiver(), mailId, "read=" + read);
      return mail;
    });
  }

  public CompletableFuture<BulkOperationResult> adminSetReadBulk(
      String actor,
      MailUser owner,
      Collection<UUID> mailIds,
      boolean read) {
    Objects.requireNonNull(actor, "actor");
    Objects.requireNonNull(owner, "owner");
    Objects.requireNonNull(mailIds, "mailIds");
    return markReadBulk(mailIds, read).thenApply(result -> {
      if (result.succeeded() > 0) {
        audit(actor, "BULK_SET_READ", owner, null, "read=" + read + ", count=" + result.succeeded());
      }
      return result;
    });
  }

  public CompletableFuture<Boolean> adminClaimAttachment(Player admin, UUID mailId, UUID attachmentId) {
    Objects.requireNonNull(admin, "admin");
    Objects.requireNonNull(mailId, "mailId");
    Objects.requireNonNull(attachmentId, "attachmentId");
    return findById(mailId).thenCompose(optMail -> claimAttachmentInternal(admin, mailId, attachmentId, false)
        .thenApply(claimed -> {
          if (claimed) {
            audit(actorLabel(admin), "CLAIM_ATTACHMENT",
                optMail.map(Mail::receiver).orElse(null),
                mailId,
                "attachmentId=" + attachmentId);
          }
          return claimed;
        }));
  }

  public CompletableFuture<BulkClaimResult> adminClaimAllAttachments(
      Player admin,
      MailUser owner,
      Collection<UUID> mailIds) {
    Objects.requireNonNull(admin, "admin");
    Objects.requireNonNull(owner, "owner");
    Objects.requireNonNull(mailIds, "mailIds");
    return claimAllAttachmentsInternal(admin, mailIds, false).thenApply(result -> {
      if (result.attachmentsClaimed() > 0) {
        audit(actorLabel(admin), "BULK_CLAIM_ATTACHMENTS",
            owner,
            null,
            "claimed=" + result.attachmentsClaimed()
                + ", mails=" + result.mailsAffected()
                + ", skipped=" + result.attachmentsSkipped());
      }
      return result;
    });
  }

  public CompletableFuture<Mail> adminResetAttachment(
      String actor,
      UUID mailId,
      UUID attachmentId,
      @Nullable Duration newExpireDuration) {
    Objects.requireNonNull(actor, "actor");
    Objects.requireNonNull(mailId, "mailId");
    Objects.requireNonNull(attachmentId, "attachmentId");
    return executor.supplyAsync(() -> {
      MailImpl mail = await(dataStore.mails().getMail(mailId)).map(mapper::fromStoredMail).orElseThrow(() -> MailException.mailNotFound(mailId));
      CommonAttachment<?> attachment = mail.attachmentsInternal().stream()
          .filter(a -> a.getId().equals(attachmentId))
          .findFirst()
          .orElseThrow(() -> MailException.attachmentNotFound(attachmentId));
      if (!await(dataStore.attachments().resetMailAttachment(mailId, attachmentId, false, LocalDateTime.now(), newExpireDuration))) {
        throw MailException.attachmentNotFound(attachmentId);
      }
      MailImpl updated = await(dataStore.mails().getMail(mailId)).map(mapper::fromStoredMail).orElseThrow(() -> MailException.mailNotFound(mailId));
      statsInvalidator.accept(updated.receiver().id());
      audit(actor, "RESET_ATTACHMENT", updated.receiver(), mailId,
          "attachmentId=" + attachmentId + ", name=" + attachment.getPlainName()
              + ", expireDuration=" + newExpireDuration);
      return updated;
    });
  }

  public CompletableFuture<Mail> adminResetAllAttachments(String actor, UUID mailId) {
    Objects.requireNonNull(actor, "actor");
    Objects.requireNonNull(mailId, "mailId");
    return executor.supplyAsync(() -> {
      MailImpl mail = await(dataStore.mails().getMail(mailId)).map(mapper::fromStoredMail).orElseThrow(() -> MailException.mailNotFound(mailId));
      int count = await(dataStore.attachments().resetAllMailAttachments(mailId, LocalDateTime.now()));
      MailImpl updated = await(dataStore.mails().getMail(mailId)).map(mapper::fromStoredMail).orElseThrow(() -> MailException.mailNotFound(mailId));
      statsInvalidator.accept(updated.receiver().id());
      audit(actor, "RESET_ALL_ATTACHMENTS", mail.receiver(), mailId, "count=" + count);
      return updated;
    });
  }

  public CompletableFuture<Mail> adminRemoveAttachment(String actor, UUID mailId, UUID attachmentId) {
    Objects.requireNonNull(actor, "actor");
    Objects.requireNonNull(mailId, "mailId");
    Objects.requireNonNull(attachmentId, "attachmentId");
    return executor.supplyAsync(() -> {
      MailImpl mail = await(dataStore.mails().getMail(mailId)).map(mapper::fromStoredMail).orElseThrow(() -> MailException.mailNotFound(mailId));
      CommonAttachment<?> attachment = mail.attachmentsInternal().stream()
          .filter(a -> a.getId().equals(attachmentId))
          .findFirst()
          .orElseThrow(() -> MailException.attachmentNotFound(attachmentId));
      if (!await(dataStore.attachments().deleteMailAttachmentById(mailId, attachmentId))) {
        throw MailException.attachmentNotFound(attachmentId);
      }
      MailImpl updated = await(dataStore.mails().getMail(mailId)).map(mapper::fromStoredMail).orElseThrow(() -> MailException.mailNotFound(mailId));
      statsInvalidator.accept(updated.receiver().id());
      audit(actor, "REMOVE_ATTACHMENT", updated.receiver(), mailId,
          "attachmentId=" + attachmentId + ", name=" + attachment.getPlainName());
      return updated;
    });
  }

  public CompletableFuture<Mail> adminForceCancelCod(String actor, UUID mailId, boolean returnToSender) {
    Objects.requireNonNull(actor, "actor");
    Objects.requireNonNull(mailId, "mailId");
    return executor.supplyAsync(() -> {
      MailImpl mail = await(dataStore.mails().getMail(mailId)).map(mapper::fromStoredMail).orElseThrow(() -> MailException.mailNotFound(mailId));
      if (mail.codStatus() != CodStatus.PENDING) {
        throw MailException.codStateInvalid("COD status is " + mail.codStatus());
      }
      @Nullable MailImpl returnMail = (returnToSender && shouldReturnCodToSender(mail))
          ? buildCodReturnMail(mail, false, configSupplier.get())
          : null;
      boolean transitioned = await(dataStore.mails().cancelCodAndCreateReturnMail(
          mailId, CodStatus.PENDING, CodStatus.REJECTED,
          returnMail != null ? mapper.toStoredMail(returnMail) : null));
      if (!transitioned) {
        throw MailException.codStateInvalid("COD mail is no longer pending");
      }
      if (returnMail != null) {
        statsInvalidator.accept(mail.sender().id());
      }
      MailImpl updated = await(dataStore.mails().getMail(mailId)).map(mapper::fromStoredMail).orElseThrow(() -> MailException.mailNotFound(mailId));
      statsInvalidator.accept(updated.receiver().id());
      audit(actor, "FORCE_CANCEL_COD", updated.receiver(), mailId, "returnToSender=" + returnToSender);
      return updated;
    });
  }

  public CompletableFuture<Mail> adminEditMail(
      String actor,
      UUID mailId,
      String newSubject,
      String newContent) {
    Objects.requireNonNull(actor, "actor");
    Objects.requireNonNull(mailId, "mailId");
    Objects.requireNonNull(newSubject, "newSubject");
    Objects.requireNonNull(newContent, "newContent");
    Preconditions.checkArgument(!newContent.isBlank(), "Content cannot be blank");
    return executor.supplyAsync(() -> {
      MailImpl mail = await(dataStore.mails().getMail(mailId)).map(mapper::fromStoredMail).orElseThrow(() -> MailException.mailNotFound(mailId));
      await(dataStore.mails().updateMailContent(mailId, newSubject, newContent));
      MailImpl updated = mail.withSubjectAndContent(newSubject, newContent);
      statsInvalidator.accept(updated.receiver().id());
      audit(actor, "EDIT_MAIL", updated.receiver(), mailId, "subject=" + newSubject);
      return updated;
    });
  }

  public CompletableFuture<Mail> adminSendMail(
      String actor,
      MailUser sender,
      MailUser receiver,
      String subject,
      String content,
      List<IAttachment<?, ?>> attachments,
      double codPrice) {
    Objects.requireNonNull(actor, "actor");
    Objects.requireNonNull(sender, "sender");
    Objects.requireNonNull(receiver, "receiver");
    Objects.requireNonNull(subject, "subject");
    Objects.requireNonNull(content, "content");
    Objects.requireNonNull(attachments, "attachments");
    Preconditions.checkArgument(!content.isBlank(), "Content cannot be blank");

    if (!Double.isFinite(codPrice) || codPrice < 0.0) {
      return CompletableFuture.failedFuture(
          MailException.codInvalidAmount("COD price must be >= 0"));
    }

    Config cfg = configSupplier.get();
    boolean isCod = codPrice > 0.0;
    if (isCod) {
      if (!cfg.cod.enabled || !vaultEnabledSupplier.getAsBoolean()) {
        return CompletableFuture.failedFuture(
            MailException.codDisabled("Cash on Delivery requires Vault economy and cod.enabled=true"));
      }
      if (attachments.isEmpty()) {
        return CompletableFuture.failedFuture(
            MailException.missingRequirements("COD mail requires at least one attachment"));
      }
      if (attachments.stream().anyMatch(a -> a.getType().equals(AttachmentType.CURRENCY))) {
        return CompletableFuture.failedFuture(
            MailException.codInvalidAmount("COD mail cannot include currency attachments"));
      }
    }

    return executor.supplyAsync(() -> {
      MailMetadata metadata = MailMetadata.of(MailMetadataKeys.SOURCE, MailMetadataKeys.SOURCE_ADMIN);
      MailDraft draft = MailDraft.builder()
          .sender(sender)
          .receiver(receiver)
          .subject(subject)
          .content(content)
          .attachments(attachments)
          .codPrice(codPrice)
          .build();
      MailSendEvent event = new MailSendEvent(draft, metadata);
      eventDispatcher.accept(event);
      if (event.isCancelled()) {
        throw MailException.cancelled("MailSendEvent was cancelled");
      }

      UUID senderId = resolveCanonicalUserId(sender);
      UUID receiverId = resolveCanonicalUserId(receiver);
      UserLifecycleGuard guard = this.lifecycleGuard;
      guard.acquireSend(senderId, receiverId);
      try {
        MailUser resolvedSender = resolveActiveUser(sender, senderId);
        MailUser resolvedReceiver = resolveActiveUser(receiver, receiverId);

        List<IAttachment<?, ?>> internalAttachments = attachments.stream()
            .map(IAttachment::fromApi)
            .collect(Collectors.toCollection(ArrayList::new));

        LocalDateTime now = LocalDateTime.now();
        CodStatus codStatus = isCod ? CodStatus.PENDING : CodStatus.NONE;
        @Nullable
        LocalDateTime codExpiresAt = null;
        if (isCod) {
          Duration expireDuration = cfg.cod.getExpirationDuration();
          if (expireDuration != null) {
            codExpiresAt = now.plus(expireDuration);
          }
        }

        MailImpl mail = new MailImpl(
            UUID.randomUUID(),
            resolvedSender,
            resolvedReceiver,
            subject,
            content,
            internalAttachments,
            false,
            now,
            codPrice,
            codStatus,
            codExpiresAt,
            null,
            metadata);
        await(dataStore.mails().createMail(mapper.toStoredMail(mail)));
        statsInvalidator.accept(mail.receiver().id());
        audit(actor, "ADMIN_SEND", resolvedReceiver, mail.id(),
            "sender=" + resolvedSender.key().asMinimalString()
                + ", subject=" + subject
                + ", codPrice=" + codPrice
                + ", attachments=" + internalAttachments.size());
        return mail;
      } finally {
        guard.releaseSend(senderId, receiverId);
      }
    });
  }

  public CompletableFuture<Mail> adminSetMetadata(String actor, UUID mailId, Key key, String value) {
    Objects.requireNonNull(actor, "actor");
    return setMetadata(mailId, key, value).thenApply(mail -> {
      audit(actor, "SET_METADATA", mail.receiver(), mailId,
          "key=" + MailMetadata.normalizeKey(key).asString() + ", value=" + value);
      return mail;
    });
  }

  public CompletableFuture<Mail> adminRemoveMetadata(String actor, UUID mailId, Key key) {
    Objects.requireNonNull(actor, "actor");
    return removeMetadata(mailId, key).thenApply(mail -> {
      audit(actor, "REMOVE_METADATA", mail.receiver(), mailId,
          "key=" + MailMetadata.normalizeKey(key).asString());
      return mail;
    });
  }

  private record ConsumedSendResources(
      double chargedAmount,
      @Nullable ResolvedCurrency feeCurrency,
      List<IAttachment<?, ?>> consumedAttachments,
      List<IAttachment<?, ?>> deliveredAttachments,
      Map<IAttachment<?, ?>, ResolvedCurrency> attachmentCurrencies,
      @Nullable String senderWorld) {
  }

  private record PreparedCodPayment(MailImpl mail, double price, double tax,
      double netAmount, Config cfg) {
  }

  private record MailAttachmentPair(MailImpl mail, CommonAttachment<?> attachment) {
  }

  private record PreparedBulkClaim(List<MailAttachmentPair> claimable, int preSkipped) {
  }

  private record PaidCodContext(@Nullable ResolvedCurrency currency, @Nullable String worldName) {
  }

  private record ExecutedBulkClaim(List<MailAttachmentPair> claimedPairs,
      List<MailAttachmentPair> rollbackPairs,
      int mailsAffected, int skipped, @Nullable Throwable failure) {
  }

  private static final int MAX_SUBJECT_LENGTH = 255;

  private static String clampSubject(String subject) {
    if (subject.length() <= MAX_SUBJECT_LENGTH) {
      return subject;
    }
    int end = MAX_SUBJECT_LENGTH;
    if (Character.isHighSurrogate(subject.charAt(end - 1))) {
      end--;
    }
    return subject.substring(0, end);
  }

  private UUID resolveCanonicalUserId(MailUser user) {
    if (user instanceof SystemUser || user.id().equals(SystemMailUser.SYSTEM_UUID)) {
      return SystemMailUser.SYSTEM_UUID;
    }
    if (user instanceof PluginUser) {
      return await(dataStore.users().getUser(user.id()))
          .or(() -> await(dataStore.users().getUserByAddress(user.key())))
          .map(MailUser::id)
          .orElse(user.id());
    }
    return user.id();
  }

  private MailUser resolveActiveUser(MailUser user) {
    return resolveActiveUser(user, resolveCanonicalUserId(user));
  }

  private MailUser resolveActiveUser(MailUser user, UUID guardedId) {
    if (user instanceof SystemUser || guardedId.equals(SystemMailUser.SYSTEM_UUID)) {
      MailUser existingSystem = await(dataStore.users().getUser(SystemMailUser.SYSTEM_UUID)).orElse(null);
      return existingSystem != null
          ? existingSystem
          : await(dataStore.users().getOrCreateUser(SystemMailUser.SYSTEM_USER));
    }
    if (user instanceof PluginUser) {
      MailUser existing = await(dataStore.users().getUser(guardedId))
          .or(() -> guardedId.equals(user.id()) ? Optional.empty() : await(dataStore.users().getUser(user.id())))
          .or(() -> await(dataStore.users().getUserByAddress(user.key())))
          .orElse(null);
      MailUser resolved = existing != null
          ? existing
          : await(dataStore.users().getOrCreateUser(user));
      if (!resolved.isActive()) {
        throw MailException.userDisabled(resolved.key().asMinimalString());
      }
      return resolved;
    }
    MailUser resolved = await(dataStore.users().getUser(guardedId))
        .orElseThrow(() -> MailException.userNotFound(guardedId.toString()));
    if (!resolved.isActive()) {
      throw MailException.userDisabled(resolved.key().asMinimalString());
    }
    return resolved;
  }

  private PlayerUser requireActivePlayerUser(UUID playerId) {
    MailUser resolved = await(dataStore.users().getUser(playerId))
        .orElseThrow(() -> MailException.userNotFound(playerId.toString()));
    if (!resolved.isActive()) {
      throw MailException.userDisabled(resolved.key().asMinimalString());
    }
    if (!(resolved instanceof PlayerUser playerUser)) {
      throw MailException.userNotFound(playerId.toString());
    }
    return playerUser;
  }

}
