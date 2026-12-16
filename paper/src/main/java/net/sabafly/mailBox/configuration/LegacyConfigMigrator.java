package net.sabafly.mailBox.configuration;

import org.jspecify.annotations.NullMarked;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.util.List;
import java.util.function.Predicate;

/**
 * Generic pull-based migration API that allows modules to claim and migrate
 * legacy configuration sections out of the core {@code config.yml} without
 * coupling {@link ConfigLoader} to module-specific config schemas.
 */
@NullMarked
public interface LegacyConfigMigrator {

    LegacyConfigMigrator NO_OP = (path, migrator) -> false;

    /**
     * Inspects the legacy section at {@code path} inside the core
     * {@code config.yml}. If the section exists, invokes {@code migrator} with
     * that node. When {@code migrator} returns {@code true}, removes the legacy
     * section from {@code config.yml} and persists the updated file.
     *
     * @param path     non-empty key path inside {@code config.yml}
     *                 (e.g. {@code List.of("notification", "toast")})
     * @param migrator callback that reads the legacy node and returns
     *                 {@code true} once migration (including persisting the new
     *                 target file) has succeeded
     * @return {@code true} if the legacy section existed and was migrated
     */
    boolean migrateSection(List<String> path, Predicate<CommentedConfigurationNode> migrator);
}
