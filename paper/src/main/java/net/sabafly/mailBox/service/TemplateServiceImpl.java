package net.sabafly.mailBox.service;

import net.sabafly.mailBox.database.Database;
import net.sabafly.mailBox.mail.MailTemplateImpl;
import net.sabafly.mailBox.mail.SystemMailUser;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailDraft;
import net.sabafly.mailbox.api.model.MailMetadataKeys;
import net.sabafly.mailbox.api.model.MailTemplate;
import net.sabafly.mailbox.api.model.MailTemplateDraft;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.query.Page;
import net.sabafly.mailbox.api.service.MailService;
import net.sabafly.mailbox.api.service.TemplateService;
import org.jspecify.annotations.NullMarked;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

@NullMarked
public class TemplateServiceImpl implements TemplateService {

    private final Database database;
    private final AsyncExecutor executor;
    private final MailService mailService;

    public TemplateServiceImpl(Database database, AsyncExecutor executor, MailService mailService) {
        this.database = Objects.requireNonNull(database, "database");
        this.executor = Objects.requireNonNull(executor, "executor");
        this.mailService = Objects.requireNonNull(mailService, "mailService");
    }

    @Override
    public CompletableFuture<MailTemplate> create(Consumer<MailTemplateDraft.Builder> configurator) {
        Objects.requireNonNull(configurator, "configurator");
        MailTemplateDraft.Builder builder = MailTemplateDraft.builder();
        configurator.accept(builder);
        MailTemplateDraft draft = builder.build();

        return executor.supplyAsync(() -> {
            boolean duplicate = database.getAllMailTemplates().stream()
                    .anyMatch(t -> t.subject().equals(draft.subject()));
            if (duplicate) {
                throw MailException.templateAlreadyExists(draft.subject());
            }
            MailUser sender = draft.sender() != null ? draft.sender() : SystemMailUser.SYSTEM_USER;
            MailTemplateImpl template = MailTemplateImpl.fromDraft(draft, sender);
            database.createMailTemplate(template);
            return template;
        });
    }

    @Override
    public CompletableFuture<MailTemplate> update(MailTemplate template) {
        Objects.requireNonNull(template, "template");
        Objects.requireNonNull(template.metadata(), "metadata");
        template.metadata().keys().forEach(MailMetadataKeys::requireNotReserved);
        return executor.supplyAsync(() -> {
            if (template.codPrice() > 0.0
                    && template.attachments().stream().anyMatch(a -> a.type() == AttachmentType.VAULT_VALUE)) {
                throw MailException.codInvalidAmount("COD mail template cannot contain Vault currency attachments");
            }
            MailTemplateImpl impl = template instanceof MailTemplateImpl existing
                    ? new MailTemplateImpl(existing)
                    : MailTemplateImpl.fromDraft(
                            MailTemplateDraft.builder()
                                    .subject(template.subject())
                                    .content(template.content())
                                    .sender(template.sender())
                                    .attachments(template.attachments())
                                    .autoSend(template.autoSend())
                                    .startTime(template.startTime())
                                    .endTime(template.endTime())
                                    .interval(template.interval())
                                    .permission(template.permission())
                                    .codPrice(template.codPrice())
                                    .metadata(template.metadata())
                                    .build(),
                            template.sender());
            database.updateMailTemplate(impl);
            return impl;
        });
    }

    @Override
    public CompletableFuture<Optional<MailTemplate>> findById(UUID id) {
        Objects.requireNonNull(id, "id");
        return executor.supplyAsync(() -> database.getMailTemplate(id).map(t -> t));
    }

    @Override
    public CompletableFuture<Optional<MailTemplate>> findBySubject(String subject) {
        Objects.requireNonNull(subject, "subject");
        return executor.supplyAsync(() -> database.getAllMailTemplates().stream()
                .filter(t -> t.subject().equals(subject))
                .map(t -> (MailTemplate) t)
                .findFirst());
    }

    @Override
    public CompletableFuture<Page<MailTemplate>> list(int page, int pageSize) {
        return executor.supplyAsync(() -> {
            long total = database.countMailTemplates();
            List<MailTemplate> items = List.copyOf(database.getMailTemplates(page, pageSize));
            return new Page<>(items, page, pageSize, total);
        });
    }

    @Override
    public CompletableFuture<Page<MailTemplate>> listBySender(MailUser sender, int page, int pageSize) {
        Objects.requireNonNull(sender, "sender");
        return executor.supplyAsync(() -> {
            long total = database.countMailTemplatesBySender(sender);
            List<MailTemplate> items = List.copyOf(database.getMailTemplatesBySender(sender, page, pageSize));
            return new Page<>(items, page, pageSize, total);
        });
    }

    @Override
    public CompletableFuture<List<MailTemplate>> listAll() {
        return executor.supplyAsync(() -> List.copyOf(database.getAllMailTemplates()));
    }

    @Override
    public CompletableFuture<Void> delete(UUID templateId) {
        Objects.requireNonNull(templateId, "templateId");
        return executor.runAsync(() -> {
            MailTemplateImpl template = database.getMailTemplate(templateId)
                    .orElseThrow(() -> MailException.templateNotFound(templateId.toString()));
            database.deleteMailTemplate(template);
        });
    }

    @Override
    public CompletableFuture<Mail> sendTemplate(UUID templateId, MailUser receiver) {
        Objects.requireNonNull(templateId, "templateId");
        Objects.requireNonNull(receiver, "receiver");
        return executor.supplyAsync(() -> database.getMailTemplate(templateId)
                .orElseThrow(() -> MailException.templateNotFound(templateId.toString())))
                .thenCompose(template -> {
                    var rendered = template.createMail(receiver);
                    if (template.codPrice() > 0.0 && rendered.attachmentsInternal().isEmpty()) {
                        return CompletableFuture.failedFuture(
                                MailException.missingRequirements("COD template requires at least one attachment"));
                    }
                    MailDraft draft = MailDraft.builder()
                            .sender(rendered.sender())
                            .receiver(receiver)
                            .subject(rendered.subject())
                            .content(rendered.content())
                            .attachments(rendered.attachmentsInternal())
                            .codPrice(template.codPrice())
                            .metadata(template.metadata())
                            .build();
                    if (mailService instanceof MailServiceImpl impl) {
                        return impl.sendFromTemplate(draft, template.id());
                    }
                    return mailService.send(draft);
                });
    }
}
