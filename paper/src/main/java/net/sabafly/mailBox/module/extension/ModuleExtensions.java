package net.sabafly.mailBox.module.extension;

import net.sabafly.mailBox.notification.ToastNotifier;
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
import java.util.concurrent.atomic.AtomicReference;

/**
 * Thread-safe registry of module-provided service abstractions and UI/command
 * extension points.
 */
@NullMarked
public final class ModuleExtensions {

    private static final Logger LOGGER = LoggerFactory.getLogger(ModuleExtensions.class);

    private final CopyOnWriteArrayList<EconomyProvider> economyProviders = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<PlaceholderResolver> placeholderResolvers = new CopyOnWriteArrayList<>();
    private final AtomicReference<ToastNotifier> toastNotifier = new AtomicReference<>(ToastNotifier.NO_OP);
    private final CopyOnWriteArrayList<AttachmentUiContributor> attachmentUiContributors = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<AttachmentCommandContributor> attachmentCommandContributors =
            new CopyOnWriteArrayList<>();

    // ---- Economy (namespaced multi-currency) ----

    public ExtensionRegistration registerEconomyProvider(EconomyProvider provider) {
        Objects.requireNonNull(provider, "provider");
        economyProviders.add(provider);
        return () -> economyProviders.removeIf(existing -> existing == provider);
    }

    public boolean hasAvailableEconomy() {
        return resolveCurrency(null).isPresent();
    }

    /**
     * @return the highest-priority currently available {@link EconomyProvider},
     *         or {@link EconomyProvider#NO_OP} if none is available
     */
    public EconomyProvider primaryEconomy() {
        return economyProviders.stream()
                .filter(EconomyProvider::isAvailable)
                .max(Comparator.comparingInt(EconomyProvider::priority))
                .orElse(EconomyProvider.NO_OP);
    }

    /**
     * Looks up the highest-priority available provider owning {@code namespace}.
     */
    public Optional<EconomyProvider> economyByNamespace(String namespace) {
        Objects.requireNonNull(namespace, "namespace");
        String normalized = namespace.trim().toLowerCase(Locale.ROOT);
        return economyProviders.stream()
                .filter(EconomyProvider::isAvailable)
                .filter(p -> p.namespace().equalsIgnoreCase(normalized))
                .max(Comparator.comparingInt(EconomyProvider::priority));
    }

    /**
     * Resolves a {@link CurrencyId} to a {@link ResolvedCurrency}.
     * When {@code currencyId} is {@code null}, resolves the primary economy
     * provider's default currency.
     */
    public Optional<ResolvedCurrency> resolveCurrency(@Nullable CurrencyId currencyId) {
        if (currencyId == null) {
            EconomyProvider primary = primaryEconomy();
            if (!primary.isAvailable()) {
                return Optional.empty();
            }
            return Optional.of(new ResolvedCurrency(primary, primary.defaultCurrencyId()));
        }
        return economyProviders.stream()
                .filter(EconomyProvider::isAvailable)
                .filter(p -> p.namespace().equalsIgnoreCase(currencyId.namespace()))
                .filter(p -> p.supportsCurrency(currencyId.currency()))
                .max(Comparator.comparingInt(EconomyProvider::priority))
                .map(p -> new ResolvedCurrency(p, currencyId));
    }

    /**
     * Lists all distinct currencies currently offered across all available
     * economy providers, ordered by provider priority descending.
     */
    public List<ResolvedCurrency> availableCurrencies() {
        List<EconomyProvider> sorted = economyProviders.stream()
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
        placeholderResolvers.add(resolver);
        return () -> placeholderResolvers.removeIf(existing -> existing == resolver);
    }

    public boolean hasAvailablePlaceholderResolver() {
        return placeholderResolvers.stream().anyMatch(PlaceholderResolver::isAvailable);
    }

    /**
     * Applies all available {@link PlaceholderResolver}s in descending
     * {@link PlaceholderResolver#priority()} order. Failures in individual
     * resolvers are logged and isolated so remaining resolvers still run.
     */
    public String resolvePlaceholders(OfflinePlayer player, String text) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(text, "text");
        if (placeholderResolvers.isEmpty()) {
            return text;
        }
        List<PlaceholderResolver> ordered = placeholderResolvers.stream()
                .filter(PlaceholderResolver::isAvailable)
                .sorted(Comparator.comparingInt(PlaceholderResolver::priority).reversed())
                .toList();
        String current = text;
        for (PlaceholderResolver resolver : ordered) {
            try {
                String next = resolver.resolve(player, current);
                if (next != null) {
                    current = next;
                }
            } catch (Throwable t) {
                LOGGER.warn("Placeholder resolver '{}' failed", resolver.id(), t);
            }
        }
        return current;
    }

    // ---- Toast notifier ----

    public ExtensionRegistration registerToastNotifier(ToastNotifier notifier) {
        Objects.requireNonNull(notifier, "notifier");
        toastNotifier.set(notifier);
        return () -> toastNotifier.compareAndSet(notifier, ToastNotifier.NO_OP);
    }

    public ToastNotifier toastNotifier() {
        return toastNotifier.get();
    }

    // ---- Attachment UI contributors ----

    public ExtensionRegistration registerAttachmentUiContributor(AttachmentUiContributor contributor) {
        Objects.requireNonNull(contributor, "contributor");
        attachmentUiContributors.add(contributor);
        return () -> attachmentUiContributors.removeIf(existing -> existing == contributor);
    }

    public List<AttachmentUiContributor> attachmentUiContributors() {
        List<AttachmentUiContributor> list = new ArrayList<>(attachmentUiContributors);
        list.sort(Comparator.comparingInt(AttachmentUiContributor::priority).reversed());
        return List.copyOf(list);
    }

    // ---- Attachment command contributors ----

    public ExtensionRegistration registerAttachmentCommandContributor(AttachmentCommandContributor contributor) {
        Objects.requireNonNull(contributor, "contributor");
        attachmentCommandContributors.add(contributor);
        return () -> attachmentCommandContributors.removeIf(existing -> existing == contributor);
    }

    public List<AttachmentCommandContributor> attachmentCommandContributors() {
        List<AttachmentCommandContributor> list = new ArrayList<>(attachmentCommandContributors);
        list.sort(Comparator.comparingInt(AttachmentCommandContributor::priority).reversed());
        return List.copyOf(list);
    }
}
