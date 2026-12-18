package net.sabafly.mailbox.common.configuration;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * Generic pull-based migration API that allows modules to claim and migrate
 * legacy configuration sections out of the core {@code config.yml} without
 * coupling the core config loader to module-specific config schemas.
 */
@NullMarked
public interface LegacyConfigMigrator {

    LegacyConfigMigrator NO_OP = (path, migrator) -> false;

    /**
     * Normalizes a legacy {@code database.type} value using Configurate enum
     * matching rules (case-insensitive, trimming whitespace, ignoring {@code _}
     * and {@code -}). Blank or missing values default to {@code "h2"}.
     */
    static String normalizeLegacyDatabaseType(@Nullable String rawType) {
        if (rawType == null || rawType.isBlank()) {
            return "h2";
        }
        String trimmed = rawType.trim().toLowerCase(Locale.ROOT);
        String stripped = trimmed.replace("_", "").replace("-", "");
        return switch (stripped) {
            case "h2" -> "h2";
            case "mysql" -> "mysql";
            default -> trimmed;
        };
    }

    /**
     * Outcome of attempting to migrate a legacy section from core {@code config.yml}.
     */
    enum MigrationResult {
        /** Legacy section existed, callback succeeded, and core config was updated. */
        MIGRATED,
        /** Core config or target section was absent, or callback declined the section. */
        NOT_FOUND,
        /** Reading, parsing, or persisting core {@code config.yml} failed. */
        FAILED
    }

    boolean migrateSection(List<String> path, Predicate<CommentedConfigurationNode> migrator);

    /**
     * Variant of {@link #migrateSection(List, Predicate)} that distinguishes
     * between an absent/declined section ({@link MigrationResult#NOT_FOUND})
     * and an I/O or parse failure while reading core {@code config.yml}
     * ({@link MigrationResult#FAILED}).
     */
    default MigrationResult migrateSectionWithResult(
            List<String> path, Predicate<CommentedConfigurationNode> migrator) {
        return migrateSection(path, migrator) ? MigrationResult.MIGRATED : MigrationResult.NOT_FOUND;
    }
}
