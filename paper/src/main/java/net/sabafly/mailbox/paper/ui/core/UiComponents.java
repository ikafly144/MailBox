package net.sabafly.mailbox.paper.ui.core;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.paper.mail.IAttachment;
import net.sabafly.mailbox.common.utils.DateUtils;
import net.sabafly.mailbox.paper.utils.EconomyUtils;
import net.sabafly.mailbox.paper.mail.attachments.UnknownAttachment;
import net.sabafly.mailbox.api.attachment.MailAttachment;
import net.sabafly.mailbox.api.model.CodStatus;
import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.query.MailSort;
import org.apache.commons.lang3.time.DurationFormatUtils;
import org.bukkit.Bukkit;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.inventory.meta.SkullMeta;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.net.MalformedURLException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;
import static net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText;

@SuppressWarnings("UnstableApiUsage")
@NullMarked
public final class UiComponents {

    private UiComponents() {
    }

    public static ItemStack senderHead(MailUser sender) {
        ItemStack head = ItemType.PLAYER_HEAD.createItemStack();
        head.editMeta(SkullMeta.class, meta -> {
            try {
                var profile = Bukkit.createProfile(sender.id(), sender.name());
                var texture = profile.getTextures();
                URI skinUri = sender.skinUrl();
                if (skinUri != null) {
                    texture.setSkin(skinUri.toURL());
                    profile.setTextures(texture);
                }
                meta.setPlayerProfile(profile);
            } catch (IllegalArgumentException | MalformedURLException ignored) {
            }
        });
        head.editMeta(meta -> meta.customName(Component.text()
                .style(b -> b
                        .decoration(TextDecoration.ITALIC, false)
                        .color(NamedTextColor.YELLOW))
                .append(Component.text(sender.name()))
                .build()));
        return head;
    }

    public static String truncate(String text, int maxChars) {
        if (text.length() <= maxChars) {
            return text;
        }
        return text.substring(0, Math.max(1, maxChars - 3)) + "...";
    }

    public static Component mailButtonLabel(Mail mail, int maxSubjectChars, Messages messages) {
        Component prefix = mail.read()
                ? Component.text("○ ", NamedTextColor.GRAY)
                : Component.text("● ", NamedTextColor.GREEN);
        Component subject = mail.subject().isBlank()
                ? miniMessage().deserialize(messages.emptySubject)
                : Component.text(
                        truncate(mail.subject(), maxSubjectChars),
                        mail.read() ? NamedTextColor.WHITE : NamedTextColor.YELLOW);
        if (mail.isCodPending()) {
            String formattedPrice = EconomyUtils.formatSafe(mail.codPrice());
            Component badge = miniMessage().deserialize(messages.codBadgePending,
                    Placeholder.unparsed("price", formattedPrice));
            return prefix.append(subject).appendSpace().append(badge.colorIfAbsent(NamedTextColor.GOLD));
        }
        if (mail.codStatus() == CodStatus.REJECTED) {
            Component badge = miniMessage().deserialize(messages.codBadgeRejected);
            return prefix.append(subject).appendSpace().append(badge.colorIfAbsent(NamedTextColor.GRAY));
        }
        if (mail.codStatus() == CodStatus.EXPIRED) {
            Component badge = miniMessage().deserialize(messages.codBadgeExpired);
            return prefix.append(subject).appendSpace().append(badge.colorIfAbsent(NamedTextColor.GRAY));
        }
        long unclaimed = mail.unclaimedAttachmentCount();
        if (unclaimed > 0) {
            return prefix.append(subject)
                    .append(Component.text(" [" + unclaimed + "]", NamedTextColor.AQUA));
        }
        return prefix.append(subject);
    }

    public static Component mailTooltip(Mail mail, Messages messages) {
        LocalDateTime sent = LocalDateTime.ofInstant(mail.sentAt(), ZoneId.systemDefault());
        String formattedTime = DateUtils.format(sent);
        String bodyPlain = plainText().serialize(miniMessage().deserialize(mail.content())).replace('\n', ' ').trim();
        String bodyPreview = truncate(bodyPlain, 80);

        List<Component> lines = new ArrayList<>();
        lines.add(mail.subject().isBlank()
                ? miniMessage().deserialize(messages.emptySubject)
                : Component.text(mail.subject(), NamedTextColor.GOLD));
        lines.add(miniMessage().deserialize(
                messages.mailMenuMailLore
                        .replace("{sender}", mail.sender().name())
                        .replace("{time}", formattedTime)
                        .replace("{attachments}",
                                mail.attachments().size() + " (" + messages.unreceived + " "
                                        + mail.unclaimedAttachmentCount() + ")")
                        .replace("{read}", mail.read() ? messages.read : messages.unread)));
        if (mail.isCod()) {
            String datePattern = MailBoxPaper.tryConfig()
                    .map(c -> c.mail.dateFormat)
                    .orElse(Config.MailConfig.DEFAULT_DATE_FORMAT);
            lines.add(miniMessage().deserialize(
                    messages.codTooltipLine,
                    Placeholder.unparsed("price", EconomyUtils.formatSafe(mail.codPrice())),
                    Placeholder.component("status", codStatusComponent(mail.codStatus(), messages)),
                    Placeholder.unparsed("expires", formatInstant(mail.codExpiresAt(), datePattern, messages))));
        }
        if (!bodyPreview.isEmpty()) {
            lines.add(Component.text(bodyPreview, NamedTextColor.GRAY));
        }
        return Component.join(net.kyori.adventure.text.JoinConfiguration.separator(Component.newline()), lines);
    }

