package net.sabafly.mailbox.common.storage;

import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.storage.StoredAttachment;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import org.jspecify.annotations.NullMarked;

/**
 * Platform-supplied codec that bridges {@link CommonAttachment} instances with
 * serialized {@link StoredAttachment} records and public {@link Attachment} API objects.
 */
@NullMarked
public interface AttachmentCodec {

    StoredAttachment toStoredAttachment(CommonAttachment<?> attachment);

    CommonAttachment<?> fromStoredAttachment(StoredAttachment stored);

    CommonAttachment<?> fromApi(Attachment<?> attachment);

    default CommonAttachment<?> templateFromApi(Attachment<?> attachment) {
        return fromApi(attachment).createTemplateCopy();
    }
}
