package net.sabafly.mailbox.paper.mail.attachments;

import net.sabafly.mailbox.common.mail.attachments.CommonAttachmentFactory;
import org.jspecify.annotations.NullMarked;

@NullMarked
public class AttachmentFactoryImpl extends CommonAttachmentFactory {

    public AttachmentFactoryImpl() {
        super(ItemAttachment.Builder::of);
    }
}
