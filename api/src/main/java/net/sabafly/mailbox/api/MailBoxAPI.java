package net.sabafly.mailbox.api;

import net.sabafly.mailbox.api.attachment.AttachmentFactory;
import net.sabafly.mailbox.api.event.EventBus;
import net.sabafly.mailbox.api.module.ModuleManager;
import net.sabafly.mailbox.api.service.MailBoxUI;
import net.sabafly.mailbox.api.service.MailService;
import net.sabafly.mailbox.api.service.TemplateService;
import net.sabafly.mailbox.api.service.UserService;

import java.util.Optional;

/**
 * Root entry point for the platform-independent MailBox public API.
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
     * @return service for opening MailBox user interfaces for players, or
     *         {@link Optional#empty()} on headless or proxy platforms
     */
    Optional<MailBoxUI> ui();

    /**
     * @return platform-independent event bus for MailBox lifecycle events
     */
    EventBus events();

    /**
     * @return manager for discovering, registering, and controlling MailBox
     *         modules
     */
    ModuleManager modules();
}
