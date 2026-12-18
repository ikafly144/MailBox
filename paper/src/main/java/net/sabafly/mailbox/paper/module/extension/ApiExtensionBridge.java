package net.sabafly.mailbox.paper.module.extension;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentContent;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.api.paper.PaperMailItems;
import net.sabafly.mailbox.common.module.RuntimeExtensionRegistrar;
import net.sabafly.mailbox.paper.database.ItemCodec;
import net.sabafly.mailbox.paper.mail.IAttachment;
import net.sabafly.mailbox.paper.mail.attachments.UnknownAttachment;
import net.sabafly.mailbox.paper.notification.MailNotification;
import net.sabafly.mailbox.paper.notification.NotificationChannel;
import net.sabafly.mailbox.paper.notification.NotificationKind;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Bridges platform-independent {@code net.sabafly.mailbox.api.extension.*}
 * registrations from {@link net.sabafly.mailbox.api.module.ModulePhase.Runtime}
 * into Paper's {@link ModuleExtensions} registry.
 */
@NullMarked
public final class ApiExtensionBridge implements RuntimeExtensionRegistrar {

    private final ModuleExtensions extensions;

    public ApiExtensionBridge(ModuleExtensions extensions) {
        this.extensions = Objects.requireNonNull(extensions, "extensions");
    }

    @Override
    public AutoCloseable registerEconomyProvider(net.sabafly.mailbox.api.extension.EconomyProvider provider) {
        Objects.requireNonNull(provider, "provider");
        ExtensionRegistration reg = extensions.registerEconomyProvider(new EconomyProvider() {
            @Override
            public String namespace() {
                return provider.namespace();
            }

            @Override
            public int priority() {
                return provider.priority();
            }

            @Override
            public boolean isAvailable() {
                return provider.isAvailable();
            }

            @Override
            public String defaultCurrency() {
                return provider.defaultCurrency();
            }

            @Override
            public Set<String> currencies() {
                return provider.currencies();
            }

            @Override
            public boolean supportsCurrency(String currency) {
                return provider.supportsCurrency(currency);
            }

            @Override
            public Optional<CurrencyId> resolveDefaultCurrency() {
                return provider.resolveDefaultCurrency();
            }

            @Override
            public String currencyNamePlural(String currency) {
                return provider.currencyNamePlural(currency);
            }

            @Override
            public String format(BigDecimal amount, String currency) {
                return provider.format(amount, currency);
            }

            @Override
            public boolean has(Player player, BigDecimal amount, String currency) {
                return provider.has(player.getUniqueId(), amount, currency);
            }

            @Override
            public boolean withdraw(Player player, BigDecimal amount, String currency) {
                return provider.withdraw(player.getUniqueId(), amount, currency);
            }

            @Override
            public boolean deposit(Player player, BigDecimal amount, String currency) {
                return provider.deposit(player.getUniqueId(), amount, currency);
            }

            @Override
            public boolean has(Player player, @Nullable String worldName, BigDecimal amount, String currency) {
                return provider.has(player.getUniqueId(), worldName, amount, currency);
            }

            @Override
            public boolean withdraw(Player player, @Nullable String worldName, BigDecimal amount, String currency) {
                return provider.withdraw(player.getUniqueId(), worldName, amount, currency);
            }

            @Override
            public boolean deposit(Player player, @Nullable String worldName, BigDecimal amount, String currency) {
                return provider.deposit(player.getUniqueId(), worldName, amount, currency);
            }
        });
        return reg::unregister;
    }

    @Override
    public AutoCloseable registerPlaceholderResolver(net.sabafly.mailbox.api.extension.PlaceholderResolver resolver) {
        Objects.requireNonNull(resolver, "resolver");
        ExtensionRegistration reg = extensions.registerPlaceholderResolver(new PlaceholderResolver() {
            @Override
            public String id() {
                return resolver.id();
            }

            @Override
            public int priority() {
                return resolver.priority();
            }

            @Override
            public boolean isAvailable() {
                return resolver.isAvailable();
            }

            @Override
            public String resolve(OfflinePlayer player, String text) {
                return resolver.resolve(player.getUniqueId(), text);
            }
        });
        return reg::unregister;
    }

