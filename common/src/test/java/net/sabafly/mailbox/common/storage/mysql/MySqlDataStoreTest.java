package net.sabafly.mailbox.common.storage.mysql;

import com.zaxxer.hikari.HikariConfig;
import net.sabafly.mailbox.common.storage.jdbc.JdbcPoolConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.Logger;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class MySqlDataStoreTest {

    private static final int CLIENT_SSL = 0x00000800;

    @Test
    void createHikariConfigDefaultsToRequiredSslModeAndOmitsUseSslProperty() {
        MySqlDataStoreConfig dbConfig = new MySqlDataStoreConfig();
        dbConfig.host = "db.example.com";
        dbConfig.port = 3307;
        dbConfig.database = "mailbox_prod";
        dbConfig.username = "mb_user";
        dbConfig.password = "secret";

        HikariConfig hikari = MySqlDataStore.createHikariConfig(dbConfig, dbConfig.pool);
        Properties props = hikari.getDataSourceProperties();

        assertEquals("com.mysql.cj.jdbc.Driver", hikari.getDriverClassName());
        assertEquals("jdbc:mysql://db.example.com:3307/mailbox_prod", hikari.getJdbcUrl());
        assertEquals("mb_user", props.getProperty("user"));
        assertEquals("secret", props.getProperty("password"));
        assertEquals("REQUIRED", props.getProperty("sslMode"));
        assertNull(props.getProperty("useSSL"), "Deprecated useSSL property must not be set");
    }

    @ParameterizedTest
    @ValueSource(strings = {"DISABLED", "PREFERRED", "REQUIRED", "VERIFY_CA", "VERIFY_IDENTITY"})
    void createHikariConfigAcceptsAllValidSslModes(String mode) {
        MySqlDataStoreConfig dbConfig = new MySqlDataStoreConfig();
        dbConfig.sslMode = mode;

        HikariConfig hikari = MySqlDataStore.createHikariConfig(dbConfig, new JdbcPoolConfig());

        assertEquals(mode, hikari.getDataSourceProperties().getProperty("sslMode"));
        assertNull(hikari.getDataSourceProperties().getProperty("useSSL"));
    }

    @Test
    void createHikariConfigNormalizesSslModeCaseAndWhitespace() {
        MySqlDataStoreConfig dbConfig = new MySqlDataStoreConfig();
        dbConfig.sslMode = "  verify_identity  ";

        HikariConfig hikari = MySqlDataStore.createHikariConfig(dbConfig, new JdbcPoolConfig());

        assertEquals("VERIFY_IDENTITY", hikari.getDataSourceProperties().getProperty("sslMode"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "INVALID", "NONE", "REQUIRED&allowPublicKeyRetrieval=true"})
    void createHikariConfigRejectsInvalidSslMode(String invalidMode) {
        MySqlDataStoreConfig dbConfig = new MySqlDataStoreConfig();
        dbConfig.sslMode = invalidMode;

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> MySqlDataStore.createHikariConfig(dbConfig, new JdbcPoolConfig()));
        assertTrue(ex.getMessage().contains("Invalid MySQL ssl-mode"));
    }

    @Test
    void createHikariConfigRejectsNullConfigAndNullSslMode() {
        assertThrows(IllegalArgumentException.class, () -> MySqlDataStore.createHikariConfig(null, new JdbcPoolConfig()));

        MySqlDataStoreConfig dbConfig = new MySqlDataStoreConfig();
        dbConfig.sslMode = null;
        assertThrows(IllegalArgumentException.class, () -> MySqlDataStore.createHikariConfig(dbConfig, new JdbcPoolConfig()));
    }

    @Test
    void createHikariConfigLogsWarningForDisabledSslOnNonLoopbackHost() {
        MySqlDataStoreConfig dbConfig = new MySqlDataStoreConfig();
        dbConfig.host = "db.example.com";
        dbConfig.sslMode = "DISABLED";
        Logger logger = mock(Logger.class);

        MySqlDataStore.createHikariConfig(dbConfig, new JdbcPoolConfig(), logger);

        verify(logger).warn(contains("ssl-mode=DISABLED"), eq("db.example.com"));
    }

    @Test
    void createHikariConfigDoesNotWarnForSecureSslModesOnNonLoopbackHost() {
        MySqlDataStoreConfig dbConfig = new MySqlDataStoreConfig();
        dbConfig.host = "db.example.com";
        dbConfig.sslMode = "REQUIRED";
        Logger logger = mock(Logger.class);

        MySqlDataStore.createHikariConfig(dbConfig, new JdbcPoolConfig(), logger);

        verify(logger, never()).warn(anyString(), eq("db.example.com"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"localhost", "LOCALHOST", "localhost.", "127.0.0.1", "127.0.1.1", "::1", "[::1]", "0:0:0:0:0:0:0:1"})
    void createHikariConfigDoesNotWarnForDisabledSslOnLoopbackHosts(String host) {
        MySqlDataStoreConfig dbConfig = new MySqlDataStoreConfig();
        dbConfig.host = host;
        dbConfig.sslMode = "DISABLED";
        Logger logger = mock(Logger.class);

        MySqlDataStore.createHikariConfig(dbConfig, new JdbcPoolConfig(), logger);

        verify(logger, never()).warn(anyString(), eq(host));
    }

    @Test
    void defaultConfigRequestsClientSslDuringMysqlHandshake(@TempDir Path tempDir) throws Exception {
        int clientFlags = captureClientCapabilityFlags(tempDir, null);
        assertNotEquals(
                0,
                clientFlags & CLIENT_SSL,
                () -> "Expected CLIENT_SSL (0x00000800) in client capability flags, got 0x"
                        + Integer.toHexString(clientFlags));
    }

    @Test
    void disabledSslModeOmitsClientSslDuringMysqlHandshake(@TempDir Path tempDir) throws Exception {
        int clientFlags = captureClientCapabilityFlags(tempDir, "DISABLED");
        assertEquals(
                0,
                clientFlags & CLIENT_SSL,
                () -> "Expected CLIENT_SSL to be unset when sslMode=DISABLED, got 0x"
                        + Integer.toHexString(clientFlags));
    }

    private static int captureClientCapabilityFlags(Path tempDir, String overrideSslMode) throws Exception {
        CompletableFuture<Integer> capturedFlags = new CompletableFuture<>();
        try (ServerSocket mockMysqlServer = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread serverThread = new Thread(() -> {
                try (Socket client = mockMysqlServer.accept()) {
                    client.setSoTimeout(5_000);
                    OutputStream out = client.getOutputStream();
                    out.write(buildInitialHandshakePacket());
                    out.flush();

                    DataInputStream in = new DataInputStream(client.getInputStream());
                    byte[] header = new byte[4];
                    in.readFully(header);
                    int payloadLen = (header[0] & 0xFF)
                            | ((header[1] & 0xFF) << 8)
                            | ((header[2] & 0xFF) << 16);
                    byte[] payload = new byte[payloadLen];
                    in.readFully(payload);

                    int flags = (payload[0] & 0xFF)
                            | ((payload[1] & 0xFF) << 8)
                            | ((payload[2] & 0xFF) << 16)
                            | ((payload[3] & 0xFF) << 24);
                    capturedFlags.complete(flags);
                } catch (Throwable t) {
                    capturedFlags.completeExceptionally(t);
                }
            }, "mock-mysql-handshake");
            serverThread.setDaemon(true);
            serverThread.start();

            Path cfgPath = tempDir.resolve("modules/mysql-datastore/config.yml");
            MySqlDataStoreConfig cfg = MySqlDataStoreConfig.loadOrCreate(cfgPath);
            cfg.host = "127.0.0.1";
            cfg.port = mockMysqlServer.getLocalPort();
            cfg.pool.connectionTimeoutMs = 2_000L;
            if (overrideSslMode != null) {
                cfg.sslMode = overrideSslMode;
            }

            MySqlDataStore store = new MySqlDataStore(() -> cfg, Runnable::run);
            try {
                // Expected to fail after our mock server closes the socket once the first client packet is captured.
                assertThrows(RuntimeException.class, () -> store.initialize().join());
            } finally {
                store.close();
            }

            int flags = capturedFlags.get(5, TimeUnit.SECONDS);
            serverThread.join(2_000);
            return flags;
        }
    }

    private static byte[] buildInitialHandshakePacket() throws IOException {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        // Protocol version 10
        payload.write(0x0A);
        // Server version (null-terminated)
        payload.write("8.0.36".getBytes(StandardCharsets.US_ASCII));
        payload.write(0x00);
        // Connection ID (4 bytes, little-endian)
        payload.write(new byte[]{1, 0, 0, 0});
        // Auth-plugin-data-part-1 (8 bytes)
        payload.write(new byte[]{1, 2, 3, 4, 5, 6, 7, 8});
        // Filler
        payload.write(0x00);
        // Capability flags lower 2 bytes: CLIENT_LONG_FLAG | CLIENT_PROTOCOL_41 | CLIENT_SSL | CLIENT_SECURE_CONNECTION
        int capLower = 0x0002 | 0x0200 | 0x0800 | 0x8000;
        payload.write(capLower & 0xFF);
        payload.write((capLower >>> 8) & 0xFF);
        // Character set (utf8mb4)
        payload.write(0x2D);
        // Status flags (SERVER_STATUS_AUTOCOMMIT)
        payload.write(new byte[]{0x02, 0x00});
        // Capability flags upper 2 bytes: CLIENT_PLUGIN_AUTH (0x00080000 -> upper 0x0008)
        payload.write(new byte[]{0x08, 0x00});
        // Length of auth-plugin-data (21)
        payload.write(21);
        // Reserved (10 zero bytes)
        payload.write(new byte[10]);
        // Auth-plugin-data-part-2 (12 bytes + null terminator)
        payload.write(new byte[]{9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 0});
        // Auth plugin name (null-terminated)
        payload.write("mysql_native_password".getBytes(StandardCharsets.US_ASCII));
        payload.write(0x00);

        byte[] body = payload.toByteArray();
        byte[] packet = new byte[4 + body.length];
        packet[0] = (byte) (body.length & 0xFF);
        packet[1] = (byte) ((body.length >>> 8) & 0xFF);
        packet[2] = (byte) ((body.length >>> 16) & 0xFF);
        packet[3] = 0x00; // sequence id 0
        System.arraycopy(body, 0, packet, 4, body.length);
        return packet;
    }
}
