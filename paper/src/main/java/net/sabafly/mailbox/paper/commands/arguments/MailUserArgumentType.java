package net.sabafly.mailbox.paper.commands.arguments;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.argument.ArgumentTypes;
import io.papermc.paper.command.brigadier.argument.CustomArgumentType;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.util.TriState;
import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.paper.mail.PlayerMailUser;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permissible;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import net.sabafly.mailbox.api.storage.DataStore;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

import static net.sabafly.mailbox.paper.MailBoxPaper.dataStore;
import static net.sabafly.mailbox.common.storage.StorageFutures.await;

public class MailUserArgumentType implements CustomArgumentType<MailUserRef, Key> {

    static final int SUGGESTION_LIMIT = 100;

    private static final DynamicCommandExceptionType NO_SUCH_USER_EXCEPTION = new DynamicCommandExceptionType(
            input -> () -> "No such user: " + input);

    public static MailUserArgumentType create() {
        return new MailUserArgumentType(false, null);
    }

    public static MailUserArgumentType withPermission() {
        return new MailUserArgumentType(true, null);
    }

    static MailUserArgumentType withNativeType(boolean perm, @NonNull ArgumentType<Key> nativeType) {
        return new MailUserArgumentType(perm, nativeType);
    }

    private final boolean perm;
    private final ArgumentType<Key> nativeTypeOverride;

    private MailUserArgumentType(boolean perm, ArgumentType<Key> nativeTypeOverride) {
        this.perm = perm;
        this.nativeTypeOverride = nativeTypeOverride;
    }

    @Override
    public @NonNull MailUserRef parse(@NonNull StringReader reader) throws CommandSyntaxException {
        @SuppressWarnings("PatternValidation")
        var key = getNativeType().parse(reader);
        return new MailUserRef(key);
    }

    @Override
    public <S> @NonNull MailUserRef parse(@NonNull StringReader reader, @NonNull S source) throws CommandSyntaxException {
        @SuppressWarnings("PatternValidation")
        var key = getNativeType().parse(reader, source);
        if (source instanceof CommandSourceStack stack) {
            var sender = stack.getSender();
            if (perm && !checkPermission(sender, key)) {
                throw NO_SUCH_USER_EXCEPTION.create(key);
            }
        }
        return new MailUserRef(key);
    }

    @Override
    public <S> @NonNull CompletableFuture<Suggestions> listSuggestions(@NonNull CommandContext<S> context,
            SuggestionsBuilder builder) {
        final var sender = context.getSource() instanceof CommandSourceStack source ? source.getSender() : null;
        final String prefix = builder.getRemainingLowerCase();
        final @Nullable Predicate<Key> filter = !perm
                ? null
                : (sender == null ? _ -> false : key -> checkPermission(sender, key));
        return MailBoxPaper.executor().supplyAsync(() -> {
            List<Key> candidates = resolveSuggestionAddresses(prefix, filter);
            candidates.stream()
                    .map(Key::asMinimalString)
                    .forEach(builder::suggest);
            return builder.build();
        });
    }

    static List<Key> resolveSuggestionAddresses() {
        return resolveSuggestionAddresses("", null);
    }

    static List<Key> resolveSuggestionAddresses(@Nullable String prefix) {
        return resolveSuggestionAddresses(prefix, null);
    }

    static List<Key> resolveSuggestionAddresses(@Nullable String prefix, @Nullable Predicate<Key> filter) {
        return resolveSuggestionAddresses(dataStore(), prefix, filter);
    }

    static List<Key> resolveSuggestionAddresses(
            DataStore store,
            @Nullable String prefix,
            @Nullable Predicate<Key> filter) {
        if (store.capabilities().supportsGlobalUserEnumeration()) {
            if (filter == null) {
                return await(store.users().searchUserAddresses(prefix, SUGGESTION_LIMIT));
            }
            List<Key> filtered = new ArrayList<>(SUGGESTION_LIMIT);
            String afterAddress = null;
            while (filtered.size() < SUGGESTION_LIMIT) {
                List<Key> batch = afterAddress == null
                        ? await(store.users().searchUserAddresses(prefix, SUGGESTION_LIMIT))
                        : await(store.users().searchUserAddresses(prefix, SUGGESTION_LIMIT, afterAddress));
                if (batch.isEmpty()) {
                    break;
                }
                String nextCursor = batch.getLast().asMinimalString();
                if (afterAddress != null && nextCursor.compareTo(afterAddress) <= 0) {
                    break;
                }
                for (Key key : batch) {
                    if (filter.test(key)) {
                        filtered.add(key);
                        if (filtered.size() >= SUGGESTION_LIMIT) {
                            break;
                        }
                    }
                }
                if (batch.size() < SUGGESTION_LIMIT || filtered.size() >= SUGGESTION_LIMIT) {
                    break;
                }
                afterAddress = nextCursor;
            }
            return List.copyOf(filtered);
        }
        if (Bukkit.getServer() == null) {
            return List.of();
        }
        return resolveOnlineSuggestionAddresses(Bukkit.getOnlinePlayers(), prefix, filter);
    }

    static List<Key> resolveOnlineSuggestionAddresses(
            Collection<? extends Player> players,
            @Nullable String prefix,
            @Nullable Predicate<Key> filter) {
        String normalized = prefix == null ? "" : prefix.trim().toLowerCase(Locale.ROOT);
        String mcPrefix = Key.MINECRAFT_NAMESPACE + ":";
        List<Key> onlineKeys = new ArrayList<>();
        for (Player player : players) {
            try {
                Key key = PlayerMailUser.keyOf(player);
                if (matchesOnlinePrefix(key, normalized, mcPrefix)) {
                    onlineKeys.add(key);
                }
            } catch (IllegalArgumentException ignored) {
            }
        }
        onlineKeys.sort(Comparator.comparing(k -> k.asMinimalString().toLowerCase(Locale.ROOT)));
        if (filter != null) {
            return onlineKeys.stream()
                    .filter(filter)
                    .limit(SUGGESTION_LIMIT)
                    .toList();
        }
        return onlineKeys.size() <= SUGGESTION_LIMIT ? onlineKeys : onlineKeys.subList(0, SUGGESTION_LIMIT);
    }

    private static boolean matchesOnlinePrefix(Key key, String normalizedPrefix, String mcPrefix) {
        if (normalizedPrefix.isEmpty()) {
            return true;
        }
        if (normalizedPrefix.startsWith(mcPrefix)) {
            if (!Key.MINECRAFT_NAMESPACE.equals(key.namespace())) {
                return false;
            }
            return key.value().toLowerCase(Locale.ROOT).startsWith(normalizedPrefix.substring(mcPrefix.length()));
        }
        return key.asMinimalString().toLowerCase(Locale.ROOT).startsWith(normalizedPrefix);
    }

    public static boolean checkPermission(@NonNull Permissible subject, @NonNull Key key) {
        final var userPerm = subject.permissionValue("mailbox.mailto.user." + key.asMinimalString());
        final var namespacePerm = subject.permissionValue("mailbox.mailto.namespace." + key.namespace());
        return userPerm == TriState.TRUE || (namespacePerm == TriState.TRUE && userPerm != TriState.FALSE);
    }

    @Override
    public @NonNull ArgumentType<Key> getNativeType() {
        return nativeTypeOverride != null ? nativeTypeOverride : ArgumentTypes.key();
    }
}
