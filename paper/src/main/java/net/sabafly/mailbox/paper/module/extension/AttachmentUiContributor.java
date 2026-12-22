package net.sabafly.mailbox.paper.module.extension;

import io.papermc.paper.registry.data.dialog.ActionButton;
import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import net.sabafly.mailbox.paper.ui.core.ScreenNavigator;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;

import java.util.List;

/**
 * Extension point allowing modules to contribute attachment creation buttons to
 * the compose attachment list UI.
 */
@SuppressWarnings("UnstableApiUsage")
@NullMarked
public interface AttachmentUiContributor {

    String id();

    default int priority() {
        return 0;
    }

    boolean isAvailable(Player viewer, boolean codMode);

    List<ActionButton> buildButtons(Context context);

    interface Context {
        Player viewer();

        ScreenNavigator navigator();

        Config config();

        Messages messages();

        boolean codMode();

        int buttonWidth();

        boolean canAddMore();

        void addAttachment(CommonAttachment<?> attachment);

        void showError(Component message);
    }
}
