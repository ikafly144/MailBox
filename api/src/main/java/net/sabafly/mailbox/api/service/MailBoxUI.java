package net.sabafly.mailbox.api.service;

import net.sabafly.mailbox.api.model.MailUser;
import org.jspecify.annotations.Nullable;

import java.util.UUID;

/**
 * Service for opening MailBox user interfaces for online players.
 */
public interface MailBoxUI {

    void openInbox(UUID viewerId);

    void openInbox(UUID viewerId, MailUser owner);

    void openCompose(UUID viewerId, @Nullable MailUser recipient);
}
