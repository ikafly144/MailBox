package net.sabafly.mailbox.paper.schedule;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.sabafly.mailbox.common.schedule.PlatformScheduler;
import net.sabafly.mailbox.common.schedule.ScheduledHandle;
import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Paper/Folia implementation of {@link PlatformScheduler}.
 */
@NullMarked
public final class PaperPlatformScheduler implements PlatformScheduler {

    private final MailBoxPaper plugin;

    public PaperPlatformScheduler(MailBoxPaper plugin) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
    }

    @Override
    public ScheduledHandle scheduleAtFixedRate(Runnable task, long initialDelay, long period, TimeUnit unit) {
        ScheduledTask scheduled = Bukkit.getAsyncScheduler()
                .runAtFixedRate(plugin, _ -> task.run(), initialDelay, period, unit);
        return scheduled::cancel;
    }

    @Override
    public void runAsyncNow(Runnable task) {
        Bukkit.getAsyncScheduler().runNow(plugin, _ -> task.run());
    }

    @Override
    public void runForPlayerSync(UUID playerId, Runnable task) {
        Player player = Bukkit.getPlayer(playerId);
        if (player != null) {
            ThreadUtils.runSync(player, task);
        }
    }
}
