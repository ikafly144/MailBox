package net.sabafly.mailBox.commands.arguments;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import io.papermc.paper.command.brigadier.argument.CustomArgumentType;
import net.sabafly.mailBox.MailBox;
import net.sabafly.mailBox.mail.MailTemplateImpl;
import org.jspecify.annotations.NonNull;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import net.sabafly.mailBox.storage.StorageMapper;
import static net.sabafly.mailBox.MailBox.dataStore;
import static net.sabafly.mailBox.storage.StorageFutures.await;

public class MailTemplateArgumentType implements CustomArgumentType<MailTemplateImpl, String> {

    private static final DynamicCommandExceptionType NO_SUCH_TEMPLATE_EXCEPTION = new DynamicCommandExceptionType(
            input -> () -> "No mail template found with id or subject: " + input);

    @Override
    public @NonNull MailTemplateImpl parse(@NonNull StringReader reader) throws CommandSyntaxException {
        var input = getNativeType().parse(reader);
        try {
            var id = UUID.fromString(input);
            var template = dataStore().templates().flatMap(ts -> await(ts.getTemplate(id))).map(StorageMapper.DEFAULT::fromStoredTemplate).orElse(null);
            if (template != null)
                return template;
        } catch (IllegalArgumentException ignored) {
        }
        var result = dataStore().templates().flatMap(ts -> await(ts.getTemplateBySubject(input, true))).map(StorageMapper.DEFAULT::fromStoredTemplate).orElse(null);
        if (result == null) {
            throw NO_SUCH_TEMPLATE_EXCEPTION.create(input);
        }
        return result;
    }

    @Override
    public <S> @NonNull CompletableFuture<Suggestions> listSuggestions(@NonNull CommandContext<S> context,
            SuggestionsBuilder builder) {
        var input = builder.getRemainingLowerCase();
        return MailBox.executor().supplyAsync(() -> {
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