    public static Component codStatusComponent(CodStatus status, Messages messages) {
        return switch (status) {
            case PENDING -> miniMessage().deserialize(messages.codStatusPending);
            case PAID -> miniMessage().deserialize(messages.codStatusPaid);
            case REJECTED -> miniMessage().deserialize(messages.codStatusRejected);
            case EXPIRED -> miniMessage().deserialize(messages.codStatusExpired);
            case NONE -> Component.empty();
        };
    }

    public static Component codBanner(Mail mail, Config config, Messages messages) {
        return miniMessage().deserialize(
                messages.codDetailBanner,
                Placeholder.unparsed("price", EconomyUtils.formatSafe(mail.codPrice())),
                Placeholder.component("status", codStatusComponent(mail.codStatus(), messages)),
                Placeholder.unparsed("expires", formatInstant(mail.codExpiresAt(), config.mail.dateFormat, messages)));
    }

    private static String formatInstant(@Nullable Instant instant, String dateFormat, Messages messages) {
        if (instant == null) {
            return plainText().serialize(miniMessage().deserialize(messages.expiresNever));
        }
        return LocalDateTime.ofInstant(instant, ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern(dateFormat));
    }

    public static Component attachmentDescription(MailAttachment<?> attachment, Config config, Messages messages) {
        return attachmentDescription(attachment, config, messages, CodStatus.NONE);
    }

    public static Component attachmentDescription(
            MailAttachment<?> attachment,
            Config config,
            Messages messages,
            CodStatus codStatus) {
        String status;
        if (codStatus == CodStatus.PENDING) {
            status = messages.codAttachmentLocked;
        } else if (codStatus == CodStatus.REJECTED || codStatus == CodStatus.EXPIRED) {
            status = messages.codAttachmentReturned;
        } else if (attachment instanceof UnknownAttachment) {
            status = messages.unsupportedAttachment.replace("<type>", attachment.type().asString());
        } else {
            status = attachment.claimed()
                    ? messages.received
                    : attachment.expired() ? messages.expired : messages.notReceived;
        }
        Instant expiresAt = attachment.expiresAt();
        String expiresStr = expiresAt != null
                ? LocalDateTime.ofInstant(expiresAt, ZoneId.systemDefault())
                        .format(DateTimeFormatter.ofPattern(config.mail.dateFormat))
                : messages.expiresNever;

        Component details = miniMessage().deserialize(
                messages.attachmentLore
                        .replace("{received}", status)
                        .replace("{expires}", expiresStr));
        return attachment.displayName().append(Component.newline()).append(details);
    }

    public static List<Component> draftAttachmentLore(IAttachment<?, ?> attachment, boolean isTemplate,
            Messages messages) {
        String expirationStr = Optional.ofNullable(attachment.expireDuration())
                .map(Duration::toMillis)
                .map(ms -> DurationFormatUtils.formatDuration(ms, "HH:mm:ss"))
                .orElse(messages.expiresNever);
        List<Component> lore = new ArrayList<>();
        lore.add(miniMessage().deserialize(
                messages.expirationValue,
                Placeholder.parsed("expiration", expirationStr)));
        if (isTemplate) {
            lore.add(miniMessage()
                    .deserialize(messages.leftClickTo.replace("{action}", messages.clickActionSetExpiration)));
        }
        lore.add(miniMessage().deserialize(messages.rightClickTo.replace("{action}", messages.clickActionDelete)));
        return lore;
    }

    public static Component copyableText(String raw, TextColor color, Component tooltip) {
        return Component.text(raw, color, TextDecoration.UNDERLINED)
                .clickEvent(ClickEvent.copyToClipboard(raw))
                .hoverEvent(HoverEvent.showText(tooltip));
    }

    public static Component copyBadge(String raw, Component label, Component tooltip) {
        return Component.text("[", NamedTextColor.GRAY)
                .append(label.colorIfAbsent(NamedTextColor.GRAY))
                .append(Component.text("]", NamedTextColor.GRAY))
                .clickEvent(ClickEvent.copyToClipboard(raw))
                .hoverEvent(HoverEvent.showText(tooltip));
    }

    public static Component copyableId(UUID id, Messages messages) {
        return copyableText(id.toString(), NamedTextColor.WHITE, miniMessage().deserialize(messages.clickToCopyId));
    }

    public static Component sortLabel(MailSort sort, Messages messages) {
        return switch (sort) {
            case NEWEST_FIRST -> miniMessage().deserialize(messages.inboxSortNewest);
            case OLDEST_FIRST -> miniMessage().deserialize(messages.inboxSortOldest);
            case UNREAD_FIRST -> miniMessage().deserialize(messages.inboxSortUnread);
        };
    }

    public static List<Component> splitMultilineMiniMessage(String raw) {
        return Stream.of(raw.split("\n"))
                .filter(line -> !line.isBlank())
                .map(miniMessage()::deserialize)
                .toList();
    }
}
