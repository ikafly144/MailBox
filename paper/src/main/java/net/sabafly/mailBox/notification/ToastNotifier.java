package net.sabafly.mailBox.notification;

import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;

/**
 * Abstraction for sending client toast notifications without directly coupling
 * callers to optional protocol libraries such as PacketEvents.
 */
@NullMarked
public interface ToastNotifier {

    ToastNotifier NO_OP = new ToastNotifier() {
        @Override
        public boolean isAvailable() {
            return false;
        }

        @Override
        public boolean sendToast(Player player, Component title, String iconKey, ToastFrame frame) {
            return false;
        }
    };

    boolean isAvailable();

    boolean sendToast(Player player, Component title, String iconKey, ToastFrame frame);
}
