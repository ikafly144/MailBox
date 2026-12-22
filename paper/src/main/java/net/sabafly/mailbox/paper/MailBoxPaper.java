package net.sabafly.mailbox.paper;

import net.sabafly.mailbox.api.MailBoxAPI;
import net.sabafly.mailbox.api.model.SystemUser;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.common.MailBox;
import net.sabafly.mailbox.common.concurrent.AsyncExecutor;
import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.common.configuration.ConfigLoader;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.common.module.extension.ModuleExtensions;
import net.sabafly.mailbox.common.notification.NotificationService;
import net.sabafly.mailbox.common.storage.StorageMapper;
import net.sabafly.mailbox.paper.module.extension.PaperAttachmentContributors;
import net.sabafly.mailbox.paper.ui.core.UiManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import java.util.Objects;
import java.util.Optional;

/**
 * Paper {@link JavaPlugin} entry point for MailBox, delegating core lifecycle
 * orchestration and Paper module wiring to {@link PaperMailBoxCore}.
 */
@NullMarked
public final class MailBoxPaper extends JavaPlugin {

    private static volatile @Nullable MailBoxPaper instance;

    private final PaperMailBoxCore core;

    public MailBoxPaper(ConfigLoader config) {
        this.core = new PaperMailBoxCore(
                config,
                getDataPath(),
                getPluginMeta().getVersion(),
                getPluginMeta().getAuthors());
        this.core.attachPlugin(this);
    }

    MailBoxPaper(PaperMailBoxCore core) {
        this.core = Objects.requireNonNull(core, "core");
        this.core.attachPlugin(this);
    }

    @Override
    public void onLoad() {
        instance = this;
        core.onLoad();
    }

    @Override
    public void onEnable() {
        instance = this;
        core.onEnable();
    }

    @Override
    public void onDisable() {
        try {
            core.onDisable();
        } finally {
            instance = null;
        }
    }

    public MailBox core() {
        return core;
    }

    public SystemUser getSystemUser() {
        return core.getSystemUser();
    }

    // ---- Paper & core static accessors ----

    public static MailBoxPaper getInstance() {
        MailBoxPaper current = instance;
        if (current != null) {
            return current;
        }
        return getPlugin(MailBoxPaper.class);
    }

    public static Logger logger() {
        return MailBox.logger();
    }

    public static Optional<Config> tryConfig() {
        return MailBox.tryConfig();
    }

    public static Optional<Messages> tryMessages() {
        return MailBox.tryMessages();
    }

    public static Optional<ModuleExtensions> tryExtensions() {
        return MailBox.tryExtensions();
    }

    public static ModuleExtensions extensions() {
        return MailBox.extensions();
    }

    public static Optional<PaperAttachmentContributors> tryAttachmentContributors() {
        MailBoxPaper plugin = instance;
        return plugin == null ? Optional.empty() : Optional.of(plugin.core.attachmentContributors());
    }

    public static PaperAttachmentContributors attachmentContributors() {
        return getInstance().core.attachmentContributors();
    }

    public static Config config() {
        return MailBox.config();
    }

    public static Messages messages() {
        return MailBox.messages();
    }

    public static DataStore dataStore() {
        return MailBox.dataStore();
    }

    public static StorageMapper storageMapper() {
        return getInstance().core.storageMapper();
    }

    public static MailBoxAPI api() {
        return MailBox.api();
    }

    public static NotificationService notificationService() {
        return getInstance().core.notificationService();
    }

    public static UiManager uiManager() {
        return getInstance().core.uiManager();
    }

    public static AsyncExecutor executor() {
        return MailBox.executor();
    }

    public static void reload() {
        MailBox.reload();
    }
}
