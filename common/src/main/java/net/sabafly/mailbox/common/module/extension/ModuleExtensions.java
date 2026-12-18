package net.sabafly.mailbox.common.module.extension;

import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import net.sabafly.mailbox.api.extension.AttachmentHandler;
import net.sabafly.mailbox.api.extension.EconomyProvider;
import net.sabafly.mailbox.api.extension.NotificationChannel;
import net.sabafly.mailbox.api.extension.PlaceholderResolver;
import net.sabafly.mailbox.api.extension.ResolvedCurrency;
import net.sabafly.mailbox.common.module.RuntimeExtensionRegistrar;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Thread-safe, platform-independent registry of module-provided
 * {@code net.sabafly.mailbox.api.extension.*} service abstractions.
 *
 * <p>Implements {@link RuntimeExtensionRegistrar} directly so external and
 * built-in modules registering through
 * {@link net.sabafly.mailbox.api.module.ModulePhase.Runtime} share a single
 * unified registry without intermediate bridge wrappers.</p>
 */
@NullMarked
public final class ModuleExtensions implements RuntimeExtensionRegistrar {

    private static final Logger LOGGER = LoggerFactory.getLogger(ModuleExtensions.class);

    /**
     * Identity-distinct wrapper so registering the same instance multiple times
     * or re-registering after unregistering only ever removes the entry owned
     * by the specific {@link ExtensionRegistration} handle.
     */
    private static final class RegistrationEntry<T> {
        final T value;

        RegistrationEntry(T value) {
            this.value = value;
        }
    }

    private final CopyOnWriteArrayList<RegistrationEntry<EconomyProvider>> economyProviders =
            new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<RegistrationEntry<PlaceholderResolver>> placeholderResolvers =
            new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<RegistrationEntry<NotificationChannel>> notificationChannels =
            new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<RegistrationEntry<AttachmentHandler>> attachmentHandlers =
            new CopyOnWriteArrayList<>();

    // ---- Economy (namespaced multi-currency) ----

    @Override
    public ExtensionRegistration registerEconomyProvider(EconomyProvider provider) {
        Objects.requireNonNull(provider, "provider");
        RegistrationEntry<EconomyProvider> entry = new RegistrationEntry<>(provider);
        economyProviders.add(entry);
        return () -> economyProviders.remove(entry);
    }

    public boolean hasAvailableEconomy() {
        return resolveCurrency(null).isPresent();
    }

    public EconomyProvider primaryEconomy() {
        return economyProviders.stream()
                .map(e -> e.value)
                .filter(EconomyProvider::isAvailable)
                .max(Comparator.comparingInt(EconomyProvider::priority))
                .orElse(EconomyProvider.NO_OP);
    }

    public Optional<EconomyProvider> economyByNamespace(String namespace) {
        Objects.requireNonNull(namespace, "namespace");
        String normalized = namespace.trim().toLowerCase(Locale.ROOT);
        return economyProviders.stream()
                .map(e -> e.value)
                .filter(EconomyProvider::isAvailable)
                .filter(p -> p.namespace().equalsIgnoreCase(normalized))
                .max(Comparator.comparingInt(EconomyProvider::priority));
    }

    public Optional<ResolvedCurrency> resolveCurrency(@Nullable CurrencyId currencyId) {
        if (currencyId == null) {
            EconomyProvider primary = primaryEconomy();
            if (!primary.isAvailable()) {
                return Optional.empty();
            }
            return primary.resolveDefaultCurrency()
                    .map(id -> new ResolvedCurrency(primary, id));
        }
        return economyProviders.stream()
                .map(e -> e.value)
                .filter(EconomyProvider::isAvailable)
                .filter(p -> p.namespace().equalsIgnoreCase(currencyId.namespace()))
                .filter(p -> p.supportsCurrency(currencyId.currency()))
                .max(Comparator.comparingInt(EconomyProvider::priority))
                .map(p -> new ResolvedCurrency(p, currencyId));
    }

    public List<ResolvedCurrency> availableCurrencies() {
        List<EconomyProvider> sorted = economyProviders.stream()
                .map(e -> e.value)
                .filter(EconomyProvider::isAvailable)
                .sorted(Comparator.comparingInt(EconomyProvider::priority).reversed())
                .toList();
        Map<CurrencyId, ResolvedCurrency> resolved = new LinkedHashMap<>();
        for (EconomyProvider provider : sorted) {
            for (String currency : provider.currencies()) {
                CurrencyId id = new CurrencyId(provider.namespace(), currency);
                resolved.putIfAbsent(id, new ResolvedCurrency(provider, id));
            }
        }
        return List.copyOf(resolved.values());
    }

    // ---- Placeholder pipeline ----

    @Override
    public ExtensionRegistration registerPlaceholderResolver(PlaceholderResolver resolver) {
        Objects.requireNonNull(resolver, "resolver");
        RegistrationEntry<PlaceholderResolver> entry = new RegistrationEntry<>(resolver);
        placeholderResolvers.add(entry);
        return () -> placeholderResolvers.remove(entry);
    }

    public boolean hasAvailablePlaceholderResolver() {
        for (RegistrationEntry<PlaceholderResolver> entry : placeholderResolvers) {
            PlaceholderResolver resolver = entry.value;
            try {
                if (resolver.isAvailable()) {
                    return true;
                }
            } catch (Throwable t) {
                LOGGER.warn("Placeholder resolver '{}' isAvailable() failed", safeResolverId(resolver), t);
            }
        }
        return false;
    }

