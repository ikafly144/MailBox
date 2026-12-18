package net.sabafly.mailbox.paper.commands.arguments;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import io.papermc.paper.command.brigadier.argument.CustomArgumentType;
import net.sabafly.mailbox.paper.MailBoxPaper;
import org.jspecify.annotations.NonNull;

import java.util.concurrent.CompletableFuture;

import static net.sabafly.mailbox.paper.MailBoxPaper.dataStore;
import static net.sabafly.mailbox.common.storage.StorageFutures.await;

public class MailTemplateArgumentType implements CustomArgumentType<MailTemplateRef, String> {

    @Override
    public @NonNull MailTemplateRef parse(@NonNull StringReader reader) throws CommandSyntaxException {
        var input = getNativeType().parse(reader);
        return MailTemplateRef.of(input);
    }

    @Override
    public <S> @NonNull CompletableFuture<Suggestions> listSuggestions(@NonNull CommandContext<S> context,
            SuggestionsBuilder builder) {
        var input = builder.getRemainingLowerCase();
        return MailBoxPaper.executor().supplyAsync(() -> {
            dataStore().templates().map(ts -> await(ts.getAllTemplateSubjects())).orElse(java.util.List.of()).stream()
                    .filter(title -> title.toLowerCase().startsWith(input))
                    .map(StringArgumentType::escapeIfRequired)
                    .forEach(builder::suggest);
            return builder.build();
        });
    }

    @Override
    public @NonNull ArgumentType<String> getNativeType() {
        return StringArgumentType.string();
    }
}
