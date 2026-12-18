package net.sabafly.mailbox.api.module;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Immutable metadata describing a MailBox module.
 *
 * @param id              unique module identifier ({@code [a-z0-9][a-z0-9_-]{0,63}})
 * @param name            human-readable display name
 * @param version         module version string
 * @param mainClass       fully qualified {@link MailBoxModule} implementation class
 *                        name (required for JAR modules; may be empty for
 *                        programmatically registered modules)
 * @param description     short summary of the module
 * @param authors         list of module authors
 * @param depends         required module IDs that must be enabled first
 * @param softDepends     optional module IDs that should be enabled first if
 *                        present
 * @param platforms       supported platform identifiers (e.g. {@code "paper"},
 *                        {@code "fabric"}); empty means all platforms
 * @param storageProvider {@code true} if this module supplies a
 *                        {@link net.sabafly.mailbox.api.storage.DataStoreProvider}
 *                        and must be enabled during the early storage bootstrap phase.
 *                        Storage-provider modules reach {@link ModuleState#ENABLED}
 *                        via {@link MailBoxModule#onBootstrap(ModuleContext)} and do
 *                        not receive {@link MailBoxModule#onLoad(ModuleContext)} or
 *                        {@link MailBoxModule#onEnable(ModuleContext)}.
 * @param required        {@code true} if this module is mandatory for core operation
 *                        and cannot be disabled via {@link ModuleManager#disable(String)}
 *                        or {@code modules.yml}
 * @param restartRequired {@code true} if toggling this module only takes effect after
 *                        a server restart (for example, modules whose hooks register
 *                        immutable startup-only platform resources)
 */
public record ModuleDescriptor(
        String id,
        String name,
        String version,
        String mainClass,
        String description,
        List<String> authors,
        List<String> depends,
        List<String> softDepends,
        Set<String> platforms,
        boolean storageProvider,
        boolean required,
        boolean restartRequired) {

    public static final Pattern ID_PATTERN = Pattern.compile("[a-z0-9][a-z0-9_-]{0,63}");

    public ModuleDescriptor(
            String id,
            String name,
            String version,
            String mainClass,
            String description,
            List<String> authors,
            List<String> depends,
            List<String> softDepends,
            Set<String> platforms) {
        this(id, name, version, mainClass, description, authors, depends, softDepends, platforms, false, false, false);
    }

    public ModuleDescriptor(
            String id,
            String name,
            String version,
            String mainClass,
            String description,
            List<String> authors,
            List<String> depends,
            List<String> softDepends,
            Set<String> platforms,
            boolean storageProvider) {
        this(id, name, version, mainClass, description, authors, depends, softDepends, platforms,
                storageProvider, false, false);
    }

    public ModuleDescriptor {
        Objects.requireNonNull(id, "id");
        if (!ID_PATTERN.matcher(id).matches()) {
            throw new IllegalArgumentException(
                    "Invalid module id '" + id + "': must match " + ID_PATTERN.pattern());
        }
        Objects.requireNonNull(name, "name");
        if (name.isBlank()) {
            throw new IllegalArgumentException("Module name must not be blank");
        }
        Objects.requireNonNull(version, "version");
        if (version.isBlank()) {
            throw new IllegalArgumentException("Module version must not be blank");
        }
        mainClass = mainClass == null ? "" : mainClass.trim();
        description = description == null ? "" : description;
        authors = authors == null ? List.of() : List.copyOf(authors);
        depends = normalizeIdList(depends, "depends");
        softDepends = normalizeIdList(softDepends, "softDepends");
        platforms = normalizePlatforms(platforms);
    }

    private static List<String> normalizeIdList(@Nullable List<String> raw, String fieldName) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String dep : raw) {
            if (dep == null || !ID_PATTERN.matcher(dep).matches()) {
                throw new IllegalArgumentException("Invalid module id in " + fieldName + ": " + dep);
            }
            normalized.add(dep);
        }
        return List.copyOf(normalized);
    }

    private static Set<String> normalizePlatforms(@Nullable Set<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Set.of();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String platform : raw) {
            if (platform == null || platform.isBlank()) {
                continue;
            }
            normalized.add(platform.trim().toLowerCase(Locale.ROOT));
        }
        return Set.copyOf(normalized);
    }

    /**
     * Returns {@code true} if this module supports the given platform
     * identifier (case-insensitive). An empty {@link #platforms()} set matches
     * all platforms.
     */
    public boolean supportsPlatform(String platform) {
        Objects.requireNonNull(platform, "platform");
        return platforms.isEmpty() || platforms.contains(platform.toLowerCase(Locale.ROOT));
    }

    public static Builder builder(String id, String name, String version) {
        return new Builder(id, name, version);
    }

    public static final class Builder {
        private final String id;
        private final String name;
        private final String version;
        private String mainClass = "";
        private String description = "";
        private final List<String> authors = new ArrayList<>();
        private final List<String> depends = new ArrayList<>();
        private final List<String> softDepends = new ArrayList<>();
        private final Set<String> platforms = new LinkedHashSet<>();
        private boolean storageProvider = false;
        private boolean required = false;
        private boolean restartRequired = false;

        private Builder(String id, String name, String version) {
            this.id = Objects.requireNonNull(id, "id");
            this.name = Objects.requireNonNull(name, "name");
            this.version = Objects.requireNonNull(version, "version");
        }

        public Builder mainClass(String mainClass) {
            this.mainClass = Objects.requireNonNull(mainClass, "mainClass");
            return this;
        }

        public Builder description(String description) {
            this.description = Objects.requireNonNull(description, "description");
            return this;
        }

        public Builder authors(Collection<String> authors) {
            this.authors.clear();
            this.authors.addAll(Objects.requireNonNull(authors, "authors"));
            return this;
        }

        public Builder author(String author) {
            this.authors.add(Objects.requireNonNull(author, "author"));
            return this;
        }

        public Builder depends(Collection<String> depends) {
            this.depends.clear();
            this.depends.addAll(Objects.requireNonNull(depends, "depends"));
            return this;
        }

        public Builder depend(String moduleId) {
            this.depends.add(Objects.requireNonNull(moduleId, "moduleId"));
            return this;
        }

        public Builder softDepends(Collection<String> softDepends) {
            this.softDepends.clear();
            this.softDepends.addAll(Objects.requireNonNull(softDepends, "softDepends"));
            return this;
        }

        public Builder softDepend(String moduleId) {
            this.softDepends.add(Objects.requireNonNull(moduleId, "moduleId"));
            return this;
        }

        public Builder platforms(Collection<String> platforms) {
            this.platforms.clear();
            this.platforms.addAll(Objects.requireNonNull(platforms, "platforms"));
            return this;
        }

        public Builder platform(String platform) {
            this.platforms.add(Objects.requireNonNull(platform, "platform"));
            return this;
        }

        public Builder storageProvider(boolean storageProvider) {
            this.storageProvider = storageProvider;
            return this;
        }

        public Builder required(boolean required) {
            this.required = required;
            return this;
        }

        public Builder restartRequired(boolean restartRequired) {
            this.restartRequired = restartRequired;
            return this;
        }

        public ModuleDescriptor build() {
            return new ModuleDescriptor(
                    id, name, version, mainClass, description,
                    authors, depends, softDepends, platforms,
                    storageProvider, required, restartRequired);
        }
    }
}
