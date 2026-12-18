package net.sabafly.mailbox.paper.ui.dialog;

import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.action.DialogActionCallback;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.List;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public final class DialogBuilderHelper {

    public static final int DEFAULT_SINGLE_BUTTON_WIDTH = 150;
    public static final int DEFAULT_TWO_COL_WIDTH = 170;
    public static final int DEFAULT_BODY_WIDTH = 360;
    public static final int DEFAULT_ITEM_DESC_WIDTH = 280;

    private DialogBuilderHelper() {
    }

    public static DialogBase.Builder base(Component title, boolean canCloseWithEscape) {
        return DialogBase.builder(title)
                .canCloseWithEscape(canCloseWithEscape)
                .pause(false)
                .afterAction(DialogBase.DialogAfterAction.NONE);
    }

    public static ActionButton button(
            Component label,
            @Nullable Component tooltip,
            int width,
            DialogActionCallback callback) {
        ActionButton.Builder builder = ActionButton.builder(label)
                .width(width)
                .action(DialogAction.customClick(
                        callback,
                        ClickCallback.Options.builder().uses(1).build()));
        if (tooltip != null) {
            builder.tooltip(tooltip);
        }
        return builder.build();
    }

    public static ActionButton button(Component label, int width, DialogActionCallback callback) {
        return button(label, null, width, callback);
    }

    public static ActionButton button(Component label, DialogActionCallback callback) {
        return button(label, null, DEFAULT_SINGLE_BUTTON_WIDTH, callback);
    }

    public static ActionButton staticButton(
            Component label,
            @Nullable Component tooltip,
            int width,
            ClickEvent<?> clickEvent) {
        ActionButton.Builder builder = ActionButton.builder(label)
                .width(width)
                .action(DialogAction.staticAction(clickEvent));
        if (tooltip != null) {
            builder.tooltip(tooltip);
        }
        return builder.build();
    }

    public static DialogType multiActionOrNotice(
            List<ActionButton> actions,
            ActionButton exitAction,
            int columns) {
        if (actions.isEmpty()) {
            return DialogType.notice(exitAction);
        }
        return DialogType.multiAction(actions)
                .columns(Math.min(columns, actions.size()))
                .exitAction(exitAction)
                .build();
    }
}
