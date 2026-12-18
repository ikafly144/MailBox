package net.sabafly.mailbox.paper.ui.core;

import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.common.module.ModuleManagerImpl;
import net.sabafly.mailbox.common.service.MailServiceImpl;
import net.sabafly.mailbox.common.service.TemplateServiceImpl;
import net.sabafly.mailbox.common.service.UserServiceImpl;
import net.sabafly.mailbox.paper.ui.compose.ComposeDialogScreen;
import net.sabafly.mailbox.paper.ui.dialog.NoticeDialogScreen;
import net.sabafly.mailbox.paper.ui.inbox.InboxDialogScreen;
import net.sabafly.mailbox.paper.ui.inbox.NotificationSettingsDialogScreen;
import net.sabafly.mailbox.paper.ui.inventory.InventoryScreen;
import net.sabafly.mailbox.paper.ui.template.TemplateListDialogScreen;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.service.MailBoxUI;
import net.sabafly.mailbox.api.service.UserService;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;

@NullMarked
public final class UiManager implements Listener, MailBoxUI {

    private final Plugin plugin;
    private final UserService userService;
    private final MailServiceImpl mailService;
    private final TemplateServiceImpl templateService;
    private final @Nullable ModuleManagerImpl moduleManager;
    private final Map<UUID, ScreenNavigator> navigators = new ConcurrentHashMap<>();

    public UiManager(
            Plugin plugin,
            UserService userService,
            MailServiceImpl mailService,
            TemplateServiceImpl templateService) {
        this(plugin, userService, mailService, templateService, null);
    }

