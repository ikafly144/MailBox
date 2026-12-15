package net.sabafly.mailbox.api.service;

import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailTemplate;
import net.sabafly.mailbox.api.model.MailTemplateDraft;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.TemplateAnnouncement;
import net.sabafly.mailbox.api.query.Page;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Asynchronous service for creating, querying, updating, announcing, and
 * sending mail templates.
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

    /**
     * Broadcasts a template to all currently registered player users and, when
     * {@code endAt} is non-null, continues delivering the snapshotted template
     * to newly registered players until {@code endAt}.
     *
     * @param templateId source template UUID
     * @param endAt      optional cutoff time for newly joining players
     * @return the created announcement snapshot with its initial delivered count
     */
    CompletableFuture<TemplateAnnouncement> announce(UUID templateId, @Nullable LocalDateTime endAt);

    /**
     * Resumes delivering an existing, non-cancelled announcement to any
     * registered player users who have not yet received it, without duplicating
     * deliveries to players who already received this announcement.
     *
     * @param announcementId announcement UUID
     * @return the announcement snapshot with its updated total delivered count
     */
    CompletableFuture<TemplateAnnouncement> resumeAnnouncement(UUID announcementId);

    CompletableFuture<Optional<TemplateAnnouncement>> findAnnouncement(UUID announcementId);

    CompletableFuture<Page<TemplateAnnouncement>> listAnnouncements(int page, int pageSize);

    CompletableFuture<Page<TemplateAnnouncement>> listAnnouncementsByTemplate(
            UUID templateId, int page, int pageSize);

    /**
     * Stops an active announcement early so newly joining players no longer
     * receive it.
     *
     * @param announcementId announcement UUID
     * @return {@code true} if an active announcement was stopped, {@code false}
     *         if it was not found, already ended, or already cancelled
     */
    CompletableFuture<Boolean> cancelAnnouncement(UUID announcementId);
}
