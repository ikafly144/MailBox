package net.sabafly.mailbox.paper.ui.core;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

@NullMarked
public final class DialogClickScope {

    public static final ClickCallback.Options DEFAULT_OPTIONS = ClickCallback.Options.builder()
            .uses(1)
            .lifetime(Duration.ofMinutes(30))
            .build();

    private final AtomicBoolean consumed = new AtomicBoolean(false);
    private final Function<Runnable, ClickEvent<?>> clickEventFactory;

    public DialogClickScope() {
        this(action -> ClickEvent.callback(_ -> action.run(), DEFAULT_OPTIONS));
    }

    public DialogClickScope(Function<Runnable, ClickEvent<?>> clickEventFactory) {
        this.clickEventFactory = Objects.requireNonNull(clickEventFactory, "clickEventFactory");
    }

    public boolean tryConsume() {
        return consumed.compareAndSet(false, true);
    }

    public Runnable guard(Runnable action) {
        Objects.requireNonNull(action, "action");
        return () -> {
            if (!tryConsume()) {
                return;
            }
            action.run();
        };
    }

    public ClickEvent<?> register(Runnable action) {
        return clickEventFactory.apply(guard(action));
    }

    public Component link(Component label, @Nullable Component tooltip, Runnable action) {
        Objects.requireNonNull(label, "label");
        Component result = label.clickEvent(register(action));
        if (tooltip != null) {
            result = result.hoverEvent(HoverEvent.showText(tooltip));
        }
        return result;
    }

    public Component actionBadge(
            Component label,
            TextColor color,
            @Nullable Component tooltip,
            Runnable action) {
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(color, "color");
        Component badge = Component.text("[", color)
                .append(label.colorIfAbsent(color))
                .append(Component.text("]", color));
        return link(badge, tooltip, action);
    }

    public Component tabBadge(
            Component label,
            boolean active,
            @Nullable Component tooltip,
            Runnable action) {
        Objects.requireNonNull(label, "label");
        if (active) {
            Component badge = Component.text("[", NamedTextColor.GOLD)
                    .append(label.colorIfAbsent(NamedTextColor.GOLD).decorate(TextDecoration.BOLD))
                    .append(Component.text("]", NamedTextColor.GOLD));
            if (tooltip != null) {
                badge = badge.hoverEvent(HoverEvent.showText(tooltip));
            }
            return badge;
        }
        return actionBadge(label, NamedTextColor.GRAY, tooltip, action);
    }

    public void invalidate() {
        consumed.set(true);
    }

    public boolean isInvalidated() {
        return consumed.get();
    }
}