    public String resolvePlaceholders(UUID playerId, String text) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(text, "text");
        if (placeholderResolvers.isEmpty()) {
            return text;
        }
        record PrioritizedResolver(PlaceholderResolver resolver, int priority) {
        }
        List<PrioritizedResolver> ordered = new ArrayList<>();
        for (RegistrationEntry<PlaceholderResolver> entry : placeholderResolvers) {
            PlaceholderResolver resolver = entry.value;
            try {
                if (!resolver.isAvailable()) {
                    continue;
                }
                ordered.add(new PrioritizedResolver(resolver, resolver.priority()));
            } catch (Throwable t) {
                LOGGER.warn("Placeholder resolver '{}' failed during availability/priority check",
                        safeResolverId(resolver), t);
            }
        }
        ordered.sort(Comparator.comparingInt(PrioritizedResolver::priority).reversed());
        String current = text;
        for (PrioritizedResolver pr : ordered) {
            PlaceholderResolver resolver = pr.resolver();
            try {
                String next = resolver.resolve(playerId, current);
                if (next != null) {
                    current = next;
                }
            } catch (Throwable t) {
                LOGGER.warn("Placeholder resolver '{}' failed", safeResolverId(resolver), t);
            }
        }
        return current;
    }

    private static String safeResolverId(PlaceholderResolver resolver) {
        try {
            String id = resolver.id();
            return id != null ? id : resolver.getClass().getName();
        } catch (Throwable t) {
            return resolver.getClass().getName();
        }
    }

    // ---- Notification channels ----

    @Override
    public ExtensionRegistration registerNotificationChannel(NotificationChannel channel) {
        Objects.requireNonNull(channel, "channel");
        String rawId = channel.id();
        if (rawId == null || rawId.trim().isEmpty()) {
            throw new IllegalArgumentException("NotificationChannel id must not be null or blank");
        }
        String normalizedId = rawId.trim().toLowerCase(Locale.ROOT);
        if ("*".equals(normalizedId)) {
            throw new IllegalArgumentException("NotificationChannel id '*' is reserved");
        }
        if (normalizedId.length() > NotificationChannel.MAX_ID_LENGTH) {
            throw new IllegalArgumentException(
                    "NotificationChannel id '" + normalizedId + "' exceeds maximum length of "
                            + NotificationChannel.MAX_ID_LENGTH);
        }
        RegistrationEntry<NotificationChannel> entry = new RegistrationEntry<>(channel);
        notificationChannels.add(entry);
        return () -> notificationChannels.remove(entry);
    }

    /**
     * Returns all registered {@link NotificationChannel}s deduplicated by
     * lowercase {@link NotificationChannel#id()} (highest priority wins on
     * collision) and ordered by priority descending.
     */
    public List<NotificationChannel> notificationChannels() {
        List<NotificationChannel> sorted = new ArrayList<>(notificationChannels.size());
        for (RegistrationEntry<NotificationChannel> entry : notificationChannels) {
            sorted.add(entry.value);
        }
        sorted.sort(Comparator.comparingInt(NotificationChannel::priority).reversed());
        Map<String, NotificationChannel> byId = new LinkedHashMap<>();
        for (NotificationChannel channel : sorted) {
            byId.putIfAbsent(channel.id().trim().toLowerCase(Locale.ROOT), channel);
        }
        return List.copyOf(byId.values());
    }

    public List<NotificationChannel> availableNotificationChannels() {
        return notificationChannels().stream()
                .filter(NotificationChannel::isAvailable)
                .toList();
    }

    public Optional<NotificationChannel> notificationChannel(String id) {
        Objects.requireNonNull(id, "id");
        String normalized = id.trim().toLowerCase(Locale.ROOT);
        return notificationChannels().stream()
                .filter(c -> c.id().trim().equalsIgnoreCase(normalized))
                .findFirst();
    }

    // ---- Attachment handlers ----

    @Override
    public ExtensionRegistration registerAttachmentHandler(AttachmentHandler handler) {
        Objects.requireNonNull(handler, "handler");
        Objects.requireNonNull(handler.type(), "handler.type()");
        RegistrationEntry<AttachmentHandler> entry = new RegistrationEntry<>(handler);
        attachmentHandlers.add(entry);
        return () -> attachmentHandlers.remove(entry);
    }

    public Optional<AttachmentHandler> attachmentHandler(AttachmentType type) {
        Objects.requireNonNull(type, "type");
        return attachmentHandlers.stream()
                .map(e -> e.value)
                .filter(h -> h.type().equals(type))
                .max(Comparator.comparingInt(AttachmentHandler::priority));
    }

    public List<AttachmentHandler> attachmentHandlers() {
        List<AttachmentHandler> sorted = new ArrayList<>(attachmentHandlers.size());
        for (RegistrationEntry<AttachmentHandler> entry : attachmentHandlers) {
            sorted.add(entry.value);
        }
        sorted.sort(Comparator.comparingInt(AttachmentHandler::priority).reversed());
        Map<AttachmentType, AttachmentHandler> byType = new LinkedHashMap<>();
        for (AttachmentHandler handler : sorted) {
            byType.putIfAbsent(handler.type(), handler);
        }
        return List.copyOf(byType.values());
    }
}
