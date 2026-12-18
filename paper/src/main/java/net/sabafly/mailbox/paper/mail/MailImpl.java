package net.sabafly.mailbox.paper.mail;

import net.sabafly.mailbox.paper.utils.PlaceholderUtils;
import net.sabafly.mailbox.api.attachment.MailAttachment;
import net.sabafly.mailbox.api.model.CodStatus;
import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailMetadata;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.ApiStatus;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText;

@NullMarked
public class MailImpl implements Comparable<MailImpl>, Mail {

    private final UUID id;
    private final MailUser sender;
    private final MailUser receiver;
    private final String subject;
    private final String content;
    private final List<IAttachment<?, ?>> attachments;
    private boolean read;
    private final LocalDateTime sentTime;
    private final double codPrice;
    private CodStatus codStatus;
    private final @Nullable LocalDateTime codExpiresAt;
    private @Nullable LocalDateTime codPaidAt;
    private MailMetadata metadata;

    public static String escapeMiniMessage(String plain) {
        return miniMessage().serialize(plainText().deserialize(plain));
    }

    public static MailImpl createFromUserNow(
            MailUser sender,
            MailUser receiver,
            String subject,
            String plainContent,
            List<IAttachment<?, ?>> attachments) {
        return new MailImpl(
                UUID.randomUUID(),
                sender,
                receiver,
                subject,
                escapeMiniMessage(plainContent),
                attachments,
                false,
                LocalDateTime.now());
    }

    public static MailImpl createFromTemplateNow(
            MailUser sender,
            MailUser receiver,
            String subject,
            String content,
            List<IAttachment<?, ?>> attachments) {
        return createFromTemplateNow(sender, receiver, subject, content, attachments, 0.0, CodStatus.NONE, null,
                MailMetadata.empty());
    }

    public static MailImpl createFromTemplateNow(
            MailUser sender,
            MailUser receiver,
            String subject,
            String content,
            List<IAttachment<?, ?>> attachments,
            double codPrice,
            CodStatus codStatus,
            @Nullable LocalDateTime codExpiresAt) {
        return createFromTemplateNow(sender, receiver, subject, content, attachments, codPrice, codStatus, codExpiresAt,
                MailMetadata.empty());
    }

    public static MailImpl createFromTemplateNow(
            MailUser sender,
            MailUser receiver,
            String subject,
            String content,
            List<IAttachment<?, ?>> attachments,
            double codPrice,
            CodStatus codStatus,
            @Nullable LocalDateTime codExpiresAt,
            MailMetadata metadata) {
        return new MailImpl(
                UUID.randomUUID(),
                sender,
                receiver,
                applyPlaceholder(receiver, subject),
                applyPlaceholder(receiver, content),
                attachments,
                false,
                LocalDateTime.now(),
                codPrice,
                codStatus,
                codExpiresAt,
                null,
                metadata);
    }

    private static String applyPlaceholder(MailUser user, String text) {
        if (user instanceof PlayerMailUser playerMailUser) {
            return PlaceholderUtils.setPlaceholder(playerMailUser.player(), text);
        }
        if (user instanceof PlayerUser playerUser && Bukkit.getServer() != null) {
            return PlaceholderUtils.setPlaceholder(Bukkit.getOfflinePlayer(playerUser.id()), text);
        }
        return text;
    }

    public MailImpl(
            UUID id,
            MailUser sender,
            MailUser receiver,
            String subject,
            String content,
            List<IAttachment<?, ?>> attachments,
            boolean read,
            LocalDateTime sentTime) {
        this(id, sender, receiver, subject, content, attachments, read, sentTime, 0.0, CodStatus.NONE, null, null,
                MailMetadata.empty());
    }

    public MailImpl(
            UUID id,
            MailUser sender,
            MailUser receiver,
            String subject,
            String content,
            List<IAttachment<?, ?>> attachments,
            boolean read,
            LocalDateTime sentTime,
            double codPrice,
            CodStatus codStatus,
            @Nullable LocalDateTime codExpiresAt,
            @Nullable LocalDateTime codPaidAt) {
        this(id, sender, receiver, subject, content, attachments, read, sentTime, codPrice, codStatus, codExpiresAt,
                codPaidAt, MailMetadata.empty());
    }

