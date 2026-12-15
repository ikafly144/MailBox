package net.sabafly.mailbox.api;

import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.MailMetadata;
import net.sabafly.mailbox.api.model.MailMetadataKeys;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.SystemUser;
import net.sabafly.mailbox.api.model.TemplateAnnouncement;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TemplateAnnouncementApiTest {

    @Test
    void announcementMetadataKeyIsReservedAndExceptionFactorySetsErrorCode() {
        assertTrue(MailMetadataKeys.isReserved(MailMetadataKeys.ANNOUNCEMENT_ID));
        assertEquals("template_announce", MailMetadataKeys.SOURCE_TEMPLATE_ANNOUNCE);
        assertThrows(IllegalArgumentException.class,
                () -> MailMetadataKeys.requireNotReserved(MailMetadataKeys.ANNOUNCEMENT_ID));

        UUID id = UUID.randomUUID();
        MailException ex = MailException.announcementNotFound(id);
        assertEquals(MailException.ErrorCode.ANNOUNCEMENT_NOT_FOUND, ex.errorCode());
        assertTrue(ex.getMessage().contains(id.toString()));
    }

    @Test
    void isActiveAndIsCancelledReflectEndAtAndCancelledAt() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 15, 12, 0);
        TemplateAnnouncement active = stubAnnouncement(now.minusHours(1), now.plusHours(1), null);
        TemplateAnnouncement expired = stubAnnouncement(now.minusHours(2), now.minusMinutes(1), null);
        TemplateAnnouncement oneShot = stubAnnouncement(now.minusMinutes(5), null, null);
        TemplateAnnouncement cancelled = stubAnnouncement(now.minusHours(1), now.plusHours(1), now.minusMinutes(10));

        assertTrue(active.isActive(now));
        assertFalse(active.isCancelled());

        assertFalse(expired.isActive(now));
        assertFalse(expired.isCancelled());

        assertFalse(oneShot.isActive(now));
        assertFalse(oneShot.isCancelled());

        assertFalse(cancelled.isActive(now));
        assertTrue(cancelled.isCancelled());
    }

    private static TemplateAnnouncement stubAnnouncement(
            LocalDateTime announcedAt,
            @Nullable LocalDateTime endAt,
            @Nullable LocalDateTime cancelledAt) {
        MailUser sender = Mockito.mock(SystemUser.class);
        return new TemplateAnnouncement() {
            @Override
            public UUID id() {
                return UUID.randomUUID();
            }

            @Override
            public @Nullable UUID templateId() {
                return UUID.randomUUID();
            }

            @Override
            public MailUser sender() {
                return sender;
            }

            @Override
            public String subject() {
                return "Announcement";
            }

            @Override
            public String content() {
                return "Body";
            }

            @Override
            public List<Attachment<?>> attachments() {
                return List.of();
            }

            @Override
            public double codPrice() {
                return 0.0;
            }

            @Override
            public MailMetadata metadata() {
                return MailMetadata.empty();
            }

            @Override
            public LocalDateTime announcedAt() {
                return announcedAt;
            }

            @Override
            public @Nullable LocalDateTime endAt() {
                return endAt;
            }

            @Override
            public @Nullable LocalDateTime cancelledAt() {
                return cancelledAt;
            }

            @Override
            public long deliveredCount() {
                return 0;
            }
        };
    }
}
