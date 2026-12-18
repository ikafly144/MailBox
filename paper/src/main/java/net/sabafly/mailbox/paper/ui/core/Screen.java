package net.sabafly.mailbox.paper.ui.core;

import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;

@NullMarked
public interface Screen {

    Player viewer();

    void open();

    default void refresh() {
        open();
    }

    default void close() {
    }
}