    public MailImpl(
            UUID id,
            MailUser sender,
            MailUser receiver,
            String subject,
            String content,
            List<IAttachment<?, ?>> attachments,
            boolean read,
            LocalDateTime sentTime,
            double codPrice,
            CodStatus codStatus,
            @Nullable LocalDateTime codExpiresAt,
            @Nullable LocalDateTime codPaidAt,
            MailMetadata metadata) {
        this.id = Objects.requireNonNull(id, "id");
        this.sender = Objects.requireNonNull(sender, "sender");
        this.receiver = Objects.requireNonNull(receiver, "receiver");
        this.subject = Objects.requireNonNull(subject, "subject");
        this.content = Objects.requireNonNull(content, "content");
        this.attachments = new ArrayList<>(Objects.requireNonNull(attachments, "attachments"));
        this.attachments.forEach(attachment -> attachment.setReceivedTime(sentTime));
        this.read = read;
        this.sentTime = Objects.requireNonNull(sentTime, "sentTime");
        this.codPrice = codPrice;
        this.codStatus = Objects.requireNonNull(codStatus, "codStatus");
        this.codExpiresAt = codExpiresAt;
        this.codPaidAt = codPaidAt;
        this.metadata = Objects.requireNonNull(metadata, "metadata");
    }

    @Override
    public int compareTo(MailImpl o) {
        int result = sentTime.compareTo(o.sentTime);
        if (result == 0) {
            result = subject.compareTo(o.subject);
        }
        if (result == 0) {
            result = content.length() - o.content.length();
        }
        if (result == 0) {
            result = id.compareTo(o.id);
        }
        return result;
    }

    @Override
    public UUID id() {
        return id;
    }

    @Override
    public MailUser sender() {
        return sender;
    }

    @Override
    public MailUser receiver() {
        return receiver;
    }

    @Override
    public String subject() {
        return subject;
    }

    @Override
    public String content() {
        return content;
    }

    @Override
    public Instant sentAt() {
        return sentTime.atZone(ZoneId.systemDefault()).toInstant();
    }

    public LocalDateTime sentTime() {
        return sentTime;
    }

    @Override
    public boolean read() {
        return read;
    }

    public void setRead(boolean read) {
        this.read = read;
    }

    public MailImpl withRead(boolean newRead) {
        return new MailImpl(id, sender, receiver, subject, content, attachments, newRead, sentTime, codPrice, codStatus,
                codExpiresAt, codPaidAt, metadata);
    }

    public MailImpl withSubjectAndContent(String newSubject, String newContent) {
        return new MailImpl(id, sender, receiver, newSubject, newContent, attachments, read, sentTime, codPrice,
                codStatus, codExpiresAt, codPaidAt, metadata);
    }

    @Override
    public MailMetadata metadata() {
        return metadata;
    }

    public void setMetadata(MailMetadata metadata) {
        this.metadata = Objects.requireNonNull(metadata, "metadata");
    }

    @Override
    public double codPrice() {
        return codPrice;
    }

    @Override
    public CodStatus codStatus() {
        return codStatus;
    }

    public void setCodStatus(CodStatus codStatus) {
        this.codStatus = Objects.requireNonNull(codStatus, "codStatus");
    }

    @Override
    public @Nullable Instant codExpiresAt() {
        return codExpiresAt == null ? null : codExpiresAt.atZone(ZoneId.systemDefault()).toInstant();
    }

    public @Nullable LocalDateTime codExpiresTime() {
        return codExpiresAt;
    }

    @Override
    public @Nullable Instant codPaidAt() {
        return codPaidAt == null ? null : codPaidAt.atZone(ZoneId.systemDefault()).toInstant();
    }

    public @Nullable LocalDateTime codPaidTime() {
        return codPaidAt;
    }

    public void setCodPaidTime(@Nullable LocalDateTime codPaidAt) {
        this.codPaidAt = codPaidAt;
    }

    @Override
    public List<MailAttachment<?>> attachments() {
        return List.copyOf(attachments);
    }

    @ApiStatus.Internal
    public List<IAttachment<?, ?>> attachmentsInternal() {
        return attachments;
    }

    public void setAttachments(List<IAttachment<?, ?>> mailAttachments) {
        attachments.clear();
        attachments.addAll(mailAttachments);
    }

    @ApiStatus.Internal
    public @Nullable String senderIdString() {
        return sender.id().toString();
    }
}
