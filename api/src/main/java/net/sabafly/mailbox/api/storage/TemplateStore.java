package net.sabafly.mailbox.api.storage;

import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.model.MailMetadata;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.SystemUser;

import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.LinkedHashMap;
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

    /**
     * Returns lightweight schedule headers for all active auto-send templates at
     * {@code now} without requiring template content, metadata, sender payloads,
     * or attachment blobs to be loaded.
     *
     * @param now current timestamp
     * @return list of active auto-send template headers
     */
    default CompletableFuture<List<AutoSendTemplateHeader>> getActiveAutoSendTemplateHeaders(LocalDateTime now) {
        return getActiveAutoSendTemplates(now).thenApply(templates -> templates.stream()
                .map(t -> new AutoSendTemplateHeader(
                        t.id(),
                        t.sender().id(),
                        t.sender() instanceof SystemUser || t.sender().isActive(),
                        t.startTime(),
                        t.endTime(),
                        t.interval(),
                        t.permission(),
                        t.codPrice(),
                        !t.attachments().isEmpty(),
                        t.attachments().stream().anyMatch(a -> AttachmentType.CURRENCY.equals(a.type()))))
                .toList());
    }

    /**
     * Batch-loads full templates for the requested identifiers. Missing IDs are
     * omitted from the returned map.
     *
     * @param ids template identifiers to load
     * @return map of found template IDs to their full stored representations
     */
    default CompletableFuture<Map<UUID, StoredMailTemplate>> getTemplatesByIds(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return CompletableFuture.completedFuture(Map.of());
        }
        List<UUID> uniqueIds = ids.stream().distinct().toList();
        List<CompletableFuture<Optional<StoredMailTemplate>>> futures = uniqueIds.stream()
                .map(this::getTemplate)
                .toList();
        return CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                .thenApply(_ -> {
                    Map<UUID, StoredMailTemplate> result = new LinkedHashMap<>(uniqueIds.size());
                    for (CompletableFuture<Optional<StoredMailTemplate>> future : futures) {
                        future.join().ifPresent(t -> result.put(t.id(), t));
                    }
                    return result;
                });
    }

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
