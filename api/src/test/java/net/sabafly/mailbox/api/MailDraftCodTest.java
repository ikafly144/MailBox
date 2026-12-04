package net.sabafly.mailbox.api;

import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.model.CodStatus;
import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailDraft;
import net.sabafly.mailbox.api.model.MailTemplateDraft;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.SystemUser;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

class MailDraftCodTest {

        @Test
        void mailDraftValidatesCodConstraints() {
                MailUser sender = Mockito.mock(SystemUser.class);
                MailUser receiver = Mockito.mock(SystemUser.class);

                Attachment<?> itemAttachment = Mockito.mock(Attachment.class);
                when(itemAttachment.type()).thenReturn(AttachmentType.ITEM);

                Attachment<?> vaultAttachment = Mockito.mock(Attachment.class);
                when(vaultAttachment.type()).thenReturn(AttachmentType.VAULT_VALUE);

                assertThrows(IllegalArgumentException.class, () -> MailDraft.builder()
                                .sender(sender)
                                .receiver(receiver)
                                .subject("COD")
                                .codPrice(-5.0)
                                .addAttachment(itemAttachment)
                                .build());

                assertThrows(IllegalArgumentException.class, () -> MailDraft.builder()
                                .sender(sender)
                                .receiver(receiver)
                                .subject("COD")
                                .codPrice(Double.NaN)
                                .addAttachment(itemAttachment)
                                .build());

                // COD mail requires at least one attachment
                assertThrows(IllegalArgumentException.class, () -> MailDraft.builder()
                                .sender(sender)
                                .receiver(receiver)
                                .subject("COD")
                                .codPrice(100.0)
                                .build());

                // COD mail cannot contain VAULT_VALUE attachment
                assertThrows(IllegalArgumentException.class, () -> MailDraft.builder()
                                .sender(sender)
                                .receiver(receiver)
                                .subject("COD")
                                .codPrice(100.0)
                                .addAttachment(vaultAttachment)
                                .build());

                // Non-positive COD expiration duration is rejected
                assertThrows(IllegalArgumentException.class, () -> MailDraft.builder()
                                .sender(sender)
                                .receiver(receiver)
                                .subject("COD")
                                .codPrice(100.0)
                                .addAttachment(itemAttachment)
                                .codExpireDuration(Duration.ZERO)
                                .build());

                MailDraft valid = MailDraft.builder()
                                .sender(sender)
                                .receiver(receiver)
                                .subject("COD Item")
                                .content("Please pay")
                                .addAttachment(itemAttachment)
                                .codPrice(250.5)
                                .codExpireDuration(Duration.ofDays(3))
                                .build();
                assertEquals(250.5, valid.codPrice());
                assertEquals(Duration.ofDays(3), valid.codExpireDuration());

                MailDraft legacy = new MailDraft(sender, receiver, "Normal", "Hi", List.of(), false);
                assertEquals(0.0, legacy.codPrice());
                assertNull(legacy.codExpireDuration());
        }

        @Test
        void mailTemplateDraftValidatesCodConstraints() {
                Attachment<?> itemAttachment = Mockito.mock(Attachment.class);
                when(itemAttachment.type()).thenReturn(AttachmentType.ITEM);

                Attachment<?> vaultAttachment = Mockito.mock(Attachment.class);
                when(vaultAttachment.type()).thenReturn(AttachmentType.VAULT_VALUE);

                assertThrows(IllegalArgumentException.class, () -> MailTemplateDraft.builder()
                                .subject("Bad")
                                .codPrice(-1.0)
                                .build());

                assertThrows(IllegalArgumentException.class, () -> MailTemplateDraft.builder()
                                .subject("BadVault")
                                .addAttachment(vaultAttachment)
                                .codPrice(50.0)
                                .build());

                MailTemplateDraft valid = MailTemplateDraft.builder()
                                .subject("GoodCOD")
                                .addAttachment(itemAttachment)
                                .codPrice(500.0)
                                .build();
                assertEquals(500.0, valid.codPrice());
        }

        @Test
        void mailDefaultCodMethodsRespectClaimability() {
                Mail pendingMail = new StubMail(CodStatus.PENDING, 100.0);
                assertTrue(pendingMail.isCod());
                assertTrue(pendingMail.isCodPending());
                assertFalse(pendingMail.canClaimAttachments());
                assertFalse(pendingMail.hasUnclaimedAttachments());
                assertEquals(0L, pendingMail.unclaimedAttachmentCount());

                Mail paidMail = new StubMail(CodStatus.PAID, 100.0);
                assertTrue(paidMail.isCod());
                assertFalse(paidMail.isCodPending());
                assertTrue(paidMail.canClaimAttachments());

                Mail rejectedMail = new StubMail(CodStatus.REJECTED, 100.0);
                assertFalse(rejectedMail.canClaimAttachments());
        }

        private record StubMail(CodStatus status, double price) implements Mail {
                @Override
                public UUID id() {
                        return UUID.randomUUID();
                }

                @Override
                public MailUser sender() {
                        return Mockito.mock(SystemUser.class);
                }

                @Override
                public MailUser receiver() {
                        return Mockito.mock(SystemUser.class);
                }

                @Override
                public String subject() {
                        return "Sub";
                }

                @Override
                public String content() {
                        return "Body";
                }

                @Override
                public Instant sentAt() {
                        return Instant.now();
                }

                @Override
                public boolean read() {
                        return false;
                }

                @Override
                public List<net.sabafly.mailbox.api.attachment.MailAttachment<?>> attachments() {
                        return List.of();
                }

                @Override
                public double codPrice() {
                        return price;
                }

                @Override
                public CodStatus codStatus() {
                        return status;
                }
        }
}
