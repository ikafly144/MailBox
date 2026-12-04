package net.sabafly.mailBox.schedule;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.util.TriState;
import net.sabafly.mailBox.MailBox;
import net.sabafly.mailBox.mail.MailImpl;
import net.sabafly.mailBox.mail.MailTemplateImpl;
import net.sabafly.mailBox.mail.PlayerMailUser;
import net.sabafly.mailBox.service.MailServiceImpl;
import net.sabafly.mailBox.utils.PlaceholderUtils;
import net.sabafly.mailBox.utils.ThreadUtils;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.model.Mail;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.SortedSet;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static net.sabafly.mailBox.MailBox.database;
import static net.sabafly.mailBox.MailBox.messages;

@NullMarked
public class ScheduleManager {

    private final MailBox plugin;
    private final MailServiceImpl mailService;
    private @Nullable ScheduledTask task;
    private @Nullable ScheduledTask codExpireTask;
    private final AtomicBoolean processingExpiredCod = new AtomicBoolean(false);

    public ScheduleManager(MailBox plugin, MailServiceImpl mailService) {
        this.plugin = plugin;
        this.mailService = mailService;
    }

    public void start() {
        task = Bukkit.getAsyncScheduler().runAtFixedRate(plugin, _ -> {
            List<MailTemplateImpl> templates = database().getAllMailTemplates().stream()
                    .filter(MailTemplateImpl::autoSend)
                    .filter(mailTemplate -> mailTemplate.startTime() != null
                            && mailTemplate.startTime().isBefore(LocalDateTime.now()))
                    .filter(mailTemplate -> mailTemplate.endTime() == null
                            || mailTemplate.endTime().isAfter(LocalDateTime.now()))
                    .toList();
            Bukkit.getOnlinePlayers().forEach(player -> {
                if (!(database().getUser(player.getUniqueId()) instanceof PlayerMailUser playerMailUser)) {
                    return;
                }
                ThreadUtils.runSync(player, () -> {
                    for (MailTemplateImpl template : templates) {
                        if (!Optional.ofNullable(template.permission())
                                .map(permission -> player.permissionValue(permission) == TriState.TRUE).orElse(true)) {
                            continue;
                        }
                        if (template.codPrice() > 0.0) {
                            boolean invalidCodTemplate = template.attachmentsInternal().isEmpty()
                                    || template.attachmentsInternal().stream()
                                            .anyMatch(a -> a.getType() == AttachmentType.VAULT_VALUE)
                                    || !MailBox.config().cod.enabled
                                    || !MailBox.isVaultEnabled();
                            if (invalidCodTemplate) {
                                continue;
                            }
                        }
                        long intervalCount = template.intervalCount();
                        Bukkit.getAsyncScheduler().runNow(plugin, _ -> {
                            if (database().hasUserTemplate(playerMailUser, template, (int) intervalCount)) {
                                Optional<LocalDateTime> time = database().getUserTemplateTime(playerMailUser, template,
                                        (int) intervalCount);
                                if (template.interval() == null
                                        || time.map(t -> Optional.ofNullable(template.interval())
                                                .map(Duration.between(t, LocalDateTime.now())::compareTo)
                                                .map(i -> i < 0).orElse(false)).orElse(false)) {
                                    return;
                                }
                                database().deleteUserTemplate(playerMailUser, template, (int) intervalCount);
                            }
                            MailImpl mail = template.createAutoSendMail(playerMailUser, intervalCount);
                            database().createMail(mail);
                            database().createUserTemplate(playerMailUser, template, (int) intervalCount);
                        });
                    }
                    Bukkit.getAsyncScheduler().runNow(plugin, _ -> checkNotify(player, playerMailUser, false));
                });
            });
        }, 0, 1, TimeUnit.SECONDS);

        codExpireTask = Bukkit.getAsyncScheduler().runAtFixedRate(plugin, _ -> {
            if (!processingExpiredCod.compareAndSet(false, true)) {
                return;
            }
            try {
                mailService.processExpiredCodMails();
            } catch (Exception e) {
                MailBox.logger().error("Failed to process expired COD mails", e);
            } finally {
                processingExpiredCod.set(false);
            }
        }, 5, 10, TimeUnit.SECONDS);
    }

    public static void checkNotify(Player player, PlayerMailUser user, boolean login) {
        boolean notified = false;
        try {
            if (login) {
                SortedSet<MailImpl> mails = database().getAllMails(user, TriState.FALSE);
                SortedSet<MailImpl> allMails = database().getAllMails(user, TriState.NOT_SET);
                long unreceivedAttachments = allMails
                        .stream()
                        .filter(Mail::canClaimAttachments)
                        .mapToLong(mail -> mail.attachmentsInternal().stream()
                                .filter(attachment -> !(attachment.isExpired() || attachment.opened()))
                                .count())
                        .sum();
                long pendingCod = allMails.stream()
                        .filter(Mail::isCodPending)
                        .count();
                if (!mails.isEmpty()) {
                    ThreadUtils.runSync(player, () -> {
                        player.sendMessage(PlaceholderUtils.deserialize(player, messages().unreadMail, TagResolver
                                .builder().tag("count", Tag.inserting(Component.text(mails.size()))).build()));
                        player.playSound(Sound.sound().type(org.bukkit.Sound.UI_BUTTON_CLICK).pitch(2).build());
                    });
                    notified = true;
                }
                if (unreceivedAttachments > 0) {
                    ThreadUtils.runSync(player, () -> {
                        player.sendMessage(PlaceholderUtils.deserialize(player, messages().unreceivedAttachment,
                                TagResolver.builder().tag("count", Tag.inserting(Component.text(unreceivedAttachments)))
                                        .build()));
                        player.playSound(Sound.sound().type(org.bukkit.Sound.UI_BUTTON_CLICK).pitch(2).build());
                    });
                    notified = true;
                }
                if (pendingCod > 0) {
                    ThreadUtils.runSync(player, () -> {
                        player.sendMessage(PlaceholderUtils.deserialize(player, messages().pendingCodMail,
                                TagResolver.builder().tag("count", Tag.inserting(Component.text(pendingCod))).build()));
                        player.playSound(Sound.sound().type(org.bukkit.Sound.UI_BUTTON_CLICK).pitch(2).build());
                    });
                    notified = true;
                }
            }
            List<MailImpl> notifications = database().getAllUserNotification(user);
            database().deleteAllUserNotification(user);
            if (notifications.isEmpty())
                return;
            int size = notifications.size();
            size -= (int) notifications.stream()
                    .filter(MailImpl::read)
                    .count();
            if (size > 0) {
                final int finalSize = size;
                ThreadUtils.runSync(player, () -> {
                    player.sendMessage(PlaceholderUtils.deserialize(player, messages().newMail,
                            TagResolver.builder().tag("count", Tag.inserting(Component.text(finalSize))).build()));
                    player.playSound(Sound.sound().type(org.bukkit.Sound.UI_TOAST_IN).build());
                });
                notified = true;
            }
        } finally {
            if (notified) {
                ThreadUtils.runSync(player,
                        () -> player.sendMessage(PlaceholderUtils.deserialize(player, messages().howToOpenMail,
                                TagResolver.builder().tag("command", Tag.inserting(Component.text("/mail"))).build())));
            }
        }
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        if (codExpireTask != null) {
            codExpireTask.cancel();
            codExpireTask = null;
        }
    }
}
