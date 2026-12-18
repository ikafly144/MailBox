package net.sabafly.mailbox.paper;

import com.google.gson.Gson;
import com.vdurmont.semver4j.Semver;
import io.papermc.paper.ServerBuildInfo;
import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.common.MailBox;
import net.sabafly.mailbox.common.concurrent.AsyncExecutor;
import net.sabafly.mailbox.common.configuration.ConfigLoader;
import net.sabafly.mailbox.common.event.EventBusImpl;
import net.sabafly.mailbox.common.module.ModuleManagerImpl;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.util.TriState;
import net.sabafly.mailbox.common.module.extension.ModuleExtensions;
import net.sabafly.mailbox.common.notification.ChatNotificationChannel;
import net.sabafly.mailbox.common.notification.NotificationService;
import net.sabafly.mailbox.common.service.PlayerMailStatsCache;
import net.sabafly.mailbox.common.service.UserLifecycleGuard;
import net.sabafly.mailbox.common.service.UserServiceImpl;
import net.sabafly.mailbox.common.storage.UserCodec;
import net.sabafly.mailbox.paper.commands.MailCommands;
import net.sabafly.mailbox.paper.database.ItemCodec;
import net.sabafly.mailbox.paper.database.UserConverter;
import net.sabafly.mailbox.paper.listener.PlayerListener;
import net.sabafly.mailbox.paper.mail.attachments.AttachmentFactoryImpl;
import net.sabafly.mailbox.paper.module.builtin.attachments.BuiltinAttachmentsModule;
import net.sabafly.mailbox.paper.module.builtin.commands.CommandsModule;
import net.sabafly.mailbox.paper.module.builtin.packetevents.PacketEventsModule;
import net.sabafly.mailbox.paper.module.builtin.placeholderapi.PlaceholderApiModule;
import net.sabafly.mailbox.paper.module.builtin.quickactions.QuickActionsModule;
import net.sabafly.mailbox.paper.module.builtin.registration.RegistrationWizardModule;
import net.sabafly.mailbox.paper.module.builtin.vault.VaultModule;
import net.sabafly.mailbox.paper.module.extension.PaperAttachmentContributors;
import net.sabafly.mailbox.paper.utils.PlaceholderUtils;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import net.sabafly.mailbox.common.schedule.ScheduleManager;
import net.sabafly.mailbox.paper.schedule.PaperPlatformScheduler;
import net.sabafly.mailbox.paper.storage.PaperAttachmentCodec;
import net.sabafly.mailbox.paper.service.MailServiceImpl;
import net.sabafly.mailbox.paper.service.PaperUserFactory;
import net.sabafly.mailbox.paper.service.TemplateServiceImpl;
import net.sabafly.mailbox.paper.ui.core.UiManager;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Concrete {@link MailBox} implementation for Paper, owning Paper-specific
 * built-in module definitions, runtime services, UI, and scheduler wiring
 * across Stage 0 ({@link Bootstrapper}) through plugin enable/disable.
 */
@NullMarked
final class PaperMailBoxCore extends MailBox {

    private static final List<String> PAPER_STAGE2_BUILTIN_IDS = List.of(
            BuiltinAttachmentsModule.ID,
            RegistrationWizardModule.ID,
            VaultModule.ID,
            PlaceholderApiModule.ID,
            PacketEventsModule.ID);

    private final Path dataDir;
    private final String version;
    private final List<String> authors;
    private final PaperAttachmentContributors attachmentContributors = new PaperAttachmentContributors();

    private @Nullable MailBoxPaper plugin;
    private @Nullable CommandsModule commandsModule;
    private @Nullable UiManager uiManager;
    private @Nullable ScheduleManager scheduleManager;
    private @Nullable NotificationService notificationService;
    private @Nullable MailServiceImpl mailService;
    private @Nullable TemplateServiceImpl templateService;
    private @Nullable UserServiceImpl userService;

    PaperMailBoxCore(
            ConfigLoader configLoader,
            Path dataDir,
            String version,
            List<String> authors) {
        super(configLoader);
        this.dataDir = Objects.requireNonNull(dataDir, "dataDir");
        this.version = Objects.requireNonNull(version, "version");
        this.authors = List.copyOf(Objects.requireNonNull(authors, "authors"));
    }

