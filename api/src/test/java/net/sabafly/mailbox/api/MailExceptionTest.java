package net.sabafly.mailbox.api;

import net.sabafly.mailbox.api.exception.MailException;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class MailExceptionTest {

    @Test
    void factoryCreatesDistinctInstancesWithErrorCodes() {
        UUID id = UUID.randomUUID();
        MailException first = MailException.mailNotFound(id);
        MailException second = MailException.mailNotFound(id);

        assertNotSame(first, second);
        assertEquals(MailException.ErrorCode.MAIL_NOT_FOUND, first.errorCode());
        assertTrue(first.getMessage().contains(id.toString()));

        assertEquals(MailException.ErrorCode.USER_NOT_FOUND, MailException.userNotFound("alice").errorCode());
        assertEquals(MailException.ErrorCode.ATTACHMENT_UNCLAIMABLE,
                MailException.attachmentUnclaimable("expired").errorCode());
        assertEquals(MailException.ErrorCode.CANCELLED, MailException.cancelled("cancelled").errorCode());
    }
}
