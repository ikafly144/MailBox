package net.sabafly.mailbox.paper.service;

import net.sabafly.mailbox.paper.mail.attachments.AttachmentFactoryImpl;
import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.attachment.AttachmentFactory;
import net.sabafly.mailbox.api.event.EventBus;
import net.sabafly.mailbox.api.module.ModuleManager;
import net.sabafly.mailbox.api.service.MailBoxUI;
import net.sabafly.mailbox.api.service.MailService;
import net.sabafly.mailbox.api.service.TemplateService;
import net.sabafly.mailbox.api.service.UserService;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.Optional;

@NullMarked
public final class MailBoxApiImpl implements MailBoxAPI {

    private final UserService users;
    private final MailService mails;
    private final TemplateService templates;
    private final AttachmentFactory attachments;
    private final @Nullable MailBoxUI ui;
    private final EventBus events;
    private final ModuleManager modules;

    public MailBoxApiImpl(
            UserService users,
            MailService mails,
            TemplateService templates,
            @Nullable MailBoxUI ui,
            EventBus events,
            ModuleManager modules) {
        this.users = Objects.requireNonNull(users, "users");
        this.mails = Objects.requireNonNull(mails, "mails");
        this.templates = Objects.requireNonNull(templates, "templates");
        this.attachments = new AttachmentFactoryImpl();
        this.ui = ui;
        this.events = Objects.requireNonNull(events, "events");
        this.modules = Objects.requireNonNull(modules, "modules");
    }

    @Override
    public UserService users() {
        return users;
    }

    @Override
    public MailService mails() {
        return mails;
    }

    @Override
    public TemplateService templates() {
        return templates;
    }

    @Override
    public AttachmentFactory attachments() {
        return attachments;
    }

    @Override
    public Optional<MailBoxUI> ui() {
        return Optional.ofNullable(ui);
    }

    @Override
    public EventBus events() {
        return events;
    }

    @Override
    public ModuleManager modules() {
        return modules;
    }
}