    void attachPlugin(MailBoxPaper plugin) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
    }

    private MailBoxPaper requirePlugin() {
        return Objects.requireNonNull(this.plugin, "MailBoxPaper plugin is not attached");
    }

    PaperAttachmentContributors attachmentContributors() {
        return attachmentContributors;
    }

    NotificationService notificationService() {
        return Objects.requireNonNull(notificationService, "NotificationService is not initialized");
    }

    UiManager uiManager() {
        return Objects.requireNonNull(uiManager, "UiManager is not initialized");
    }

    @Override
    protected String platformId() {
        return "paper";
    }

    @Override
    protected String pluginVersion() {
        return version;
    }

    @Override
    protected List<String> pluginAuthors() {
        return authors;
    }

    @Override
    protected Path dataDirectory() {
        return dataDir;
    }

    @Override
    protected ClassLoader pluginClassLoader() {
        return MailBoxPaper.class.getClassLoader();
    }

    @Override
    protected Logger createLogger() {
        MailBoxPaper attached = this.plugin;
        return attached != null ? attached.getSLF4JLogger() : super.createLogger();
    }

    @Override
    protected UserCodec createUserCodec() {
        return UserConverter.codec();
    }

    @Override
    protected Supplier<byte[]> fallbackPreviewBytesSupplier() {
        return ItemCodec.BUKKIT::fallbackPreviewBytes;
    }

    @Override
    protected Collection<String> reservedPlatformBuiltinIds() {
        return PAPER_STAGE2_BUILTIN_IDS;
    }

    @Override
    protected void registerPlatformBootstrapModules(ModuleManagerImpl manager) {
        this.commandsModule = new CommandsModule();
        manager.registerBuiltin(
                QuickActionsModule.descriptor(version, authors),
                new QuickActionsModule(configLoader));
        manager.registerBuiltin(
                CommandsModule.descriptor(version, authors),
                this.commandsModule);
    }

    @Override
    protected CoreServices createCoreServices(
            DataStore dataStore,
            AsyncExecutor asyncExecutor,
            EventBusImpl eventBus,
            PlayerMailStatsCache statsCache,
            UserLifecycleGuard lifecycleGuard,
            ModuleManagerImpl moduleManager) {
        MailBoxPaper host = requirePlugin();

        extensions.registerNotificationChannel(new ChatNotificationChannel(
                MailBoxPaper::messages,
                uuid -> Optional.ofNullable(Bukkit.getPlayer(uuid)),
                (uuid, task) -> {
                    Player p = Bukkit.getPlayer(uuid);
                    if (p != null) {
                        ThreadUtils.runSync(p, task);
                    }
                },
                (uuid, template, count) -> {
                    Player p = Bukkit.getPlayer(uuid);
                    return p != null
                            ? PlaceholderUtils.deserialize(
                                    p,
                                    template,
                                    TagResolver.builder().tag("count", Tag.inserting(Component.text(count))).build())
                                    .asComponent()
                            : Component.empty();
                },
                (uuid, template, command) -> {
                    Player p = Bukkit.getPlayer(uuid);
                    return p != null
                            ? PlaceholderUtils.deserialize(
                                    p,
                                    template,
                                    TagResolver.builder().tag("command", Tag.inserting(Component.text(command))).build())
                                    .asComponent()
                            : Component.empty();
                }));
        notificationService = new NotificationService(
                MailBoxPaper::config,
                MailBoxPaper::messages,
                extensions::notificationChannels,
                NotificationService.PreferenceStore.dataStore(dataStore.notifications()),
                (uuid, node) -> {
                    Player p = Bukkit.getPlayer(uuid);
                    return p != null ? p.permissionValue(node) : TriState.NOT_SET;
                });

        MailServiceImpl ms = new MailServiceImpl(
                dataStore,
                asyncExecutor,
                MailBoxPaper::config,
                extensions::hasAvailableEconomy,
                eventBus,
                statsCache::invalidateAndRefresh);
        ms.setLifecycleGuard(lifecycleGuard);
        mailService = ms;

        UserServiceImpl us = new UserServiceImpl(
                dataStore,
                asyncExecutor,
                eventBus,
                statsCache::evict,
                (mailId, returnToSender) -> ms.adminForceCancelCod("system:unregister", mailId, returnToSender),
                new PaperUserFactory(),
                lifecycleGuard);
        userService = us;

        TemplateServiceImpl ts = new TemplateServiceImpl(
                dataStore,
                asyncExecutor,
                ms,
                MailBoxPaper::config,
                extensions::hasAvailableEconomy,
                statsCache::invalidateAndRefresh);
        ts.setLifecycleGuard(lifecycleGuard);
        templateService = ts;
        us.setPostRegisterHook(ts::deliverActiveAnnouncements);

        UiManager ui = new UiManager(host, us, ms, ts, moduleManager);
        ui.register();
        uiManager = ui;
        us.setPostDisableHook(ui::closeSelfInbox);

        return new CoreServices(us, ms, ts, new AttachmentFactoryImpl(), ui);
    }

    @Override
    protected void onApiRegistered(MailBoxAPI api) {
        MailBoxPaper host = requirePlugin();
        host.getServer().getServicesManager().register(MailBoxAPI.class, api, host, ServicePriority.Normal);

        DataStore store = Objects.requireNonNull(this.dataStore);
        PlayerMailStatsCache cache = Objects.requireNonNull(this.statsCache);
        UserLifecycleGuard guard = Objects.requireNonNull(this.lifecycleGuard);
        MailServiceImpl ms = Objects.requireNonNull(mailService);
        TemplateServiceImpl ts = Objects.requireNonNull(templateService);
        UserServiceImpl us = Objects.requireNonNull(userService);
        NotificationService ns = Objects.requireNonNull(notificationService);

        scheduleManager = new ScheduleManager(
                store,
                PaperAttachmentCodec.DEFAULT_MAPPER,
                ms::processExpiredCodMails,
                ns,
                cache::invalidateAndRefresh,
                new PaperPlatformScheduler(host),
                id -> Bukkit.getPlayer(id) != null,
                () -> Bukkit.getOnlinePlayers().stream().map(Player::getUniqueId).toList(),
                (id, perm) -> {
                    Player p = Bukkit.getPlayer(id);
                    return p == null ? TriState.NOT_SET : p.permissionValue(perm);
                });
        scheduleManager.setLifecycleGuard(guard);
        scheduleManager.start();

        new PlayerListener(scheduleManager, cache, ts, us).register(host);
        if (commandsModule != null) {
            commandsModule.bindCommandsSupplier(() -> new MailCommands(host, ms));
        }

        if (!currentVersion().isStable()) {
            logger().warn("===============================");
            logger().warn(" You are running a development version ");
            logger().warn(" May contain bugs and unstable features ");
            logger().warn(" Current version: {}", version);
            logger().warn(" Please report any issues you find ");
            logger().warn("===============================");
        }
    }

    @Override
    protected void registerPlatformModules(ModuleManagerImpl manager) {
        MailBoxPaper host = requirePlugin();
        manager.registerBuiltin(
                BuiltinAttachmentsModule.descriptor(version, authors),
                new BuiltinAttachmentsModule(extensions));
        manager.registerBuiltin(
                VaultModule.descriptor(version, authors),
                new VaultModule(host, extensions));
        manager.registerBuiltin(
                PlaceholderApiModule.descriptor(version, authors),
                new PlaceholderApiModule(host, Objects.requireNonNull(this.statsCache), extensions));
        manager.registerBuiltin(
                PacketEventsModule.descriptor(version, authors),
                new PacketEventsModule(host, extensions, configLoader));
        manager.registerBuiltin(
                RegistrationWizardModule.descriptor(version, authors),
                new RegistrationWizardModule(Objects.requireNonNull(uiManager)));
    }

    @Override
    protected void onAfterEnable() {
        MailBoxPaper host = requirePlugin();
        Bukkit.getAsyncScheduler().runAtFixedRate(
                host, _ -> updateCheck(), 1, 6L * 60 * 60, TimeUnit.SECONDS);
    }

    @Override
    protected void onStartupFailure() {
        MailBoxPaper host = requirePlugin();
        host.getServer().getPluginManager().disablePlugin(host);
    }

    @Override
    protected void onBeforeDisable() {
        if (scheduleManager != null) {
            scheduleManager.stop();
        }
    }

    @Override
    protected void onUnregisterServices() {
        MailBoxPaper attached = this.plugin;
        if (attached != null && attached.getServer() != null) {
            attached.getServer().getServicesManager().unregisterAll(attached);
        }
    }

    @Override
    protected boolean isPlayerOnline(UUID playerId) {
        return Bukkit.getServer() != null && Bukkit.getPlayer(playerId) != null;
    }

    @Override
    protected Collection<UUID> onlinePlayerIds() {
        if (Bukkit.getServer() == null) {
            return List.of();
        }
        return Bukkit.getOnlinePlayers().stream().map(Player::getUniqueId).toList();
    }

    private Semver currentVersion() {
        return new Semver(version);
    }

    private void updateCheck() {
        logger().info("Checking for updates");
        try (var client = HttpClient.newHttpClient()) {
            var param = URLEncoder.encode(
                    "loaders=[\"paper\"]&game_versions=[\"" + ServerBuildInfo.buildInfo().minecraftVersionId() + "\"]",
                    StandardCharsets.UTF_8);
            var uri = URI.create("https://api.modrinth.com/v2/project/S5JhwTNt/version?" + param);
            var request = HttpRequest.newBuilder()
                    .uri(uri)
                    .timeout(Duration.ofSeconds(10))
                    .build();
            client.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                    .thenApplyAsync(HttpResponse::body).thenAcceptAsync(buf -> {
                        var raw = new Gson().fromJson(buf, Object.class);
                        if (raw instanceof java.util.List<?> list && !list.isEmpty()
                                && list.getFirst() instanceof java.util.Map<?, ?> map) {
                            var versionString = (String) map.get("version_number");
                            if (versionString == null) {
                                return;
                            }
                            final Semver latest = new Semver(versionString);
                            if (currentVersion().isLowerThan(latest)) {
                                if (latest.isStable()) {
                                    logger().info("A new version is available");
                                    logger().info("Latest version: {}", versionString);
                                } else {
                                    logger().info("A new development version is available");
                                    logger().info("Development version: {}", versionString);
                                    logger().warn("This version may not be stable and could contain bugs.");
                                }
                                logger().info("Current version: {}", version);
                            } else {
                                logger().info("No updates available");
                            }
                        }
                    }).join();
        } catch (Exception e) {
            logger().error("Failed to check for updates: {}", e.getLocalizedMessage());
        }
    }
}