    @Override
    public AutoCloseable registerNotificationChannel(net.sabafly.mailbox.api.extension.NotificationChannel channel) {
        Objects.requireNonNull(channel, "channel");
        ExtensionRegistration reg = extensions.registerNotificationChannel(new NotificationChannel() {
            @Override
            public String id() {
                return channel.id();
            }

            @Override
            public Component displayName() {
                return channel.displayName();
            }

            @Override
            public int priority() {
                return channel.priority();
            }

            @Override
            public boolean isAvailable() {
                return channel.isAvailable();
            }

            @Override
            public boolean defaultEnabled() {
                return channel.defaultEnabled();
            }

            @Override
            public void send(Player player, MailNotification notification) {
                channel.send(player.getUniqueId(), toApiNotification(notification));
            }

            @Override
            public void sendBatch(Player player, List<MailNotification> notifications) {
                channel.sendBatch(player.getUniqueId(), notifications.stream()
                        .map(ApiExtensionBridge::toApiNotification)
                        .toList());
            }

            @Override
            public CompletableFuture<ActivationResult> requestEnable(ActivationContext context) {
                net.sabafly.mailbox.api.extension.NotificationChannel.ActivationContext apiCtx =
                        new net.sabafly.mailbox.api.extension.NotificationChannel.ActivationContext() {
                            @Override
                            public UUID playerId() {
                                return context.player().getUniqueId();
                            }

                            @Override
                            public <T> Optional<T> extension(Class<T> type) {
                                if (type.isInstance(context.player())) {
                                    return Optional.of(type.cast(context.player()));
                                }
                                return context.navigator()
                                        .filter(type::isInstance)
                                        .map(type::cast);
                            }

                            @Override
                            public CompletableFuture<Boolean> completeActivation() {
                                return context.completeActivation();
                            }
                        };
                return channel.requestEnable(apiCtx).thenApply(ApiExtensionBridge::fromApiActivationResult);
            }

            @Override
            public void onDisableForPlayer(Player player) {
                channel.onDisableForPlayer(player.getUniqueId());
            }
        });
        return reg::unregister;
    }

    @Override
    public AutoCloseable registerAttachmentHandler(net.sabafly.mailbox.api.extension.AttachmentHandler handler) {
        Objects.requireNonNull(handler, "handler");
        ExtensionRegistration reg = extensions.registerAttachmentHandler(new AttachmentHandler() {
            @Override
            public AttachmentType type() {
                return handler.type();
            }

            @Override
            public int priority() {
                return handler.priority();
            }

            @Override
            public IAttachment<?, ?> deserializeNbt(
                    UUID id,
                    String name,
                    boolean received,
                    CompoundBinaryTag payload,
                    ItemStack previewItem,
                    @Nullable LocalDateTime receivedTime,
                    @Nullable Duration expireDuration,
                    ItemCodec codec) {
                MailItem icon = safeToMailItem(previewItem);
                Attachment<?> decoded = handler.deserializeNbt(
                        id, name, received, payload, icon, receivedTime, expireDuration);
                return adaptAttachment(decoded, handler, id, name, received, payload, previewItem, receivedTime, expireDuration);
            }

            @Override
            public IAttachment<?, ?> deserializeLegacy(
                    UUID id,
                    String name,
                    boolean received,
                    byte[] legacyData,
                    ItemStack previewItem,
                    @Nullable LocalDateTime receivedTime,
                    @Nullable Duration expireDuration,
                    ItemCodec codec) {
                MailItem icon = safeToMailItem(previewItem);
                Attachment<?> decoded = handler.deserializeLegacy(
                        id, name, received, legacyData, icon, receivedTime, expireDuration);
                return adaptAttachment(decoded, handler, id, name, received, decoded.toNbt(), previewItem, receivedTime, expireDuration);
            }
        });
        return reg::unregister;
    }

