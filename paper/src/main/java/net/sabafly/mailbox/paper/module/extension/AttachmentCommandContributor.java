package net.sabafly.mailbox.paper.module.extension;

import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentFactory;
import org.jspecify.annotations.NullMarked;

import java.util.function.Function;

/**
 * Extension point allowing modules to contribute attachment type subcommands
 * under {@code /mail template edit <template> addattachment type <subcommand>}.
 */
@NullMarked
public interface AttachmentCommandContributor {

    String id();

    default int priority() {
        return 0;
    }

    boolean isAvailable();

    LiteralArgumentBuilder<CommandSourceStack> buildNode(CommandSupport support);

    interface CommandSupport {
        AttachmentFactory attachmentFactory();

        <A extends ArgumentBuilder<CommandSourceStack, A>> A withIconAndExpiration(
                A node,
                Function<CommandContext<CommandSourceStack>, Attachment.Builder<?>> builderSupplier);

        <A extends ArgumentBuilder<CommandSourceStack, A>> A withNameIconAndExpiration(
                A node,
                Function<CommandContext<CommandSourceStack>, Attachment.Builder<?>> builderSupplier);
    }
}
