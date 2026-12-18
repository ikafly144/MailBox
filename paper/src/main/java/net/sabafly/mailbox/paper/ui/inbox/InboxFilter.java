package net.sabafly.mailbox.paper.ui.inbox;

import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.api.query.AttachmentFilter;
import net.sabafly.mailbox.api.query.CodFilter;
import net.sabafly.mailbox.api.query.ReadFilter;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Locale;

@NullMarked
public enum InboxFilter {
    ALL(ReadFilter.ALL, AttachmentFilter.ALL, CodFilter.ALL),
    UNREAD(ReadFilter.UNREAD, AttachmentFilter.ALL, CodFilter.ALL),
    READ(ReadFilter.READ, AttachmentFilter.ALL, CodFilter.ALL),
    UNCLAIMED_ATTACHMENTS(ReadFilter.ALL, AttachmentFilter.HAS_UNCLAIMED, CodFilter.ALL),
    COD_PENDING(ReadFilter.ALL, AttachmentFilter.ALL, CodFilter.PENDING);

    private final ReadFilter readFilter;
    private final AttachmentFilter attachmentFilter;
    private final CodFilter codFilter;

    InboxFilter(ReadFilter readFilter, AttachmentFilter attachmentFilter, CodFilter codFilter) {
        this.readFilter = readFilter;
        this.attachmentFilter = attachmentFilter;
        this.codFilter = codFilter;
    }

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public ReadFilter readFilter() {
        return readFilter;
    }

    public AttachmentFilter attachmentFilter() {
        return attachmentFilter;
    }

    public CodFilter codFilter() {
        return codFilter;
    }

    public String label(Messages messages) {
        return switch (this) {
            case ALL -> messages.inboxFilterAll;
            case UNREAD -> messages.inboxFilterUnread;
            case READ -> messages.inboxFilterRead;
            case UNCLAIMED_ATTACHMENTS -> messages.inboxFilterUnclaimed;
            case COD_PENDING -> messages.inboxFilterCodPending;
        };
    }

    public static InboxFilter fromId(@Nullable String id) {
        if (id == null || id.isBlank()) {
            return ALL;
        }
        for (InboxFilter value : values()) {
            if (value.id().equalsIgnoreCase(id)) {
                return value;
            }
        }
        return ALL;
    }
}
