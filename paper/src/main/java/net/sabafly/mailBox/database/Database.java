package net.sabafly.mailBox.database;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.util.TriState;
import net.sabafly.mailBox.mail.IAttachment;
import net.sabafly.mailBox.mail.MailImpl;
import net.sabafly.mailBox.mail.MailTemplateImpl;
import net.sabafly.mailBox.mail.PlayerMailUser;
import net.sabafly.mailBox.mail.TemplateAnnouncementImpl;
import net.sabafly.mailbox.api.model.CodStatus;
import net.sabafly.mailbox.api.model.MailMetadata;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.query.MailQuery;
import net.sabafly.mailbox.api.query.MailSort;
import net.sabafly.mailbox.api.query.MetadataFilter;
import org.apache.commons.lang3.tuple.Pair;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedSet;
import java.util.UUID;

@NullMarked
public interface Database {

    int PAGE_SIZE = 27;

    void setup();

    void reload();

    void close();

    boolean createUser(MailUser user);

    <U extends MailUser> U getOrCreateUser(U user);

    @Nullable
    <U extends MailUser> U getUser(@Nullable UUID uuid);

    @Nullable
    <U extends MailUser> U getUserByAddress(Key address);

    boolean isUserExists(UUID uuid);

    List<MailUser> getAllUsers();

    default List<PlayerMailUser> getAllPlayerUsers() {
        return getAllUsers().stream()
                .filter(PlayerMailUser.class::isInstance)
                .map(PlayerMailUser.class::cast)
                .toList();
    }

    Map<UUID, MailUser> getUsersByIds(Collection<UUID> ids);

    List<Key> getAllUserAddresses();

    default SortedSet<MailImpl> getMails(MailUser user, TriState read, int page) {
        return getMails(user, read, PAGE_SIZE, (page - 1) * PAGE_SIZE);
    }

    default SortedSet<MailImpl> getAllMails(MailUser user, TriState read) {
        return getMails(user, read, Integer.MAX_VALUE, 0);
    }

    SortedSet<MailImpl> getMails(MailUser user, TriState read, int limit, int offset);

    List<MailImpl> queryMails(MailUser owner, MailQuery query);

    long countMails(MailUser owner, MailQuery query);

    int countMails(MailUser user, TriState read);

    Optional<MailImpl> getMail(UUID id);

    List<MailImpl> getMailsByIds(Collection<UUID> ids);

    void createMail(MailImpl mail);

    void updateMail(MailImpl mail);

    int markMailsRead(Collection<UUID> ids, boolean read);

    void deleteMail(MailImpl mail);

    int deleteMails(Collection<UUID> ids);

    void createMailTemplate(MailTemplateImpl template);

    void updateMailTemplate(MailTemplateImpl template);

    Optional<MailTemplateImpl> getMailTemplate(UUID id);

    List<MailTemplateImpl> getMailTemplates(int page, int pageSize);

    default List<MailTemplateImpl> getMailTemplates(int page) {
        return getMailTemplates(page, PAGE_SIZE);
    }

    int countMailTemplates();

    List<MailTemplateImpl> getMailTemplatesBySender(MailUser sender, int page, int pageSize);

    default List<MailTemplateImpl> getMailTemplatesBySender(MailUser sender, int page) {
        return getMailTemplatesBySender(sender, page, PAGE_SIZE);
    }

    int countMailTemplatesBySender(MailUser sender);

    List<MailTemplateImpl> getAllMailTemplates();

    void deleteMailTemplate(MailTemplateImpl template);

    void createMailAttachment(MailImpl mail, IAttachment<?, ?> attachment);

    void deleteMailAttachment(MailImpl mail, IAttachment<?, ?> attachment);

    void deleteAllMailAttachments(MailImpl mail);

    void updateMailAttachment(MailImpl mail, IAttachment<?, ?> attachment);

    void setMailAttachmentOpened(UUID attachmentId, boolean opened);

    List<IAttachment<?, ?>> getMailAttachments(MailImpl mail);

    Map<UUID, List<IAttachment<?, ?>>> getMailAttachmentsBatch(Collection<UUID> mailIds);

    Optional<IAttachment<?, ?>> getMailAttachment(UUID id);

    void createTemplateAttachment(MailTemplateImpl template, IAttachment<?, ?> attachment);

    void deleteTemplateAttachment(MailTemplateImpl template, IAttachment<?, ?> attachment);

    void deleteAllTemplateAttachments(MailTemplateImpl template);

    void updateTemplateAttachment(MailTemplateImpl template, IAttachment<?, ?> attachment);

    List<IAttachment<?, ?>> getTemplateAttachments(MailTemplateImpl template);

    Optional<IAttachment<?, ?>> getTemplateAttachment(UUID id);

