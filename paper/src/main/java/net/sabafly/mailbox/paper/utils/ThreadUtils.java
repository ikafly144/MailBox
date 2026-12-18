package net.sabafly.mailbox.paper.utils;

import net.sabafly.mailbox.paper.MailBoxPaper;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.Nullable;

public class ThreadUtils {

    private ThreadUtils() {
    }

    public static void runSync(@NotNull Runnable runnable) {
        Bukkit.getGlobalRegionScheduler().execute(MailBoxPaper.getInstance(), runnable);
    }

    public static void runSync(@NotNull Player player, @NotNull Runnable runnable) {
        runSync(player, runnable, null);
    }

    public static boolean runSync(@NotNull Player player, @NotNull Runnable runnable, @Nullable Runnable retired) {
        return player.getScheduler().run(MailBoxPaper.getInstance(), _ -> runnable.run(), retired) != null;
    }

}
