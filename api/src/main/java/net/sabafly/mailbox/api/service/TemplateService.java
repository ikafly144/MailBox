package net.sabafly.mailbox.api.service;

import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailTemplate;
import net.sabafly.mailbox.api.model.MailTemplateDraft;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.query.Page;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Asynchronous service for creating, querying, updating, and sending mail
 * templates.
 */
public interface TemplateService {

    CompletableFuture<MailTemplate> create(Consumer<MailTemplateDraft.Builder> configurator);

    CompletableFuture<MailTemplate> update(MailTemplate template);

    CompletableFuture<Optional<MailTemplate>> findById(UUID id);

    CompletableFuture<Optional<MailTemplate>> findBySubject(String subject);

    CompletableFuture<Page<MailTemplate>> list(int page, int pageSize);

    CompletableFuture<Page<MailTemplate>> listBySender(MailUser sender, int page, int pageSize);

    CompletableFuture<List<MailTemplate>> listAll();

    CompletableFuture<Void> delete(UUID templateId);

    CompletableFuture<Mail> sendTemplate(UUID templateId, MailUser receiver);
}