    void createUserTemplate(MailUser user, MailTemplateImpl template, int interval);

    void deleteUserTemplate(MailUser user, MailTemplateImpl template, int interval);

    boolean hasUserTemplate(MailUser user, MailTemplateImpl template, int interval);

    Optional<LocalDateTime> getUserTemplateTime(MailUser user, MailTemplateImpl template, int interval);

    List<Pair<MailTemplateImpl, Integer>> getUserTemplates(MailUser user, int page);

    List<MailUser> getUserTemplatesByTemplate(MailTemplateImpl template, int interval, int page);

    void deleteAllUserNotification(MailUser user);

    List<MailImpl> getAllUserNotification(MailUser user);

    Map<String, Boolean> getUserNotificationPreferences(UUID userId);

    void setUserNotificationPreference(UUID userId, String channelId, boolean enabled);

    boolean clearUserNotificationPreference(UUID userId, String channelId);

    boolean transitionCodStatus(
            UUID mailId,
            CodStatus expectedStatus,
            CodStatus newStatus,
            @Nullable LocalDateTime paidAt,
            @Nullable LocalDateTime requireNotExpiredAt);

    void resetMailAttachmentsReceiveTime(UUID mailId, LocalDateTime receiveTime);

    List<MailImpl> getExpiredPendingCodMails(LocalDateTime now);

    Map<UUID, MailMetadata> getMailMetadataBatch(Collection<UUID> mailIds);

    void setMailMetadata(UUID mailId, Key key, String value);

    boolean removeMailMetadata(UUID mailId, Key key);

    void replaceMailMetadata(UUID mailId, MailMetadata metadata);

    MailMetadata getTemplateMetadata(UUID templateId);

    List<MailImpl> queryMailsByMetadata(List<MetadataFilter> filters, MailSort sort, int page, int pageSize);

    long countMailsByMetadata(List<MetadataFilter> filters);

    List<String> getAllTemplateSubjects();

    Optional<MailTemplateImpl> getMailTemplateBySubject(String subject, boolean ignoreCase);

    boolean existsMailTemplateBySubject(String subject);

    List<MailTemplateImpl> getActiveAutoSendTemplates(LocalDateTime now);

    void createTemplateAnnouncement(TemplateAnnouncementImpl announcement);

    Optional<TemplateAnnouncementImpl> getTemplateAnnouncement(UUID announcementId);

    List<TemplateAnnouncementImpl> getTemplateAnnouncements(int page, int pageSize);

    long countTemplateAnnouncements();

    List<TemplateAnnouncementImpl> getTemplateAnnouncementsByTemplate(UUID templateId, int page, int pageSize);

    long countTemplateAnnouncementsByTemplate(UUID templateId);

    List<TemplateAnnouncementImpl> getActiveTemplateAnnouncements(LocalDateTime now);

    long countActiveTemplateAnnouncementsByTemplate(UUID templateId, LocalDateTime now);

    boolean cancelTemplateAnnouncement(UUID announcementId, LocalDateTime cancelledAt);

    boolean tryDeliverAnnouncementMail(MailUser user, TemplateAnnouncementImpl announcement, MailImpl mail);

    Set<UUID> getDeliveredAnnouncementIds(UUID userId, Collection<UUID> announcementIds);

    record UserTemplateKey(UUID userId, UUID templateId, int interval) {
    }

    record LoginNotificationSummary(int unreadMails, long unclaimedAttachments, long pendingCodMails) {
    }

    record PlayerMailStats(
            int totalMails,
            int unreadMails,
            long unclaimedAttachments,
            int pendingCodMails,
            @Nullable String latestSubject,
            @Nullable String latestSenderName) {

        public static final PlayerMailStats EMPTY = new PlayerMailStats(0, 0, 0L, 0, null, null);

        public int readMails() {
            return Math.max(0, totalMails - unreadMails);
        }
    }

    Map<UserTemplateKey, LocalDateTime> getUserTemplateTimesBatch(Collection<UUID> userIds,
            Collection<UUID> templateIds);

    LoginNotificationSummary getLoginNotificationSummary(MailUser user);

    PlayerMailStats getPlayerMailStats(UUID userId);

    Map<UUID, Integer> consumeUnreadNotificationCounts(Collection<UUID> userIds);

    boolean tryDeliverAutoSendMail(MailUser user, MailTemplateImpl template, int interval, MailImpl mail);

    void updateMailContent(UUID mailId, String subject, String content);

    boolean resetMailAttachment(UUID mailId, UUID attachmentId, boolean received, LocalDateTime receiveTime,
            @Nullable Duration expireDuration);

    int resetAllMailAttachments(UUID mailId, LocalDateTime receiveTime);

    boolean deleteMailAttachmentById(UUID mailId, UUID attachmentId);
}
