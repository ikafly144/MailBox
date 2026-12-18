package net.sabafly.mailbox.paper.module.extension;

import net.sabafly.mailbox.paper.notification.NotificationChannel;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import org.bukkit.OfflinePlayer;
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
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Thread-safe registry of module-provided service abstractions and UI/command
 * extension points.
 */
@NullMarked
public final class ModuleExtensions {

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
    private final CopyOnWriteArrayList<RegistrationEntry<AttachmentUiContributor>> attachmentUiContributors =
            new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<RegistrationEntry<AttachmentCommandContributor>> attachmentCommandContributors =
            new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<RegistrationEntry<AttachmentHandler>> attachmentHandlers =
            new CopyOnWriteArrayList<>();

    // ---- Economy (namespaced multi-currency) ----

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

    public String resolvePlaceholders(OfflinePlayer player, String text) {
        Objects.requireNonNull(player, "player");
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
                String next = resolver.resolve(player, current);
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

    // ---- Attachment UI contributors ----

    public ExtensionRegistration registerAttachmentUiContributor(AttachmentUiContributor contributor) {
        Objects.requireNonNull(contributor, "contributor");
        RegistrationEntry<AttachmentUiContributor> entry = new RegistrationEntry<>(contributor);
        attachmentUiContributors.add(entry);
        return () -> attachmentUiContributors.remove(entry);
    }

    public List<AttachmentUiContributor> attachmentUiContributors() {
        List<AttachmentUiContributor> list = new ArrayList<>(attachmentUiContributors.size());
        for (RegistrationEntry<AttachmentUiContributor> entry : attachmentUiContributors) {
            list.add(entry.value);
        }
        list.sort(Comparator.comparingInt(AttachmentUiContributor::priority).reversed());
        return List.copyOf(list);
    }

    // ---- Attachment command contributors ----

    public ExtensionRegistration registerAttachmentCommandContributor(AttachmentCommandContributor contributor) {
        Objects.requireNonNull(contributor, "contributor");
        RegistrationEntry<AttachmentCommandContributor> entry = new RegistrationEntry<>(contributor);
        attachmentCommandContributors.add(entry);
        return () -> attachmentCommandContributors.remove(entry);
    }

    public List<AttachmentCommandContributor> attachmentCommandContributors() {
        List<AttachmentCommandContributor> list = new ArrayList<>(attachmentCommandContributors.size());
        for (RegistrationEntry<AttachmentCommandContributor> entry : attachmentCommandContributors) {
            list.add(entry.value);
        }
        list.sort(Comparator.comparingInt(AttachmentCommandContributor::priority).reversed());
        return List.copyOf(list);
    }

    // ---- Attachment handlers ----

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
