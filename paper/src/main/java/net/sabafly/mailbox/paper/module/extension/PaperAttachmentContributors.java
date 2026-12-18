package net.sabafly.mailbox.paper.module.extension;

import net.sabafly.mailbox.common.module.extension.ExtensionRegistration;
import org.jspecify.annotations.NullMarked;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Paper-specific registry for UI and Brigadier command attachment contributors.
 * Platform-independent service extensions live in
 * {@link net.sabafly.mailbox.common.module.extension.ModuleExtensions}.
 */
@NullMarked
public final class PaperAttachmentContributors {

    private static final class RegistrationEntry<T> {
        final T value;

        RegistrationEntry(T value) {
            this.value = value;
        }
    }

    private final CopyOnWriteArrayList<RegistrationEntry<AttachmentUiContributor>> uiContributors =
            new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<RegistrationEntry<AttachmentCommandContributor>> commandContributors =
            new CopyOnWriteArrayList<>();

    public ExtensionRegistration registerUiContributor(AttachmentUiContributor contributor) {
        Objects.requireNonNull(contributor, "contributor");
        RegistrationEntry<AttachmentUiContributor> entry = new RegistrationEntry<>(contributor);
        uiContributors.add(entry);
        return () -> uiContributors.remove(entry);
    }

    public List<AttachmentUiContributor> uiContributors() {
        List<AttachmentUiContributor> list = new ArrayList<>(uiContributors.size());
        for (RegistrationEntry<AttachmentUiContributor> entry : uiContributors) {
            list.add(entry.value);
        }
        list.sort(Comparator.comparingInt(AttachmentUiContributor::priority).reversed());
        return List.copyOf(list);
    }

    public ExtensionRegistration registerCommandContributor(AttachmentCommandContributor contributor) {
        Objects.requireNonNull(contributor, "contributor");
        RegistrationEntry<AttachmentCommandContributor> entry = new RegistrationEntry<>(contributor);
        commandContributors.add(entry);
        return () -> commandContributors.remove(entry);
    }

    public List<AttachmentCommandContributor> commandContributors() {
        List<AttachmentCommandContributor> list = new ArrayList<>(commandContributors.size());
        for (RegistrationEntry<AttachmentCommandContributor> entry : commandContributors) {
            list.add(entry.value);
        }
        list.sort(Comparator.comparingInt(AttachmentCommandContributor::priority).reversed());
        return List.copyOf(list);
    }
}
