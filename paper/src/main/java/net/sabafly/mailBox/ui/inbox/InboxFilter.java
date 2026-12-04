package net.sabafly.mailBox.ui.inbox;

import net.sabafly.mailBox.configuration.Messages;
import net.sabafly.mailbox.api.query.AttachmentFilter;
import net.sabafly.mailbox.api.query.ReadFilter;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Locale;

@NullMarked
public enum InboxFilter {
    ALL(ReadFilter.ALL, AttachmentFilter.ALL),
    UNREAD(ReadFilter.UNREAD, AttachmentFilter.ALL),
    READ(ReadFilter.READ, AttachmentFilter.ALL),
    UNCLAIMED_ATTACHMENTS(ReadFilter.ALL, AttachmentFilter.HAS_UNCLAIMED);

    private final ReadFilter readFilter;
    private final AttachmentFilter attachmentFilter;

    InboxFilter(ReadFilter readFilter, AttachmentFilter attachmentFilter) {
        this.readFilter = readFilter;
        this.attachmentFilter = attachmentFilter;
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

    public String label(Messages messages) {
        return switch (this) {
            case ALL -> messages.inboxFilterAll;
            case UNREAD -> messages.inboxFilterUnread;
            case READ -> messages.inboxFilterRead;
            case UNCLAIMED_ATTACHMENTS -> messages.inboxFilterUnclaimed;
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
