package net.sabafly.mailbox.api.storage;

import net.sabafly.mailbox.api.model.MailMetadata;
import net.sabafly.mailbox.api.model.MailUser;

import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Optional asynchronous store for reusable mail templates and auto-send delivery records.
 */
public interface TemplateStore {

    CompletableFuture<Void> createTemplate(StoredMailTemplate template);

    CompletableFuture<Void> updateTemplate(StoredMailTemplate template);

    CompletableFuture<Optional<StoredMailTemplate>> getTemplate(UUID id);

    CompletableFuture<List<StoredMailTemplate>> getTemplates(int page, int pageSize);

    default CompletableFuture<List<StoredMailTemplate>> getTemplates(int page) {
        return getTemplates(page, DataStore.DEFAULT_PAGE_SIZE);
    }

    CompletableFuture<Integer> countTemplates();

    CompletableFuture<List<StoredMailTemplate>> getTemplatesBySender(MailUser sender, int page, int pageSize);

    default CompletableFuture<List<StoredMailTemplate>> getTemplatesBySender(MailUser sender, int page) {
        return getTemplatesBySender(sender, page, DataStore.DEFAULT_PAGE_SIZE);
    }

    CompletableFuture<Integer> countTemplatesBySender(MailUser sender);

    CompletableFuture<List<StoredMailTemplate>> getAllTemplates();

    CompletableFuture<Void> deleteTemplate(UUID templateId);

    CompletableFuture<MailMetadata> getTemplateMetadata(UUID templateId);

    CompletableFuture<List<String>> getAllTemplateSubjects();

    CompletableFuture<Optional<StoredMailTemplate>> getTemplateBySubject(String subject, boolean ignoreCase);

    CompletableFuture<Boolean> existsTemplateBySubject(String subject);

    CompletableFuture<List<StoredMailTemplate>> getActiveAutoSendTemplates(LocalDateTime now);

    CompletableFuture<Void> createUserTemplate(MailUser user, UUID templateId, int interval);

    CompletableFuture<Void> deleteUserTemplate(MailUser user, UUID templateId, int interval);

    CompletableFuture<Boolean> hasUserTemplate(MailUser user, UUID templateId, int interval);

    CompletableFuture<Optional<LocalDateTime>> getUserTemplateTime(MailUser user, UUID templateId, int interval);

    CompletableFuture<List<UserTemplateEntry>> getUserTemplates(MailUser user, int page);

    CompletableFuture<List<MailUser>> getUserTemplatesByTemplate(UUID templateId, int interval, int page);

    CompletableFuture<Map<UserTemplateKey, LocalDateTime>> getUserTemplateTimesBatch(
            Collection<UUID> userIds, Collection<UUID> templateIds);

    CompletableFuture<Boolean> tryDeliverAutoSendMail(
            MailUser user, UUID templateId, int interval, @Nullable Duration expectedInterval, StoredMail mail);
}
