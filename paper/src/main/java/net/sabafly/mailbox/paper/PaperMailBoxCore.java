package net.sabafly.mailbox.paper;

import com.google.gson.Gson;
import com.vdurmont.semver4j.Semver;
import io.papermc.paper.ServerBuildInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.attachment.AttachmentFactory;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import net.sabafly.mailbox.api.service.MailBoxUI;
import net.sabafly.mailbox.common.MailBox;
import net.sabafly.mailbox.common.configuration.ConfigLoader;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import net.sabafly.mailbox.common.module.ModuleManagerImpl;
import net.sabafly.mailbox.common.module.extension.ModuleExtensions;
import net.sabafly.mailbox.common.notification.ChatNotificationChannel;
import net.sabafly.mailbox.common.schedule.PlatformScheduler;
import net.sabafly.mailbox.common.service.MailServiceImpl;
import net.sabafly.mailbox.common.service.PlayerRuntime;
import net.sabafly.mailbox.common.service.TemplateServiceImpl;
import net.sabafly.mailbox.common.service.UserServiceImpl;
import net.sabafly.mailbox.common.storage.AttachmentCodec;
import net.sabafly.mailbox.common.storage.UserCodec;
import net.sabafly.mailbox.paper.commands.MailCommands;
import net.sabafly.mailbox.paper.database.ItemCodec;
import net.sabafly.mailbox.paper.database.UserConverter;
import net.sabafly.mailbox.paper.listener.PlayerListener;
import net.sabafly.mailbox.paper.mail.attachments.AttachmentFactoryImpl;
import net.sabafly.mailbox.paper.mail.attachments.CurrencyAttachment;
import net.sabafly.mailbox.paper.module.builtin.attachments.BuiltinAttachmentsModule;
import net.sabafly.mailbox.paper.module.builtin.commands.CommandsModule;
import net.sabafly.mailbox.paper.module.builtin.packetevents.PacketEventsModule;
import net.sabafly.mailbox.paper.module.builtin.placeholderapi.PlaceholderApiModule;
import net.sabafly.mailbox.paper.module.builtin.quickactions.QuickActionsModule;
import net.sabafly.mailbox.paper.module.builtin.registration.RegistrationWizardModule;
import net.sabafly.mailbox.paper.module.builtin.vault.VaultModule;
import net.sabafly.mailbox.paper.module.extension.PaperAttachmentContributors;
import net.sabafly.mailbox.paper.schedule.PaperPlatformScheduler;
import net.sabafly.mailbox.paper.service.PaperPlayerRuntime;
import net.sabafly.mailbox.paper.service.PaperUserFactory;
import net.sabafly.mailbox.paper.storage.PaperAttachmentCodec;
import net.sabafly.mailbox.paper.ui.core.UiManager;
import net.sabafly.mailbox.paper.utils.PlaceholderUtils;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import java.math.BigDecimal;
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
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Thin Paper platform adapter extending {@link MailBox}.
 *
 * <p>Supplies Paper-specific SPI implementations ({@link PaperPlayerRuntime},
 * {@link PaperAttachmentCodec}, {@link PaperPlatformScheduler},
 * {@link PaperUserFactory}, {@link AttachmentFactoryImpl}, {@link UiManager}),
 * chat notification rendering, commands, listeners, and Paper built-in modules,
 * while {@link MailBox} owns core service wiring and lifecycle orchestration.</p>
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
    protected UserServiceImpl.UserFactory createUserFactory() {
        return new PaperUserFactory();
    }

    @Override
    protected PlayerRuntime createPlayerRuntime() {
        return new PaperPlayerRuntime();
    }

    @Override
    protected AttachmentCodec createAttachmentCodec() {
        return PaperAttachmentCodec.DEFAULT;
    }

    @Override
    protected AttachmentFactory createAttachmentFactory() {
        return new AttachmentFactoryImpl();
    }

    @Override
    protected MailServiceImpl.PayoutAttachmentFactory createPayoutAttachmentFactory() {
        return new MailServiceImpl.PayoutAttachmentFactory() {
            @Override
            public CommonAttachment<?> create(double amount, @Nullable Duration expireDuration) {
                return create(amount, null, expireDuration);
            }

            @Override
            public CommonAttachment<?> create(double amount, @Nullable CurrencyId currency, @Nullable Duration expireDuration) {
                CurrencyAttachment attachment = CurrencyAttachment.createNew(BigDecimal.valueOf(amount), currency);
                attachment.setExpireDuration(expireDuration);
                return attachment;
            }
        };
    }

    @Override
    protected PlatformScheduler createPlatformScheduler() {
        return new PaperPlatformScheduler(requirePlugin());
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
    protected void registerPlatformNotificationChannels(ModuleExtensions extensions) {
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
    }

    @Override
    protected @Nullable MailBoxUI createUi(
            UserServiceImpl users,
            MailServiceImpl mails,
            TemplateServiceImpl templates,
            ModuleManagerImpl moduleManager) {
        UiManager ui = new UiManager(requirePlugin(), users, mails, templates, moduleManager);
        ui.register();
        this.uiManager = ui;
        users.setPostDisableHook(ui::closeSelfInbox);
        return ui;
    }

    @Override
    protected void onApiRegistered(MailBoxAPI api) {
        MailBoxPaper host = requirePlugin();
        host.getServer().getServicesManager().register(MailBoxAPI.class, api, host, ServicePriority.Normal);

        new PlayerListener(
                scheduleManager(),
                Objects.requireNonNull(this.statsCache),
                templateService(),
                userService()).register(host);
        if (commandsModule != null) {
            commandsModule.bindCommandsSupplier(() -> new MailCommands(host, mailService()));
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
    protected void onUnregisterServices() {
        MailBoxPaper attached = this.plugin;
        if (attached != null && attached.getServer() != null) {
            attached.getServer().getServicesManager().unregisterAll(attached);
        }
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
