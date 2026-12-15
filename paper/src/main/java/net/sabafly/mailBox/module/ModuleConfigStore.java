package net.sabafly.mailBox.module;

import org.jspecify.annotations.NullMarked;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.yaml.NodeStyle;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Persists disabled module IDs in {@code modules.yml}.
 */
@NullMarked
public final class ModuleConfigStore {

    private static final Logger LOGGER = LoggerFactory.getLogger(ModuleConfigStore.class);
    private static final String KEY_DISABLED_MODULES = "disabled-modules";

    private final Path file;
    private final Set<String> disabledModules = new TreeSet<>();

    public ModuleConfigStore(Path file) {
        this.file = Objects.requireNonNull(file, "file");
        load();
    }

    public synchronized void load() {
        disabledModules.clear();
        if (!Files.exists(file)) {
            return;
        }
        YamlConfigurationLoader loader = loader();
        try {
            CommentedConfigurationNode root = loader.load();
            List<String> list = root.node(KEY_DISABLED_MODULES).getList(String.class, List.of());
            for (String id : list) {
                if (id != null && !id.isBlank()) {
                    disabledModules.add(id.trim().toLowerCase(Locale.ROOT));
                }
            }
        } catch (IOException e) {
            LOGGER.warn("Failed to load {}", file.getFileName(), e);
        }
    }

    public synchronized boolean isDisabled(String moduleId) {
        return disabledModules.contains(moduleId.toLowerCase(Locale.ROOT));
    }

    public synchronized void setDisabled(String moduleId, boolean disabled) {
        String normalized = moduleId.toLowerCase(Locale.ROOT);
        boolean changed = disabled ? disabledModules.add(normalized) : disabledModules.remove(normalized);
        if (changed) {
            save();
        }
    }

    public synchronized Set<String> disabledModules() {
        return Collections.unmodifiableSet(new TreeSet<>(disabledModules));
    }

    private void save() {
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            YamlConfigurationLoader loader = loader();
            CommentedConfigurationNode root = loader.createNode();
            root.node(KEY_DISABLED_MODULES)
                    .comment("Module IDs listed here will remain disabled across server restarts.")
                    .setList(String.class, new ArrayList<>(disabledModules));
            loader.save(root);
        } catch (IOException e) {
            LOGGER.warn("Failed to save {}", file.getFileName(), e);
        }
    }

    private YamlConfigurationLoader loader() {
        return YamlConfigurationLoader.builder()
                .path(file)
                .nodeStyle(NodeStyle.BLOCK)
                .build();
    }
}
