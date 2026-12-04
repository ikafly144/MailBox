package net.sabafly.mailbox.api;

import net.sabafly.mailbox.api.attachment.AttachmentFactory;
import net.sabafly.mailbox.api.service.MailBoxUI;
import net.sabafly.mailbox.api.service.MailService;
import net.sabafly.mailbox.api.service.TemplateService;
import net.sabafly.mailbox.api.service.UserService;

/**
 * Root entry point for the MailBox plugin public API.
 * Obtain an instance via {@link MailBoxProvider#get()}.
 */
public interface MailBoxAPI {

    /**
     * @return service for managing and looking up mail users
     */
    UserService users();

    /**
     * @return service for sending, querying, reading, claiming, and deleting mails
     */
    MailService mails();

    /**
     * @return service for managing mail templates
     */
    TemplateService templates();

    /**
     * @return factory for creating attachment builders
     */
    AttachmentFactory attachments();

    /**
     * @return service for opening MailBox user interfaces for players
     */
    MailBoxUI ui();
}
