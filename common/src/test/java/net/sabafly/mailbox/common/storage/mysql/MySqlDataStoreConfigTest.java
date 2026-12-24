package net.sabafly.mailbox.common.storage.mysql;

import net.sabafly.mailbox.common.configuration.ConfigLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class MySqlDataStoreConfigTest {

    @Test
    void freshConfigDefaultsSslModeToRequiredAndDoesNotWriteUseSsl(@TempDir Path tempDir) throws Exception {
        Path cfgPath = tempDir.resolve("modules/mysql-datastore/config.yml");
        MySqlDataStoreConfig config = MySqlDataStoreConfig.loadOrCreate(cfgPath);

        assertEquals("REQUIRED", config.sslMode);
        String yaml = Files.readString(cfgPath, StandardCharsets.UTF_8);
        assertTrue(yaml.contains("ssl-mode: REQUIRED"), "Expected ssl-mode: REQUIRED in:\n" + yaml);
        assertFalse(yaml.contains("use-ssl"), "Expected no use-ssl in freshly created config:\n" + yaml);
        assertFalse(yaml.contains("useSsl"), "Expected no useSsl in freshly created config:\n" + yaml);
    }

    @ParameterizedTest
    @ValueSource(strings = {"DISABLED", "PREFERRED", "REQUIRED", "VERIFY_CA", "VERIFY_IDENTITY"})
    void loadOrCreateAcceptsAllValidSslModes(String mode, @TempDir Path tempDir) throws Exception {
        Path cfgPath = tempDir.resolve("config.yml");
        Files.writeString(cfgPath, """
                host: db.example.com
                port: 3306
                database: mailBox
                username: root
                password: secret
                ssl-mode: %s
                """.formatted(mode), StandardCharsets.UTF_8);

        MySqlDataStoreConfig config = MySqlDataStoreConfig.loadOrCreate(cfgPath);
        assertEquals(mode, config.sslMode);
    }

    @Test
    void loadOrCreateNormalizesSslModeCaseAndWhitespaceAndSupportsCamelCaseKey(@TempDir Path tempDir) throws Exception {
        Path kebabPath = tempDir.resolve("kebab.yml");
        Files.writeString(kebabPath, "ssl-mode: \"  verify_identity  \"\n", StandardCharsets.UTF_8);
        assertEquals("VERIFY_IDENTITY", MySqlDataStoreConfig.loadOrCreate(kebabPath).sslMode);

        Path camelPath = tempDir.resolve("camel.yml");
        Files.writeString(camelPath, "sslMode: \"  verify_ca \"\n", StandardCharsets.UTF_8);
        assertEquals("VERIFY_CA", MySqlDataStoreConfig.loadOrCreate(camelPath).sslMode);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "INVALID", "NONE", "REQUIRED&allowPublicKeyRetrieval=true"})
    void loadOrCreateRejectsInvalidOrBlankSslMode(String invalidMode, @TempDir Path tempDir) throws Exception {
        Path cfgPath = tempDir.resolve("config.yml");
        Files.writeString(cfgPath, "ssl-mode: \"" + invalidMode + "\"\n", StandardCharsets.UTF_8);

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> MySqlDataStoreConfig.loadOrCreate(cfgPath));
        assertTrue(ex.getMessage().contains("Invalid MySQL ssl-mode"));
        assertTrue(ex.getMessage().contains("DISABLED"));
        assertTrue(ex.getMessage().contains("PREFERRED"));
        assertTrue(ex.getMessage().contains("REQUIRED"));
        assertTrue(ex.getMessage().contains("VERIFY_CA"));
        assertTrue(ex.getMessage().contains("VERIFY_IDENTITY"));
    }

    @Test
    void normalizeAndValidateRejectsNullAndYamlNullFallsBackToRequired(@TempDir Path tempDir) throws Exception {
        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> MySqlDataStoreConfig.normalizeAndValidateSslMode(null));
        assertTrue(ex.getMessage().contains("Invalid MySQL ssl-mode"));

        // In Configurate YAML, a null scalar is treated as an unset/virtual node, so it falls back to safe default REQUIRED.
        Path cfgPath = tempDir.resolve("config.yml");
        Files.writeString(cfgPath, "ssl-mode: null\n", StandardCharsets.UTF_8);
        assertEquals("REQUIRED", MySqlDataStoreConfig.loadOrCreate(cfgPath).sslMode);
    }

    @Test
    void existingModuleConfigMigratesLegacyUseSslWhenSslModeIsAbsent(@TempDir Path tempDir) throws Exception {
        Path kebabTrue = tempDir.resolve("kebab-true.yml");
        Files.writeString(kebabTrue, """
                host: db.internal
                use-ssl: true
                """, StandardCharsets.UTF_8);
        assertEquals("REQUIRED", MySqlDataStoreConfig.loadOrCreate(kebabTrue).sslMode);

        Path kebabFalse = tempDir.resolve("kebab-false.yml");
        Files.writeString(kebabFalse, """
                host: localhost
                use-ssl: false
                """, StandardCharsets.UTF_8);
        assertEquals("DISABLED", MySqlDataStoreConfig.loadOrCreate(kebabFalse).sslMode);

        Path camelTrue = tempDir.resolve("camel-true.yml");
        Files.writeString(camelTrue, """
                host: db.internal
                useSsl: true
                """, StandardCharsets.UTF_8);
        assertEquals("REQUIRED", MySqlDataStoreConfig.loadOrCreate(camelTrue).sslMode);

        Path camelFalse = tempDir.resolve("camel-false.yml");
        Files.writeString(camelFalse, """
                host: localhost
                useSsl: false
                """, StandardCharsets.UTF_8);
        assertEquals("DISABLED", MySqlDataStoreConfig.loadOrCreate(camelFalse).sslMode);
    }

    @Test
    void explicitSslModeTakesPrecedenceOverLegacyUseSsl(@TempDir Path tempDir) throws Exception {
        Path cfgPath = tempDir.resolve("both.yml");
        Files.writeString(cfgPath, """
                host: db.internal
                use-ssl: false
                ssl-mode: VERIFY_CA
                """, StandardCharsets.UTF_8);
        assertEquals("VERIFY_CA", MySqlDataStoreConfig.loadOrCreate(cfgPath).sslMode);
    }

    @Test
    void legacyCoreConfigMigrationMapsUseSslFalseToDisabledAndOmittedToRequired(@TempDir Path tempDir) throws Exception {
        Path falseDir = tempDir.resolve("legacy-false");
        Files.createDirectories(falseDir);
        Files.writeString(falseDir.resolve("config.yml"), """
                locale: en
                database:
                  type: MYSQL
                  host: 127.0.0.1
                  port: 3306
                  database: mailbox_local
                  username: root
                  password: pw
                  use-ssl: false
                """, StandardCharsets.UTF_8);

        ConfigLoader falseLoader = new ConfigLoader(falseDir);
        falseLoader.reload();
        Path falseModuleCfg = falseDir.resolve("modules/mysql-datastore/config.yml");
        MySqlDataStoreConfig migratedFalse = MySqlDataStoreConfig.loadOrMigrate(falseModuleCfg, falseLoader);
        assertEquals("DISABLED", migratedFalse.sslMode);
        assertTrue(Files.readString(falseModuleCfg, StandardCharsets.UTF_8).contains("ssl-mode: DISABLED"));

        Path omittedDir = tempDir.resolve("legacy-omitted");
        Files.createDirectories(omittedDir);
        Files.writeString(omittedDir.resolve("config.yml"), """
                locale: en
                database:
                  type: MYSQL
                  host: db.internal
                  port: 3306
                  database: mailbox_prod
                  username: mb
                  password: pw
                """, StandardCharsets.UTF_8);

        ConfigLoader omittedLoader = new ConfigLoader(omittedDir);
        omittedLoader.reload();
        Path omittedModuleCfg = omittedDir.resolve("modules/mysql-datastore/config.yml");
        MySqlDataStoreConfig migratedOmitted = MySqlDataStoreConfig.loadOrMigrate(omittedModuleCfg, omittedLoader);
        assertEquals("REQUIRED", migratedOmitted.sslMode);
        assertTrue(Files.readString(omittedModuleCfg, StandardCharsets.UTF_8).contains("ssl-mode: REQUIRED"));
    }
}