    private static @Nullable MailItem safeToMailItem(@Nullable ItemStack previewItem) {
        if (previewItem == null) {
            return null;
        }
        try {
            return PaperMailItems.fromItemStack(previewItem);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static IAttachment<?, ?> adaptAttachment(
            Attachment<?> decoded,
            net.sabafly.mailbox.api.extension.AttachmentHandler handler,
            UUID id,
            String name,
            boolean received,
            CompoundBinaryTag payload,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        if (decoded instanceof IAttachment<?, ?> internal) {
            return internal;
        }
        return new ApiAttachmentAdapter<>(
                decoded, handler, id, name, received, payload, previewItem, receivedTime, expireDuration);
    }

    private static net.sabafly.mailbox.api.extension.MailNotification toApiNotification(MailNotification notification) {
        net.sabafly.mailbox.api.extension.NotificationKind kind = switch (notification.kind()) {
            case NEW_MAIL -> net.sabafly.mailbox.api.extension.NotificationKind.NEW_MAIL;
            case UNREAD_MAIL -> net.sabafly.mailbox.api.extension.NotificationKind.UNREAD_MAIL;
            case UNRECEIVED_ATTACHMENT -> net.sabafly.mailbox.api.extension.NotificationKind.UNRECEIVED_ATTACHMENT;
            case PENDING_COD_MAIL -> net.sabafly.mailbox.api.extension.NotificationKind.PENDING_COD_MAIL;
        };
        return new net.sabafly.mailbox.api.extension.MailNotification(
                kind, notification.count(), notification.loginSummary());
    }

    private static NotificationChannel.ActivationResult fromApiActivationResult(
            net.sabafly.mailbox.api.extension.NotificationChannel.ActivationResult result) {
        NotificationChannel.ActivationResult.Status status = switch (result.status()) {
            case ACTIVATED -> NotificationChannel.ActivationResult.Status.ACTIVATED;
            case PENDING -> NotificationChannel.ActivationResult.Status.PENDING;
            case DENIED -> NotificationChannel.ActivationResult.Status.DENIED;
        };
        return new NotificationChannel.ActivationResult(status, result.message());
    }

    /**
     * Minimal {@link IAttachment} adapter for custom platform-independent
     * {@link Attachment} instances produced by API {@link net.sabafly.mailbox.api.extension.AttachmentHandler}s.
     */
    private static final class ApiAttachmentAdapter<C extends AttachmentContent<?>>
            implements IAttachment<ApiAttachmentAdapter<C>, C> {

        private final Attachment<C> delegate;
        private final net.sabafly.mailbox.api.extension.AttachmentHandler handler;
        private final UUID id;
        private final String plainName;
        private final CompoundBinaryTag payload;
        private final ItemStack previewItem;
        private boolean opened;
        private @Nullable LocalDateTime receivedTime;
        private @Nullable Duration expireDuration;

        @SuppressWarnings("unchecked")
        ApiAttachmentAdapter(
                Attachment<?> delegate,
                net.sabafly.mailbox.api.extension.AttachmentHandler handler,
                UUID id,
                String plainName,
                boolean opened,
                CompoundBinaryTag payload,
                ItemStack previewItem,
                @Nullable LocalDateTime receivedTime,
                @Nullable Duration expireDuration) {
            this.delegate = (Attachment<C>) delegate;
            this.handler = handler;
            this.id = id;
            this.plainName = plainName;
            this.opened = opened;
            this.payload = payload;
            this.previewItem = previewItem;
            this.receivedTime = receivedTime;
            this.expireDuration = expireDuration;
        }

        @Override
        public UUID getId() {
            return id;
        }

        @Override
        public AttachmentType getType() {
            return delegate.type();
        }

        @Override
        public Component getName() {
            return delegate.displayName();
        }

        @Override
        public String getPlainName() {
            return plainName;
        }

        @Override
        public ItemStack getPreviewItem() {
            return previewItem;
        }

        @Override
        public void apply(Player player) {
            if (!handler.claim(player.getUniqueId(), delegate)) {
                throw new IllegalStateException(
                        "Attachment handler declined claim for attachment '" + id
                                + "' of type '" + delegate.type() + "'");
            }
        }

        @Override
        public boolean checkRequirement(Player player) {
            return true;
        }

        @Override
        public boolean consumeRequirement(Player player) {
            return true;
        }

        @Override
        public boolean opened() {
            return opened;
        }

        @Override
        public void setOpened(boolean opened) {
            this.opened = opened;
        }

        @Override
        public @Nullable LocalDateTime getReceivedTime() {
            return receivedTime;
        }

        @Override
        public void setReceivedTime(LocalDateTime receivedTime) {
            this.receivedTime = receivedTime;
        }

        @Override
        public boolean isTemplate() {
            return receivedTime == null;
        }

        @Override
        public boolean isExpired() {
            return expireTime().map(t -> LocalDateTime.now().isAfter(t)).orElse(false);
        }

        @Override
        public @Nullable Duration expireDuration() {
            return expireDuration;
        }

        @Override
        public void setExpireDuration(@Nullable Duration expireDuration) {
            this.expireDuration = expireDuration;
        }

        @Override
        public C content() {
            return delegate.content();
        }

        @Override
        public Component format() {
            return delegate.format();
        }

        @Override
        public CompoundBinaryTag toNbt() {
            CompoundBinaryTag explicit = delegate.toNbt();
            return explicit.keySet().isEmpty() ? payload : explicit;
        }

        @Override
        public ApiAttachmentAdapter<C> create(boolean opened) {
            return new ApiAttachmentAdapter<>(
                    delegate, handler, UUID.randomUUID(), plainName, opened, payload,
                    previewItem.clone(), LocalDateTime.now(), expireDuration);
        }

        @Override
        public ApiAttachmentAdapter<C> createTemplateCopy() {
            return new ApiAttachmentAdapter<>(
                    delegate, handler, UUID.randomUUID(), plainName, false, payload,
                    previewItem.clone(), null, expireDuration);
        }
    }
}
