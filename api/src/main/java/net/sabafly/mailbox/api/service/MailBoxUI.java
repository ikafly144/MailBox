package net.sabafly.mailbox.api.service;

import net.sabafly.mailbox.api.model.MailUser;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;

/**
 * Service for opening MailBox user interfaces for online players.
 */
public interface MailBoxUI {

    void openInbox(Player viewer);

    void openInbox(Player viewer, MailUser owner);

    void openCompose(Player viewer, @Nullable MailUser recipient);
}
