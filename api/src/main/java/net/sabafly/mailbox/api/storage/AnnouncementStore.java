package net.sabafly.mailbox.api.storage;

import net.sabafly.mailbox.api.model.MailUser;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Optional asynchronous store for point-in-time broadcast template announcements.
 */
public interface AnnouncementStore {

    /**
     * Pair of recipient and pre-rendered mail for batch announcement delivery.
     */
    record DeliveryEntry(MailUser user, StoredMail mail) {
        public DeliveryEntry {
            Objects.requireNonNull(user, "user");
            Objects.requireNonNull(mail, "mail");
        }
    }

    /**
     * Outcome of a batch announcement delivery attempt.
     *
     * @param deliveredUserIds   UUIDs of recipients that received mail in this batch
     * @param announcementActive {@code false} if the announcement was missing, cancelled,
     *                           or had an inactive sender so further paging should stop
     */
    record BatchDeliveryResult(Set<UUID> deliveredUserIds, boolean announcementActive) {
        public BatchDeliveryResult {
            deliveredUserIds = Set.copyOf(Objects.requireNonNull(deliveredUserIds, "deliveredUserIds"));
        }

        public static BatchDeliveryResult inactive() {
            return new BatchDeliveryResult(Set.of(), false);
        }
    }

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

    /**
     * Attempts to deliver an announcement to a batch of recipients.
     *
     * <p>The default implementation delegates sequentially to
     * {@link #tryDeliverAnnouncementMail(MailUser, StoredTemplateAnnouncement, StoredMail)}
     * for compatibility with custom {@link DataStore} implementations.</p>
     *
     * @param announcement announcement snapshot
     * @param deliveries   recipient/mail pairs to deliver
     * @return batch delivery outcome containing delivered user UUIDs and active flag
     */
    default CompletableFuture<BatchDeliveryResult> tryDeliverAnnouncementMailBatch(
            StoredTemplateAnnouncement announcement,
            List<DeliveryEntry> deliveries) {
        Objects.requireNonNull(announcement, "announcement");
        Objects.requireNonNull(deliveries, "deliveries");
        if (deliveries.isEmpty()) {
            return CompletableFuture.completedFuture(new BatchDeliveryResult(Set.of(), true));
        }
        CompletableFuture<Set<UUID>> chain = CompletableFuture.completedFuture(new LinkedHashSet<>());
        for (DeliveryEntry entry : deliveries) {
            chain = chain.thenCompose(delivered -> tryDeliverAnnouncementMail(entry.user(), announcement, entry.mail())
                    .thenApply(success -> {
                        if (Boolean.TRUE.equals(success)) {
                            delivered.add(entry.user().id());
                        }
                        return delivered;
                    }));
        }
        return chain.thenApply(delivered -> new BatchDeliveryResult(delivered, true));
    }

    CompletableFuture<Set<UUID>> getDeliveredAnnouncementIds(UUID userId, Collection<UUID> announcementIds);
}