    public UiManager(
            Plugin plugin,
            UserService userService,
            MailServiceImpl mailService,
            TemplateServiceImpl templateService,
            @Nullable ModuleManagerImpl moduleManager) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.userService = Objects.requireNonNull(userService, "userService");
        this.mailService = Objects.requireNonNull(mailService, "mailService");
        this.templateService = Objects.requireNonNull(templateService, "templateService");
        this.moduleManager = moduleManager;
    }

    public void register() {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    public ScreenNavigator navigator(Player player) {
        return navigators.computeIfAbsent(player.getUniqueId(), _ -> new ScreenNavigator(player));
    }

    private long currentLifecycleGeneration(UUID userId) {
        if (userService instanceof UserServiceImpl impl) {
            return impl.currentLifecycleGeneration(userId);
        }
        return 0L;
    }

    @Override
    public void openInbox(UUID viewerId) {
        Objects.requireNonNull(viewerId, "viewerId");
        Player viewer = Bukkit.getServer() != null ? Bukkit.getPlayer(viewerId) : null;
        if (viewer == null) {
            return;
        }
        openInbox(viewer);
    }

    @Override
    public void openInbox(UUID viewerId, MailUser owner) {
        Objects.requireNonNull(viewerId, "viewerId");
        Objects.requireNonNull(owner, "owner");
        Player viewer = Bukkit.getServer() != null ? Bukkit.getPlayer(viewerId) : null;
        if (viewer == null) {
            return;
        }
        openInbox(viewer, owner);
    }

    @Override
    public void openCompose(UUID viewerId, @Nullable MailUser recipient) {
        Objects.requireNonNull(viewerId, "viewerId");
        Player viewer = Bukkit.getServer() != null ? Bukkit.getPlayer(viewerId) : null;
        if (viewer == null) {
            return;
        }
        openCompose(viewer, recipient);
    }

    public void openNotificationSettings(Player viewer) {
        Objects.requireNonNull(viewer, "viewer");
        ScreenNavigator nav = navigator(viewer);
        nav.openRoot(new NotificationSettingsDialogScreen(viewer, nav, MailBoxPaper.notificationService()));
    }

    public void openInbox(Player viewer) {
        var lookup = userService instanceof UserServiceImpl impl
                ? impl.findByIdWithGeneration(viewer.getUniqueId())
                : userService.findById(viewer.getUniqueId())
                        .thenApply(opt -> new UserServiceImpl.VersionedUser(opt, 0L));
        lookup
                .thenAccept(versioned -> {
                    var opt = versioned.user();
                    if (opt.isPresent()) {
                        MailUser owner = opt.get();
                        if (!owner.isActive()) {
                            ThreadUtils.runSync(viewer, () -> viewer.sendMessage(
                                    miniMessage().deserialize(MailBoxPaper.messages().userDisabled)));
                            return;
                        }
                        openInbox(viewer, owner, versioned.lifecycleGeneration());
                        return;
                    }
                    ThreadUtils.runSync(viewer, () -> openRegistrationFlow(viewer, () -> {
                        if (viewer.isOnline()) {
                            openInbox(viewer);
                        }
                    }));
                })
                .exceptionally(throwable -> {
                    MailBoxPaper.logger().error("Failed to open inbox for {}", viewer.getName(), throwable);
                    return null;
                });
    }

    public void openRegistration(Player viewer) {
        userService.findById(viewer.getUniqueId())
                .thenAccept(opt -> ThreadUtils.runSync(viewer, () -> {
                    if (opt.isPresent()) {
                        MailUser user = opt.get();
                        if (!user.isActive()) {
                            viewer.sendMessage(miniMessage().deserialize(MailBoxPaper.messages().userDisabled));
                        } else {
                            viewer.sendMessage(miniMessage().deserialize(MailBoxPaper.messages().userAlreadyRegistered));
                        }
                        return;
                    }
                    openRegistrationFlow(viewer, () -> {
                        if (viewer.isOnline() && viewer.hasPermission("mailbox.inbox")) {
                            openInbox(viewer);
                        }
                    });
                }))
                .exceptionally(throwable -> {
                    MailBoxPaper.logger().error("Failed to open registration for {}", viewer.getName(), throwable);
                    return null;
                });
    }

    private void openRegistrationFlow(Player viewer, Runnable onRegistered) {
        boolean handled = moduleManager != null
                && moduleManager.openPlayerRegistration(viewer.getUniqueId(), viewer.getName(), onRegistered);
        if (!handled) {
            viewer.sendMessage(miniMessage().deserialize(MailBoxPaper.messages().userNotRegistered));
        }
    }

    public void openInbox(Player viewer, MailUser owner) {
        openInbox(viewer, owner, currentLifecycleGeneration(owner.id()));
    }

    private void openInbox(Player viewer, MailUser owner, long lifecycleGeneration) {
        ThreadUtils.runSync(viewer, () -> {
            ScreenNavigator nav = navigator(viewer);
            nav.openRoot(new InboxDialogScreen(viewer, nav, owner, mailService, userService, lifecycleGeneration));
        });
    }

    public void closeSelfInbox(
            UUID userId,
            UserServiceImpl.InboxCloseReason reason,
            long lifecycleGeneration) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(reason, "reason");
        Player player = Bukkit.getServer() != null ? Bukkit.getPlayer(userId) : null;
        if (player == null || !player.isOnline()) {
            return;
        }
        ThreadUtils.runSync(player, () -> {
            ScreenNavigator nav = navigators.get(userId);
            if (nav == null) {
                return;
            }
            if (nav.hasScreen(screen -> screen instanceof InboxDialogScreen inbox
                    && inbox.isOwnInbox()
                    && inbox.lifecycleGeneration() <= lifecycleGeneration)) {
                nav.closeAll();
                String message = reason == UserServiceImpl.InboxCloseReason.UNREGISTERED
                        ? MailBoxPaper.messages().userNotRegistered
                        : MailBoxPaper.messages().userDisabled;
                player.sendMessage(miniMessage().deserialize(message));
            }
        });
    }

    public void openCompose(Player viewer, @Nullable MailUser recipient) {
        userService.findById(viewer.getUniqueId())
                .thenAccept(opt -> {
                    if (opt.isPresent()) {
                        MailUser sender = opt.get();
                        if (!sender.isActive()) {
                            ThreadUtils.runSync(viewer, () -> viewer.sendMessage(
                                    miniMessage().deserialize(MailBoxPaper.messages().userDisabled)));
                            return;
                        }
                        String recipientAddress = recipient != null ? recipient.key().asMinimalString() : "";
                        ThreadUtils.runSync(viewer, () -> {
                            ScreenNavigator nav = navigator(viewer);
                            nav.openRoot(ComposeDialogScreen.forMail(viewer, nav, mailService, userService, recipientAddress));
                        });
                        return;
                    }
                    ThreadUtils.runSync(viewer, () -> openRegistrationFlow(viewer, () -> {
                        if (viewer.isOnline()) {
                            openCompose(viewer, recipient);
                        }
                    }));
                })
                .exceptionally(throwable -> {
                    MailBoxPaper.logger().error("Failed to open compose screen for {}", viewer.getName(), throwable);
                    return null;
                });
    }

    public void openTemplates(Player viewer) {
        ScreenNavigator nav = navigator(viewer);
        nav.openRoot(new TemplateListDialogScreen(viewer, nav, templateService, userService));
    }

    public void openNotice(Player viewer, Component title, Component content) {
        ScreenNavigator nav = navigator(viewer);
        nav.push(new NoticeDialogScreen(viewer, nav, title, content));
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (!(event.getInventory().getHolder() instanceof InventoryScreen.Holder holder)) {
            return;
        }
        InventoryScreen screen = holder.screen();
        if (event.getClickedInventory() == null) {
            return;
        }
        if (event.getClickedInventory().getHolder() == holder) {
            screen.handleTopClick(event);
        } else if (event.getView().getBottomInventory() == event.getClickedInventory()) {
            screen.handleBottomClick(event);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof InventoryScreen.Holder holder) {
            holder.screen().handleDrag(event);
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }
        if (!(event.getInventory().getHolder() instanceof InventoryScreen.Holder holder)) {
            return;
        }
        InventoryScreen screen = holder.screen();
        ScreenNavigator nav = navigators.get(player.getUniqueId());
        if (event.getReason() == InventoryCloseEvent.Reason.DISCONNECT) {
            screen.onClosedByPlayer(event.getView());
            if (nav != null) {
                nav.clearWithoutClosing();
            }
            return;
        }
        if (screen.consumeNavigating()) {
            return;
        }
        if (nav != null) {
            nav.onInventoryClosedByPlayer(screen, event.getView());
        } else {
            screen.onClosedByPlayer(event.getView());
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        ScreenNavigator removed = navigators.remove(event.getPlayer().getUniqueId());
        if (removed != null) {
            removed.clearWithoutClosing();
        }
    }

    public static String describeError(Throwable throwable) {
        Throwable root = throwable;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        if (root instanceof MailException mailException) {
            return mailException.getMessage();
        }
        return root.getMessage() != null ? root.getMessage() : root.getClass().getSimpleName();
    }
}
