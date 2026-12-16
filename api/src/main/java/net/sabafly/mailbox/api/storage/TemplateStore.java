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

    /**
     * Atomically verifies delivery eligibility for an auto-send template and,
     * if eligible, records the delivery entry together with creating
     * {@code mail} in a single atomic unit of work.
     * <p>
     * Implementations must compare the template's currently stored send interval
     * against {@code expectedInterval}. A {@code null} {@code expectedInterval}
     * means the caller expects a one-shot template with no resend interval and
     * must not bypass matching: if the stored interval is non-{@code null} (or
     * otherwise differs from {@code expectedInterval}), or if the template does
     * not exist or was already delivered within the active interval, this method
     * must return {@code false} without persisting {@code mail} or updating the
     * delivery record.
     *
     * @param user             recipient user
     * @param templateId       template identifier
     * @param interval         interval slot index computed by the scheduler
     * @param expectedInterval expected resend interval from the template snapshot
     *                         used to compute {@code interval}, or {@code null}
     *                         for a one-shot template
     * @param mail             mail to persist atomically with the delivery record
     * @return future resolving to {@code true} if delivered and persisted,
     *         {@code false} if rejected due to interval mismatch, missing
     *         template, or duplicate/cooldown delivery
     */
    CompletableFuture<Boolean> tryDeliverAutoSendMail(
            MailUser user, UUID templateId, int interval, @Nullable Duration expectedInterval, StoredMail mail);
}
