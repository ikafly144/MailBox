package net.sabafly.mailbox.api.storage;

import net.sabafly.mailbox.api.model.MailUser;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Optional asynchronous store for point-in-time broadcast template announcements.
 */
public interface AnnouncementStore {

    CompletableFuture<Void> createAnnouncement(StoredTemplateAnnouncement announcement);

    CompletableFuture<Optional<StoredTemplateAnnouncement>> getAnnouncement(UUID announcementId);

    CompletableFuture<List<StoredTemplateAnnouncement>> getAnnouncements(int page, int pageSize);

    CompletableFuture<Long> countAnnouncements();

    CompletableFuture<List<StoredTemplateAnnouncement>> getAnnouncementsByTemplate(
            UUID templateId, int page, int pageSize);

    CompletableFuture<Long> countAnnouncementsByTemplate(UUID templateId);

    CompletableFuture<List<StoredTemplateAnnouncement>> getActiveAnnouncements(LocalDateTime now);

    CompletableFuture<Long> countActiveAnnouncementsByTemplate(UUID templateId, LocalDateTime now);

    CompletableFuture<Boolean> cancelAnnouncement(UUID announcementId, LocalDateTime cancelledAt);

    CompletableFuture<Boolean> tryDeliverAnnouncementMail(
            MailUser user, StoredTemplateAnnouncement announcement, StoredMail mail);

    CompletableFuture<Set<UUID>> getDeliveredAnnouncementIds(UUID userId, Collection<UUID> announcementIds);
}
