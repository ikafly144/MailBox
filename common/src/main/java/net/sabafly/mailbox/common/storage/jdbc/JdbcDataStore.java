package net.sabafly.mailbox.common.storage.jdbc;

import com.zaxxer.hikari.HikariConfig;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.util.TriState;
import net.sabafly.mailbox.common.storage.UserCodec;
import java.util.function.Supplier;
import net.sabafly.mailbox.api.storage.AnnouncementStore;
import net.sabafly.mailbox.api.storage.AttachmentStore;
import net.sabafly.mailbox.api.storage.AutoSendTemplateHeader;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.api.storage.DataStoreCapabilities;
import net.sabafly.mailbox.api.storage.LoginNotificationSummary;
import net.sabafly.mailbox.api.storage.MailStore;
import net.sabafly.mailbox.api.storage.NotificationStore;
import net.sabafly.mailbox.api.storage.PlayerMailStats;
import net.sabafly.mailbox.api.storage.StoredAttachment;
import net.sabafly.mailbox.api.storage.StoredMail;
import net.sabafly.mailbox.api.storage.StoredMailTemplate;
import net.sabafly.mailbox.api.storage.StoredTemplateAnnouncement;
import net.sabafly.mailbox.api.storage.TemplateStore;
import net.sabafly.mailbox.api.storage.UserStore;
import net.sabafly.mailbox.api.storage.UserTemplateEntry;
import net.sabafly.mailbox.api.storage.UserTemplateKey;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.sabafly.mailbox.common.model.SystemMailUser;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.CodStatus;
import net.sabafly.mailbox.api.model.MailMetadata;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.PluginUser;
import net.sabafly.mailbox.api.model.UserStatus;
import net.sabafly.mailbox.api.query.AttachmentFilter;
import net.sabafly.mailbox.api.query.MailQuery;
import net.sabafly.mailbox.api.query.UserQuery;
import net.sabafly.mailbox.api.query.MailSort;
import net.sabafly.mailbox.api.query.MetadataFilter;
import net.sabafly.mailbox.api.query.ReadFilter;
import org.apache.commons.dbutils.QueryRunner;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.UUID;

@NullMarked
public abstract class JdbcDataStore implements DataStore {

    private static final Logger LOGGER = LoggerFactory.getLogger(JdbcDataStore.class);
    private static final int IN_CLAUSE_CHUNK_SIZE = 500;
    private static final int USER_TEMPLATE_CHUNK_SIZE = 250;

    private final Executor ioExecutor;
    private final UserCodec userCodec;
    private final Supplier<byte[]> fallbackPreviewBytesSupplier;
    private final UserStore userStore = new JdbcUserStore();
    private final MailStore mailStore = new JdbcMailStore();
    private final AttachmentStore attachmentStore = new JdbcAttachmentStore();
    private final NotificationStore notificationStore = new JdbcNotificationStore();
    private final TemplateStore templateStore = new JdbcTemplateStore();
    private final AnnouncementStore announcementStore = new JdbcAnnouncementStore();
    private final QueryRunner runner = new QueryRunner();

    private static final String CREATE_TABLE_USERS = """
            CREATE TABLE IF NOT EXISTS mailbox_users (
                uuid VARCHAR(36) PRIMARY KEY,
                user_data LONGBLOB DEFAULT NULL,
                address TEXT DEFAULT NULL UNIQUE,
                status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
                user_type VARCHAR(16) DEFAULT NULL,
                display_name TEXT DEFAULT NULL
            )
            """;

    private static final String CREATE_TABLE_MAILS = """
            CREATE TABLE IF NOT EXISTS mailbox_mails (
                id VARCHAR(36) PRIMARY KEY,
                sender VARCHAR(36) REFERENCES mailbox_users(uuid) ON DELETE SET NULL,
                receiver VARCHAR(36) REFERENCES mailbox_users(uuid) ON DELETE CASCADE,
                title VARCHAR(255) NOT NULL,
                content TEXT NOT NULL,
                is_read BOOLEAN NOT NULL,
                sentTime TIMESTAMP NOT NULL,
                cod_price DOUBLE NOT NULL DEFAULT 0,
                cod_status VARCHAR(16) NOT NULL DEFAULT 'NONE',
                cod_expires_at TIMESTAMP DEFAULT NULL,
                cod_paid_at TIMESTAMP DEFAULT NULL
            )
            """;

    private static final String CREATE_TABLE_MAIL_ATTACHMENTS = """
            CREATE TABLE IF NOT EXISTS mailbox_mail_attachments (
                id VARCHAR(36),
                mail_id VARCHAR(36) REFERENCES mailbox_mails(id) ON DELETE CASCADE,
                type VARCHAR(255) NOT NULL,
                name TEXT NOT NULL,
                received BOOLEAN NOT NULL,
                preview_item LONGBLOB DEFAULT NULL,
                data LONGBLOB NOT NULL,
                receive_time TIMESTAMP,
                expire_duration BIGINT,
                PRIMARY KEY (id)
            )
            """;

    private static final String CREATE_TABLE_TEMPLATES = """
            CREATE TABLE IF NOT EXISTS mailbox_templates (
                id VARCHAR(36) PRIMARY KEY,
                title VARCHAR(255) NOT NULL,
                content TEXT NOT NULL,
                auto_send BOOLEAN NOT NULL,
                sender VARCHAR(36) REFERENCES mailbox_users(uuid) ON DELETE SET NULL,
                start_time TIMESTAMP,
                end_time TIMESTAMP,
                send_interval BIGINT,
                permission TEXT,
                cod_price DOUBLE NOT NULL DEFAULT 0
            )
            """;

    private static final String CREATE_TABLE_TEMPLATE_ATTACHMENTS = """
            CREATE TABLE IF NOT EXISTS mailbox_template_attachments (
                id VARCHAR(36),
                template_id VARCHAR(36) REFERENCES mailbox_templates(id) ON DELETE CASCADE,
                type VARCHAR(255) NOT NULL,
                name TEXT NOT NULL,
                received BOOLEAN NOT NULL,
                preview_item LONGBLOB DEFAULT NULL,
                data LONGBLOB NOT NULL,
                expire_duration BIGINT,
                PRIMARY KEY (id)
            )
            """;

    private static final String CREATE_TABLE_USER_TEMPLATE = """
            CREATE TABLE IF NOT EXISTS mailbox_user_templates (
                user_id VARCHAR(36) REFERENCES mailbox_users(uuid) ON DELETE CASCADE,
                template_id VARCHAR(36) REFERENCES mailbox_templates(id) ON DELETE CASCADE,
                interval_count INT,
                received_time TIMESTAMP NOT NULL,
                PRIMARY KEY (user_id, template_id, interval_count)
            )
            """;

    private static final String CREATE_TABLE_USER_NOTIFICATION_PREFERENCES = """
            CREATE TABLE IF NOT EXISTS mailbox_user_notification_preferences (
                user_id VARCHAR(36) NOT NULL,
                channel_id VARCHAR(64) NOT NULL,
                enabled BOOLEAN NOT NULL,
                PRIMARY KEY (user_id, channel_id)
            )
            """;

    private static final String CREATE_TABLE_USER_NOTIFICATION = """
            CREATE TABLE IF NOT EXISTS mailbox_user_notifications (
                user_id VARCHAR(36) REFERENCES mailbox_users(uuid) ON DELETE CASCADE,
                mail_id VARCHAR(36) REFERENCES mailbox_mails(id) ON DELETE CASCADE,
                sent_time TIMESTAMP NOT NULL
            )
            """;

    private static final String CREATE_TABLE_MAIL_METADATA = """
            CREATE TABLE IF NOT EXISTS mailbox_mail_metadata (
                mail_id VARCHAR(36) NOT NULL REFERENCES mailbox_mails(id) ON DELETE CASCADE,
                meta_key VARCHAR(255) NOT NULL,
                meta_value TEXT NOT NULL,
                PRIMARY KEY (mail_id, meta_key)
            )
            """;

    private static final String CREATE_TABLE_TEMPLATE_METADATA = """
            CREATE TABLE IF NOT EXISTS mailbox_template_metadata (
                template_id VARCHAR(36) NOT NULL REFERENCES mailbox_templates(id) ON DELETE CASCADE,
                meta_key VARCHAR(255) NOT NULL,
                meta_value TEXT NOT NULL,
                PRIMARY KEY (template_id, meta_key)
            )
            """;

    private static final String CREATE_TABLE_TEMPLATE_ANNOUNCEMENTS = """
            CREATE TABLE IF NOT EXISTS mailbox_template_announcements (
                id VARCHAR(36) PRIMARY KEY,
                template_id VARCHAR(36) DEFAULT NULL REFERENCES mailbox_templates(id) ON DELETE SET NULL,
                title VARCHAR(255) NOT NULL,
                content TEXT NOT NULL,
                sender VARCHAR(36) REFERENCES mailbox_users(uuid) ON DELETE SET NULL,
                cod_price DOUBLE NOT NULL DEFAULT 0,
                announced_at TIMESTAMP NOT NULL,
                end_at TIMESTAMP DEFAULT NULL,
                cancelled_at TIMESTAMP DEFAULT NULL
            )
            """;

    private static final String CREATE_TABLE_ANNOUNCEMENT_ATTACHMENTS = """
            CREATE TABLE IF NOT EXISTS mailbox_announcement_attachments (
                id VARCHAR(36),
                announcement_id VARCHAR(36) REFERENCES mailbox_template_announcements(id) ON DELETE CASCADE,
                type VARCHAR(255) NOT NULL,
                name TEXT NOT NULL,
                received BOOLEAN NOT NULL,
                preview_item LONGBLOB DEFAULT NULL,
                data LONGBLOB NOT NULL,
                expire_duration BIGINT,
                PRIMARY KEY (id)
            )
            """;

    private static final String CREATE_TABLE_ANNOUNCEMENT_METADATA = """
            CREATE TABLE IF NOT EXISTS mailbox_announcement_metadata (
                announcement_id VARCHAR(36) NOT NULL REFERENCES mailbox_template_announcements(id) ON DELETE CASCADE,
                meta_key VARCHAR(255) NOT NULL,
                meta_value TEXT NOT NULL,
                PRIMARY KEY (announcement_id, meta_key)
            )
            """;

    private static final String CREATE_TABLE_USER_ANNOUNCEMENTS = """
            CREATE TABLE IF NOT EXISTS mailbox_user_announcements (
                user_id VARCHAR(36) NOT NULL REFERENCES mailbox_users(uuid) ON DELETE CASCADE,
                announcement_id VARCHAR(36) NOT NULL REFERENCES mailbox_template_announcements(id) ON DELETE CASCADE,
                delivered_at TIMESTAMP NOT NULL,
                PRIMARY KEY (user_id, announcement_id)
            )
            """;

    protected JdbcDataStore(Executor ioExecutor) {
        this(ioExecutor, UserCodec.platformIndependent(), () -> new byte[0]);
    }

    protected JdbcDataStore(
            Executor ioExecutor,
            UserCodec userCodec,
            Supplier<byte[]> fallbackPreviewBytesSupplier) {
        this.ioExecutor = Objects.requireNonNull(ioExecutor, "ioExecutor");
        this.userCodec = Objects.requireNonNull(userCodec, "userCodec");
        this.fallbackPreviewBytesSupplier = Objects.requireNonNull(
                fallbackPreviewBytesSupplier, "fallbackPreviewBytesSupplier");
    }

    protected static void applyPoolConfig(HikariConfig config, JdbcPoolConfig pool) {
        pool.applyTo(config);
    }

    protected <T> CompletableFuture<T> supplyAsync(java.util.function.Supplier<T> supplier) {
        return CompletableFuture.supplyAsync(supplier, ioExecutor);
    }

    protected CompletableFuture<Void> runAsync(Runnable runnable) {
        return CompletableFuture.runAsync(runnable, ioExecutor);
    }

    @Override
    public DataStoreCapabilities capabilities() {
        return DataStoreCapabilities.fullLocal();
    }

    @Override
    public CompletableFuture<Void> initialize() {
        return runAsync(this::setupSync);
    }

    @Override
    public CompletableFuture<Void> reload() {
        return runAsync(this::reloadSync);
    }

    @Override
    public CompletableFuture<Void> closeAsync() {
        return runAsync(this::closeSync);
    }

    @Override
    public UserStore users() {
        return userStore;
    }

    @Override
    public MailStore mails() {
        return mailStore;
    }

    @Override
    public AttachmentStore attachments() {
        return attachmentStore;
    }

    @Override
    public NotificationStore notifications() {
        return notificationStore;
    }

    @Override
    public Optional<TemplateStore> templates() {
        return Optional.of(templateStore);
    }

    @Override
    public Optional<AnnouncementStore> announcements() {
        return Optional.of(announcementStore);
    }

    protected abstract void closeSync();

    public abstract Connection getConnection();

    protected void setupSync() {
        try (Connection conn = getConnection()) {
            runner.execute(conn, CREATE_TABLE_USERS);
            runner.execute(conn, CREATE_TABLE_MAILS);
            runner.execute(conn, CREATE_TABLE_MAIL_ATTACHMENTS);
            runner.execute(conn, CREATE_TABLE_TEMPLATES);
            runner.execute(conn, CREATE_TABLE_TEMPLATE_ATTACHMENTS);
            runner.execute(conn, CREATE_TABLE_USER_TEMPLATE);
            runner.execute(conn, CREATE_TABLE_USER_NOTIFICATION);
            runner.execute(conn, CREATE_TABLE_USER_NOTIFICATION_PREFERENCES);
            runner.execute(conn, CREATE_TABLE_MAIL_METADATA);
            runner.execute(conn, CREATE_TABLE_TEMPLATE_METADATA);
            runner.execute(conn, CREATE_TABLE_TEMPLATE_ANNOUNCEMENTS);
            runner.execute(conn, CREATE_TABLE_ANNOUNCEMENT_ATTACHMENTS);
            runner.execute(conn, CREATE_TABLE_ANNOUNCEMENT_METADATA);
            runner.execute(conn, CREATE_TABLE_USER_ANNOUNCEMENTS);
        } catch (SQLException e) {
            LOGGER.error("Failed to create database tables", e);
            throw MailException.databaseError("Failed to create database tables", e);
        }
        reloadSync();
    }

    @SuppressWarnings("PrimitiveArrayArgumentToVarargsMethod")
    protected void reloadSync() {
        try (Connection conn = getConnection()) {
            String catalog = conn.getCatalog();
            String schema = conn.getSchema();
            DatabaseMetaData meta = conn.getMetaData();

            Map<String, String> actualTableNames = new HashMap<>();
            try (ResultSet tables = meta.getTables(catalog, schema, "%", new String[] { "TABLE" })) {
                while (tables.next()) {
                    String tbl = tables.getString("TABLE_NAME");
                    if (tbl != null) {
                        actualTableNames.put(tbl.toLowerCase(Locale.ROOT), tbl);
                    }
                }
            }

            Map<String, Set<String>> existingColumns = new HashMap<>();
            try (ResultSet cols = meta.getColumns(catalog, schema, "%", "%")) {
                while (cols.next()) {
                    String tbl = cols.getString("TABLE_NAME");
                    String col = cols.getString("COLUMN_NAME");
                    if (tbl != null && col != null) {
                        existingColumns
                                .computeIfAbsent(tbl.toLowerCase(Locale.ROOT), _ -> new HashSet<>())
                                .add(col.toLowerCase(Locale.ROOT));
                    }
                }
            }

            addColumnIfMissing(conn, existingColumns, "mailbox_mail_attachments", "preview_item",
                    "LONGBLOB DEFAULT NULL");
            dropColumnIfExists(conn, existingColumns, "mailbox_mail_attachments", "item_type");
            if (hasNullPreviewItems(conn, "mailbox_mail_attachments")) {
                runner.execute(conn, "UPDATE mailbox_mail_attachments SET preview_item = ? WHERE preview_item IS NULL",
                        fallbackPreviewBytesSupplier.get());
            }

            addColumnIfMissing(conn, existingColumns, "mailbox_template_attachments", "preview_item",
                    "LONGBLOB DEFAULT NULL");
            dropColumnIfExists(conn, existingColumns, "mailbox_template_attachments", "item_type");
            if (hasNullPreviewItems(conn, "mailbox_template_attachments")) {
                runner.execute(conn,
                        "UPDATE mailbox_template_attachments SET preview_item = ? WHERE preview_item IS NULL",
                        fallbackPreviewBytesSupplier.get());
            }

            addColumnIfMissing(conn, existingColumns, "mailbox_users", "user_data", "LONGBLOB DEFAULT NULL");
            addColumnIfMissing(conn, existingColumns, "mailbox_users", "address", "TEXT DEFAULT NULL UNIQUE");

            Map<String, Set<String>> existingIndexes = new HashMap<>();
            boolean isMysqlDialect = isMySqlDialect(meta);

            addColumnIfMissing(conn, existingColumns, "mailbox_users", "status", "VARCHAR(16) NOT NULL DEFAULT 'ACTIVE'");
            addColumnIfMissing(conn, existingColumns, "mailbox_users", "user_type", "VARCHAR(16) DEFAULT NULL");
            addColumnIfMissing(conn, existingColumns, "mailbox_users", "display_name", "TEXT DEFAULT NULL");
            migrateDisplayNameColumnToText(conn, meta, catalog, schema, actualTableNames, existingIndexes, isMysqlDialect);
            backfillUserSearchColumns(conn);
            addColumnIfMissing(conn, existingColumns, "mailbox_mails", "cod_price", "DOUBLE NOT NULL DEFAULT 0");
            addColumnIfMissing(conn, existingColumns, "mailbox_mails", "cod_status",
                    "VARCHAR(16) NOT NULL DEFAULT 'NONE'");
            addColumnIfMissing(conn, existingColumns, "mailbox_mails", "cod_expires_at", "TIMESTAMP DEFAULT NULL");
            addColumnIfMissing(conn, existingColumns, "mailbox_mails", "cod_paid_at", "TIMESTAMP DEFAULT NULL");
            addColumnIfMissing(conn, existingColumns, "mailbox_templates", "cod_price", "DOUBLE NOT NULL DEFAULT 0");

            addIndexIfMissing(conn, meta, catalog, schema, actualTableNames, existingIndexes,
                    "mailbox_users", "idx_mailbox_users_status_type", "status, user_type");
            addIndexIfMissing(conn, meta, catalog, schema, actualTableNames, existingIndexes,
                    "mailbox_users", "idx_mailbox_users_status_address",
                    isMysqlDialect ? "status, address(255)" : "status, address");
            addIndexIfMissing(conn, meta, catalog, schema, actualTableNames, existingIndexes,
                    "mailbox_users", "idx_mailbox_users_display_name",
                    isMysqlDialect ? "display_name(255)" : "display_name");
            addIndexIfMissing(conn, meta, catalog, schema, actualTableNames, existingIndexes,
                    "mailbox_mail_metadata", "idx_mailbox_mail_metadata_key", "meta_key");
            addIndexIfMissing(conn, meta, catalog, schema, actualTableNames, existingIndexes,
                    "mailbox_mails", "idx_mailbox_mails_receiver_sent", "receiver, sentTime");
            addIndexIfMissing(conn, meta, catalog, schema, actualTableNames, existingIndexes,
                    "mailbox_mails", "idx_mailbox_mails_receiver_read_sent", "receiver, is_read, sentTime");
            addIndexIfMissing(conn, meta, catalog, schema, actualTableNames, existingIndexes,
                    "mailbox_mails", "idx_mailbox_mails_cod_pending", "cod_status, cod_expires_at");
            addIndexIfMissing(conn, meta, catalog, schema, actualTableNames, existingIndexes,
                    "mailbox_mail_attachments", "idx_mailbox_mail_attachments_mail_received", "mail_id, received");
            addIndexIfMissing(conn, meta, catalog, schema, actualTableNames, existingIndexes,
                    "mailbox_template_attachments", "idx_mailbox_template_attachments_template", "template_id");
            addIndexIfMissing(conn, meta, catalog, schema, actualTableNames, existingIndexes,
                    "mailbox_templates", "idx_mailbox_templates_sender", "sender");
            addIndexIfMissing(conn, meta, catalog, schema, actualTableNames, existingIndexes,
                    "mailbox_templates", "idx_mailbox_templates_auto_send", "auto_send");
            addIndexIfMissing(conn, meta, catalog, schema, actualTableNames, existingIndexes,
                    "mailbox_templates", "idx_mailbox_templates_title", "title");
            addIndexIfMissing(conn, meta, catalog, schema, actualTableNames, existingIndexes,
                    "mailbox_user_notifications", "idx_mailbox_user_notifications_user_sent", "user_id, sent_time");
            addIndexIfMissing(conn, meta, catalog, schema, actualTableNames, existingIndexes,
                    "mailbox_user_notifications", "idx_mailbox_user_notifications_mail", "mail_id");
            addIndexIfMissing(conn, meta, catalog, schema, actualTableNames, existingIndexes,
                    "mailbox_user_templates", "idx_mailbox_user_templates_template",
                    "template_id, interval_count, received_time");
            addIndexIfMissing(conn, meta, catalog, schema, actualTableNames, existingIndexes,
                    "mailbox_template_announcements", "idx_mailbox_announcements_template",
                    "template_id, announced_at");
            addIndexIfMissing(conn, meta, catalog, schema, actualTableNames, existingIndexes,
                    "mailbox_template_announcements", "idx_mailbox_announcements_active",
                    "cancelled_at, end_at");
            addIndexIfMissing(conn, meta, catalog, schema, actualTableNames, existingIndexes,
                    "mailbox_template_announcements", "idx_mailbox_announcements_announced",
                    "announced_at");
            addIndexIfMissing(conn, meta, catalog, schema, actualTableNames, existingIndexes,
                    "mailbox_announcement_attachments", "idx_mailbox_announcement_attachments_ann",
                    "announcement_id");
            addIndexIfMissing(conn, meta, catalog, schema, actualTableNames, existingIndexes,
                    "mailbox_user_announcements", "idx_mailbox_user_announcements_ann",
                    "announcement_id");

            getOrCreateUser(conn, SystemMailUser.SYSTEM_USER);
        } catch (SQLException e) {
            LOGGER.error("Failed to migrate/reload database", e);
            throw MailException.databaseError("Failed to reload database", e);
        }
    }

    private boolean hasNullPreviewItems(Connection conn, String tableName) throws SQLException {
        return Boolean.TRUE.equals(runner.query(conn,
                "SELECT 1 FROM " + tableName + " WHERE preview_item IS NULL LIMIT 1",
                ResultSet::next));
    }

    private void addIndexIfMissing(
            Connection conn,
            DatabaseMetaData meta,
            @Nullable String catalog,
            @Nullable String schema,
            Map<String, String> actualTableNames,
            Map<String, Set<String>> existingIndexes,
            String tableName,
            String indexName,
            String columnsSql) throws SQLException {
        String tableKey = tableName.toLowerCase(Locale.ROOT);
        Set<String> tableIndexes = existingIndexes.get(tableKey);
        if (tableIndexes == null) {
            String actualTableName = actualTableNames.getOrDefault(tableKey, tableName);
            tableIndexes = new HashSet<>();
            try (ResultSet rs = meta.getIndexInfo(catalog, schema, actualTableName, false, true)) {
                while (rs.next()) {
                    String idx = rs.getString("INDEX_NAME");
                    if (idx != null) {
                        tableIndexes.add(idx.toLowerCase(Locale.ROOT));
                    }
                }
            }
            existingIndexes.put(tableKey, tableIndexes);
        }
        String indexKey = indexName.toLowerCase(Locale.ROOT);
        if (!tableIndexes.contains(indexKey)) {
            runner.execute(conn, "CREATE INDEX " + indexName + " ON " + tableName + " (" + columnsSql + ")");
            tableIndexes.add(indexKey);
        }
    }

    private void addColumnIfMissing(
            Connection conn,
            Map<String, Set<String>> existingColumns,
            String tableName,
            String columnName,
            String columnDefinition) throws SQLException {
        String tableKey = tableName.toLowerCase(Locale.ROOT);
        String colKey = columnName.toLowerCase(Locale.ROOT);
        Set<String> cols = existingColumns.computeIfAbsent(tableKey, _ -> new HashSet<>());
        if (!cols.contains(colKey)) {
            runner.execute(conn, "ALTER TABLE " + tableName + " ADD COLUMN " + columnName + " " + columnDefinition);
            cols.add(colKey);
        }
    }

    private void dropColumnIfExists(
            Connection conn,
            Map<String, Set<String>> existingColumns,
            String tableName,
            String columnName) throws SQLException {
        String tableKey = tableName.toLowerCase(Locale.ROOT);
        String colKey = columnName.toLowerCase(Locale.ROOT);
        Set<String> cols = existingColumns.get(tableKey);
        if (cols != null && cols.remove(colKey)) {
            runner.execute(conn, "ALTER TABLE " + tableName + " DROP COLUMN " + columnName);
        }
    }

    public boolean isUserExists(UUID uuid) {
        try (Connection conn = getConnection()) {
            return Boolean.TRUE.equals(runner.query(conn,
                    "SELECT 1 FROM mailbox_users WHERE uuid = ? LIMIT 1",
                    ResultSet::next,
                    uuid.toString()));
        } catch (SQLException e) {
            LOGGER.error("Failed to check if user exists: {}", uuid, e);
            throw MailException.databaseError("Failed to check if user exists", e);
        }
    }

    private UUID sanitizeUUID(@Nullable UUID uuid) {
        return uuid == null ? SystemMailUser.SYSTEM_UUID : uuid;
    }

    public boolean createUser(MailUser user) {
        String userIdStr = user.id().toString();
        try (Connection conn = getConnection()) {
            boolean exists = Boolean.TRUE.equals(runner.query(conn,
                    "SELECT 1 FROM mailbox_users WHERE uuid = ? LIMIT 1",
                    ResultSet::next,
                    userIdStr));
            if (exists) {
                return false;
            }
            runner.execute(conn,
                    "INSERT INTO mailbox_users (uuid, user_data, address, status, user_type, display_name) VALUES (?, ?, ?, ?, ?, ?)",
                    userIdStr, userCodec.toJson(user), user.key().asMinimalString(), user.status().name(),
                    userTypeOf(user), normalizeDisplayName(user.name()));
            return true;
        } catch (SQLException e) {
            if (isConstraintViolation(e)) {
                return false;
            }
            LOGGER.error("Failed to create user: {}", user.id(), e);
            throw MailException.databaseError("Failed to create user", e);
        }
    }

    public boolean updateUser(MailUser user) {
        String userIdStr = user.id().toString();
        byte[] userData = userCodec.toJson(user);
        String address = user.key().asMinimalString();
        String userType = userTypeOf(user);
        String displayName = normalizeDisplayName(user.name());
        try (Connection conn = getConnection()) {
            int updated = runner.execute(conn,
                    "UPDATE mailbox_users SET user_data = ?, address = ?, user_type = ?, display_name = ? WHERE uuid = ?",
                    userData, address, userType, displayName, userIdStr);
            return updated > 0;
        } catch (SQLException e) {
            if (isConstraintViolation(e)) {
                // Address collision (e.g. player renamed to an address still held by an older record):
                // update user_data without breaking the unique address constraint.
                try (Connection conn = getConnection()) {
                    int updated = runner.execute(conn,
                            "UPDATE mailbox_users SET user_data = ?, user_type = ?, display_name = ? WHERE uuid = ?",
                            userData, userType, displayName, userIdStr);
                    return updated > 0;
                } catch (SQLException fallbackEx) {
                    LOGGER.error("Failed to update user profile fallback: {}", user.id(), fallbackEx);
                    throw MailException.databaseError("Failed to update user", fallbackEx);
                }
            }
            LOGGER.error("Failed to update user: {}", user.id(), e);
            throw MailException.databaseError("Failed to update user", e);
        }
    }

    public boolean setUserStatus(UUID uuid, UserStatus status) {
        Objects.requireNonNull(uuid, "uuid");
        Objects.requireNonNull(status, "status");
        try (Connection conn = getConnection()) {
            int updated = runner.execute(conn,
                    "UPDATE mailbox_users SET status = ? WHERE uuid = ?",
                    status.name(), uuid.toString());
            return updated > 0;
        } catch (SQLException e) {
            LOGGER.error("Failed to update user status for {}: {}", uuid, status, e);
            throw MailException.databaseError("Failed to update user status", e);
        }
    }

    public boolean deleteUser(UUID uuid) {
        Objects.requireNonNull(uuid, "uuid");
        String userIdStr = uuid.toString();
        try (Connection conn = getConnection()) {
            boolean originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                runner.execute(conn,
                        "DELETE FROM mailbox_mail_attachments WHERE mail_id IN (SELECT id FROM mailbox_mails WHERE receiver = ?)",
                        userIdStr);
                runner.execute(conn,
                        "DELETE FROM mailbox_mail_metadata WHERE mail_id IN (SELECT id FROM mailbox_mails WHERE receiver = ?)",
                        userIdStr);
                runner.execute(conn,
                        "DELETE FROM mailbox_user_notifications WHERE user_id = ? OR mail_id IN (SELECT id FROM mailbox_mails WHERE receiver = ?)",
                        userIdStr, userIdStr);
                runner.execute(conn,
                        "DELETE FROM mailbox_mails WHERE receiver = ?",
                        userIdStr);
                runner.execute(conn,
                        "UPDATE mailbox_mails SET sender = NULL WHERE sender = ?",
                        userIdStr);
                runner.execute(conn,
                        "DELETE FROM mailbox_user_templates WHERE user_id = ?",
                        userIdStr);
                runner.execute(conn,
                        "DELETE FROM mailbox_user_announcements WHERE user_id = ?",
                        userIdStr);
                runner.execute(conn,
                        "DELETE FROM mailbox_user_notification_preferences WHERE user_id = ?",
                        userIdStr);
                runner.execute(conn,
                        "UPDATE mailbox_templates SET sender = NULL, auto_send = ? WHERE sender = ?",
                        false, userIdStr);
                runner.execute(conn,
                        "UPDATE mailbox_template_announcements SET sender = NULL, cancelled_at = COALESCE(cancelled_at, ?) WHERE sender = ?",
                        Timestamp.from(LocalDateTime.now().atZone(ZoneId.systemDefault()).toInstant()),
                        userIdStr);
                int deleted = runner.execute(conn,
                        "DELETE FROM mailbox_users WHERE uuid = ?",
                        userIdStr);
                conn.commit();
                return deleted > 0;
            } catch (SQLException txEx) {
                try {
                    conn.rollback();
                } catch (SQLException rbEx) {
                    txEx.addSuppressed(rbEx);
                }
                throw txEx;
            } finally {
                try {
                    conn.setAutoCommit(originalAutoCommit);
                } catch (SQLException ignored) {
                }
            }
        } catch (SQLException e) {
            LOGGER.error("Failed to delete user: {}", uuid, e);
            throw MailException.databaseError("Failed to delete user", e);
        }
    }

    private static UserStatus parseUserStatus(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return UserStatus.ACTIVE;
        }
        try {
            return UserStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return UserStatus.ACTIVE;
        }
    }

    protected @Nullable <U extends MailUser> U readUser(ResultSet rs) throws SQLException {
        UUID uuid = UUID.fromString(rs.getString("uuid"));
        InputStream stream = rs.getBinaryStream("user_data");
        if (stream == null) {
            return null;
        }
        Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8);
        @Nullable
        Key key = Optional.ofNullable(rs.getString("address")).map(Key::key).orElse(null);
        UserStatus status = parseUserStatus(rs.getString("status"));
        return userCodec.readUser(uuid, reader, key, status);
    }

    public <U extends MailUser> U getOrCreateUser(U user) {
        try (Connection conn = getConnection()) {
            return getOrCreateUser(conn, user);
        } catch (SQLException e) {
            LOGGER.error("Failed to register/update user: {}", user.id(), e);
            throw MailException.databaseError("Failed to register user", e);
        }
    }

    private <U extends MailUser> U getOrCreateUser(Connection conn, U user) throws SQLException {
        String userIdStr = user.id().toString();
        byte[] userData = userCodec.toJson(user);
        String address = user.key().asMinimalString();
        String userType = userTypeOf(user);
        String displayName = normalizeDisplayName(user.name());
        int updated = runner.execute(conn,
                "UPDATE mailbox_users SET user_data = ?, address = ?, user_type = ?, display_name = ? WHERE uuid = ?",
                userData, address, userType, displayName, userIdStr);
        if (updated == 0) {
            try {
                runner.execute(conn,
                        "INSERT INTO mailbox_users (uuid, user_data, address, status, user_type, display_name) VALUES (?, ?, ?, ?, ?, ?)",
                        userIdStr, userData, address, user.status().name(), userType, displayName);
            } catch (SQLException insertEx) {
                if (isConstraintViolation(insertEx)) {
                    runner.execute(conn,
                            "UPDATE mailbox_users SET user_data = ?, address = ?, user_type = ?, display_name = ? WHERE uuid = ?",
                            userData, address, userType, displayName, userIdStr);
                } else {
                    throw insertEx;
                }
            }
        }
        return user;
    }

    public @Nullable <U extends MailUser> U getUser(@Nullable UUID uuid) {
        try (Connection conn = getConnection()) {
            return runner.query(conn, "SELECT * FROM mailbox_users WHERE uuid = ?", rs -> {
                if (rs.next()) {
                    return readUser(rs);
                }
                return null;
            }, sanitizeUUID(uuid).toString());
        } catch (SQLException e) {
            LOGGER.error("Failed to get user: {}", uuid, e);
            throw MailException.databaseError("Failed to get user", e);
        }
    }

    public @Nullable <U extends MailUser> U getUserByAddress(Key address) {
        try (Connection conn = getConnection()) {
            return runner.query(conn, "SELECT * FROM mailbox_users WHERE address = ?", rs -> {
                if (rs.next()) {
                    return readUser(rs);
                }
                return null;
            }, address.asMinimalString());
        } catch (SQLException e) {
            LOGGER.error("Failed to get user by address: {}", address, e);
            throw MailException.databaseError("Failed to get user by address", e);
        }
    }

    public List<MailUser> getAllUsers() {
        try (Connection conn = getConnection()) {
            return runner.query(conn, "SELECT * FROM mailbox_users", rs -> {
                List<MailUser> users = new ArrayList<>();
                while (rs.next()) {
                    MailUser user = readUser(rs);
                    if (user != null) {
                        users.add(user);
                    }
                }
                return users;
            });
        } catch (SQLException e) {
            LOGGER.error("Failed to get all users", e);
            throw MailException.databaseError("Failed to get all users", e);
        }
    }

    public int countActivePlayerUsers() {
        try (Connection conn = getConnection()) {
            Integer count = runner.query(conn,
                    """
                    SELECT COUNT(*) FROM mailbox_users
                    WHERE status = 'ACTIVE'
                      AND user_data IS NOT NULL
                      AND address IS NOT NULL
                      AND (address NOT LIKE '%:%' OR address LIKE 'minecraft:%')
                    """,
                    rs -> rs.next() ? rs.getInt(1) : 0);
            return count == null ? 0 : count;
        } catch (SQLException e) {
            LOGGER.error("Failed to count active player users", e);
            throw MailException.databaseError("Failed to count active player users", e);
        }
    }

    public List<PlayerUser> getUndeliveredActivePlayerUsers(
            UUID announcementId,
            @Nullable UUID afterUserId,
            int limit) {
        int safeLimit = Math.max(1, limit);
        String annIdStr = announcementId.toString();
        String sql;
        Object[] params;
        if (afterUserId != null) {
            sql = """
                    SELECT u.* FROM mailbox_users u
                    WHERE u.status = 'ACTIVE'
                      AND u.user_data IS NOT NULL
                      AND u.address IS NOT NULL
                      AND (u.address NOT LIKE '%:%' OR u.address LIKE 'minecraft:%')
                      AND NOT EXISTS (
                          SELECT 1 FROM mailbox_user_announcements ua
                          WHERE ua.user_id = u.uuid AND ua.announcement_id = ?
                      )
                      AND u.uuid > ?
                    ORDER BY u.uuid ASC
                    LIMIT ?
                    """;
            params = new Object[] { annIdStr, afterUserId.toString(), safeLimit };
        } else {
            sql = """
                    SELECT u.* FROM mailbox_users u
                    WHERE u.status = 'ACTIVE'
                      AND u.user_data IS NOT NULL
                      AND u.address IS NOT NULL
                      AND (u.address NOT LIKE '%:%' OR u.address LIKE 'minecraft:%')
                      AND NOT EXISTS (
                          SELECT 1 FROM mailbox_user_announcements ua
                          WHERE ua.user_id = u.uuid AND ua.announcement_id = ?
                      )
                    ORDER BY u.uuid ASC
                    LIMIT ?
                    """;
            params = new Object[] { annIdStr, safeLimit };
        }
        try (Connection conn = getConnection()) {
            return runner.query(conn, sql, rs -> {
                List<PlayerUser> users = new ArrayList<>();
                while (rs.next()) {
                    MailUser user = readUser(rs);
                    if (user instanceof PlayerUser player && player.isActive()) {
                        users.add(player);
                    }
                }
                return users;
            }, params);
        } catch (SQLException e) {
            LOGGER.error("Failed to query undelivered active player users for announcement {}", announcementId, e);
            throw MailException.databaseError("Failed to query undelivered active player users", e);
        }
    }

    public Map<UUID, MailUser> getUsersByIds(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        try (Connection conn = getConnection()) {
            return loadUsersByIds(conn, ids);
        } catch (SQLException e) {
            LOGGER.error("Failed to batch load users", e);
            throw MailException.databaseError("Failed to batch load users", e);
        }
    }

    public Set<UUID> getActivePlayerUserIds(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Set.of();
        }
        List<UUID> uniqueIds = ids.stream().distinct().toList();
        try (Connection conn = getConnection()) {
            Set<UUID> result = new HashSet<>(uniqueIds.size());
            for (List<UUID> chunk : partition(uniqueIds, IN_CLAUSE_CHUNK_SIZE)) {
                Object[] params = chunk.stream().map(UUID::toString).toArray();
                runner.query(conn,
                        "SELECT uuid FROM mailbox_users WHERE status = 'ACTIVE' "
                                + "AND address IS NOT NULL "
                                + "AND (address LIKE 'minecraft:%' OR address NOT LIKE '%:%') "
                                + "AND uuid IN (" + placeholders(chunk.size()) + ")",
                        rs -> {
                            while (rs.next()) {
                                result.add(UUID.fromString(rs.getString("uuid")));
                            }
                            return null;
                        },
                        params);
            }
            return result;
        } catch (SQLException e) {
            LOGGER.error("Failed to load active player user IDs", e);
            throw MailException.databaseError("Failed to load active player user IDs", e);
        }
    }

    protected Map<UUID, MailUser> loadUsersByIds(Connection conn, Collection<UUID> ids) throws SQLException {
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<UUID> uniqueIds = ids.stream().distinct().toList();
        Map<UUID, MailUser> result = new HashMap<>(uniqueIds.size());
        for (List<UUID> chunk : partition(uniqueIds, IN_CLAUSE_CHUNK_SIZE)) {
            Object[] params = chunk.stream().map(UUID::toString).toArray();
            runner.query(conn,
                    "SELECT * FROM mailbox_users WHERE uuid IN (" + placeholders(chunk.size()) + ")",
                    rs -> {
                        while (rs.next()) {
                            MailUser user = readUser(rs);
                            if (user != null) {
                                result.put(user.id(), user);
                            }
                        }
                        return null;
                    },
                    params);
        }
        return result;
    }

    @SuppressWarnings("PatternValidation")
    public List<Key> getAllUserAddresses() {
        try (Connection conn = getConnection()) {
            return runner.query(conn, "SELECT address FROM mailbox_users WHERE address IS NOT NULL AND status = 'ACTIVE'", rs -> {
                List<Key> addresses = new ArrayList<>();
                while (rs.next()) {
                    String raw = rs.getString("address");
                    if (raw != null && !raw.isBlank() && Key.parseable(raw)) {
                        addresses.add(Key.key(raw));
                    }
                }
                return addresses;
            });
        } catch (SQLException e) {
            LOGGER.error("Failed to get all user addresses", e);
            throw MailException.databaseError("Failed to get all user addresses", e);
        }
    }
    private void backfillUserSearchColumns(Connection conn) throws SQLException {
        List<Object[]> updates = runner.query(conn,
                "SELECT uuid, user_data, address, status FROM mailbox_users WHERE user_type IS NULL OR display_name IS NULL",
                rs -> {
                    List<Object[]> rows = new ArrayList<>();
                    while (rs.next()) {
                        String uuidStr = rs.getString("uuid");
                        try {
                            MailUser user = readUser(rs);
                            if (user != null) {
                                rows.add(new Object[] {
                                        userTypeOf(user),
                                        normalizeDisplayName(user.name()),
                                        uuidStr
                                });
                            }
                        } catch (RuntimeException e) {
                            LOGGER.warn("Skipping corrupted user row {} during search column backfill", uuidStr, e);
                        }
                    }
                    return rows;
                });
        for (Object[] row : updates) {
            runner.execute(conn,
                    "UPDATE mailbox_users SET user_type = COALESCE(user_type, ?), display_name = COALESCE(display_name, ?) "
                            + "WHERE uuid = ? AND (user_type IS NULL OR display_name IS NULL)",
                    row[0], row[1], row[2]);
        }
    }

    private static boolean isMySqlDialect(DatabaseMetaData meta) throws SQLException {
        String productName = meta.getDatabaseProductName();
        if (productName == null) {
            return false;
        }
        String lower = productName.toLowerCase(Locale.ROOT);
        return lower.contains("mysql") || lower.contains("mariadb");
    }

    private void migrateDisplayNameColumnToText(
            Connection conn,
            DatabaseMetaData meta,
            @Nullable String catalog,
            @Nullable String schema,
            Map<String, String> actualTableNames,
            Map<String, Set<String>> existingIndexes,
            boolean isMysqlDialect) throws SQLException {
        String actualTableName = actualTableNames.getOrDefault("mailbox_users", "mailbox_users");
        boolean needsWidening = false;
        try (ResultSet cols = meta.getColumns(catalog, schema, actualTableName, null)) {
            while (cols.next()) {
                String colName = cols.getString("COLUMN_NAME");
                if (colName != null && colName.equalsIgnoreCase("display_name")) {
                    int colSize = cols.getInt("COLUMN_SIZE");
                    if (colSize > 0 && colSize < 65535) {
                        needsWidening = true;
                    }
                    break;
                }
            }
        }
        if (!needsWidening) {
            return;
        }
        if (isMysqlDialect) {
            Set<String> tableIndexes = existingIndexes.computeIfAbsent("mailbox_users", _ -> new HashSet<>());
            if (tableIndexes.isEmpty()) {
                try (ResultSet rs = meta.getIndexInfo(catalog, schema, actualTableName, false, true)) {
                    while (rs.next()) {
                        String idx = rs.getString("INDEX_NAME");
                        if (idx != null) {
                            tableIndexes.add(idx.toLowerCase(Locale.ROOT));
                        }
                    }
                }
            }
            if (tableIndexes.remove("idx_mailbox_users_display_name")) {
                runner.execute(conn, "DROP INDEX idx_mailbox_users_display_name ON mailbox_users");
            }
            runner.execute(conn, "ALTER TABLE mailbox_users MODIFY COLUMN display_name TEXT DEFAULT NULL");
        } else {
            runner.execute(conn, "ALTER TABLE mailbox_users ALTER COLUMN display_name TEXT DEFAULT NULL");
        }
        runner.execute(conn, "UPDATE mailbox_users SET display_name = NULL WHERE LENGTH(display_name) >= 255");
    }

    private static String userTypeOf(MailUser user) {
        if (user instanceof PlayerUser) {
            return "PLAYER";
        }
        if (user instanceof PluginUser) {
            return "PLUGIN";
        }
        return "SYSTEM";
    }

    private static String normalizeDisplayName(@Nullable String name) {
        return name == null ? "" : name;
    }

    public List<MailUser> queryUsers(UserQuery query) {
        Objects.requireNonNull(query, "query");
        SqlCriteria criteria = buildUserCriteria(query);
        String orderBy = userOrderByClause(query.sort());
        String sql = "SELECT * FROM mailbox_users WHERE " + criteria.whereClause() + " "
                + orderBy + " LIMIT ? OFFSET ?";

        List<Object> params = new ArrayList<>(criteria.params());
        params.add(query.pageSize());
        params.add(query.offset());

        try (Connection conn = getConnection()) {
            return runner.query(conn, sql, rs -> {
                List<MailUser> users = new ArrayList<>();
                while (rs.next()) {
                    MailUser user = readUser(rs);
                    if (user != null) {
                        users.add(user);
                    }
                }
                return users;
            }, params.toArray());
        } catch (SQLException e) {
            LOGGER.error("Failed to query users: {}", query, e);
            throw MailException.databaseError("Failed to query users", e);
        }
    }

    public long countUsers(UserQuery query) {
        Objects.requireNonNull(query, "query");
        SqlCriteria criteria = buildUserCriteria(query);
        String sql = "SELECT COUNT(*) FROM mailbox_users WHERE " + criteria.whereClause();
        try (Connection conn = getConnection()) {
            Long count = runner.query(conn, sql, rs -> rs.next() ? rs.getLong(1) : 0L, criteria.params().toArray());
            return count == null ? 0L : count;
        } catch (SQLException e) {
            LOGGER.error("Failed to count users: {}", query, e);
            throw MailException.databaseError("Failed to count users", e);
        }
    }

    public List<Key> searchUserAddresses(@Nullable String prefix, int limit) {
        return searchUserAddresses(prefix, limit, null);
    }

    @SuppressWarnings("PatternValidation")
    public List<Key> searchUserAddresses(@Nullable String prefix, int limit, @Nullable String afterAddress) {
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be >= 1: " + limit);
        }
        String normalized = prefix == null ? "" : prefix.trim().toLowerCase(Locale.ROOT);
        String normalizedCursor = afterAddress == null ? "" : afterAddress.trim().toLowerCase(Locale.ROOT);
        StringBuilder sql = new StringBuilder(
                "SELECT address FROM mailbox_users WHERE address IS NOT NULL AND status = 'ACTIVE'");
        List<Object> params = new ArrayList<>();
        if (!normalized.isEmpty()) {
            String mcPrefix = Key.MINECRAFT_NAMESPACE + ":";
            if (normalized.startsWith(mcPrefix)) {
                String valuePrefix = normalized.substring(mcPrefix.length());
                sql.append(" AND address NOT LIKE '%:%'");
                if (!valuePrefix.isEmpty()) {
                    sql.append(" AND address LIKE ? ESCAPE '!'");
                    params.add(escapeLike(valuePrefix) + "%");
                }
            } else {
                sql.append(" AND address LIKE ? ESCAPE '!'");
                params.add(escapeLike(normalized) + "%");
            }
        }
        if (!normalizedCursor.isEmpty()) {
            sql.append(" AND address > ?");
            params.add(normalizedCursor);
        }
        sql.append(" ORDER BY status ASC, address ASC LIMIT ?");
        params.add(limit);

        try (Connection conn = getConnection()) {
            return runner.query(conn, sql.toString(), rs -> {
                List<Key> addresses = new ArrayList<>();
                while (rs.next()) {
                    String raw = rs.getString("address");
                    if (raw != null && !raw.isBlank() && Key.parseable(raw)) {
                        addresses.add(Key.key(raw));
                    }
                }
                return addresses;
            }, params.toArray());
        } catch (SQLException e) {
            LOGGER.error("Failed to search user addresses with prefix '{}'", prefix, e);
            throw MailException.databaseError("Failed to search user addresses", e);
        }
    }

    private SqlCriteria buildUserCriteria(UserQuery query) {
        StringBuilder where = new StringBuilder("1 = 1");
        List<Object> params = new ArrayList<>();

        switch (query.statusFilter()) {
            case ACTIVE -> where.append(" AND status = 'ACTIVE'");
            case DISABLED -> where.append(" AND status = 'DISABLED'");
            case ALL -> {
            }
        }

        switch (query.userTypeFilter()) {
            case PLAYER -> where.append(" AND user_type = 'PLAYER'");
            case PLUGIN -> where.append(" AND user_type = 'PLUGIN'");
            case SYSTEM -> where.append(" AND user_type = 'SYSTEM'");
            case ALL -> {
            }
        }

        String namespace = query.namespace();
        if (namespace != null) {
            if (Key.MINECRAFT_NAMESPACE.equals(namespace)) {
                where.append(" AND address IS NOT NULL AND address NOT LIKE '%:%'");
            } else {
                where.append(" AND LOWER(COALESCE(address, '')) LIKE ? ESCAPE '!'");
                params.add(escapeLike(namespace) + ":%");
            }
        }

        String searchText = query.searchText();
        if (searchText != null) {
            String escaped = escapeLike(searchText.toLowerCase(Locale.ROOT));
            String pattern = "%" + escaped + "%";
            where.append(" AND (LOWER(COALESCE(address, '')) LIKE ? ESCAPE '!'")
                    .append(" OR LOWER(COALESCE(display_name, '')) LIKE ? ESCAPE '!'")
                    .append(" OR (address IS NOT NULL AND address NOT LIKE '%:%' AND CONCAT('minecraft:', LOWER(address)) LIKE ? ESCAPE '!'))");
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
        }

        return new SqlCriteria(where.toString(), params);
    }

    private static String userOrderByClause(UserQuery.UserSort sort) {
        return switch (sort) {
            case NAME_ASC -> "ORDER BY LOWER(COALESCE(display_name, '')) ASC, uuid ASC";
            case NAME_DESC -> "ORDER BY LOWER(COALESCE(display_name, '')) DESC, uuid ASC";
            case ADDRESS_ASC -> "ORDER BY LOWER(COALESCE(address, '')) ASC, uuid ASC";
            case ADDRESS_DESC -> "ORDER BY LOWER(COALESCE(address, '')) DESC, uuid ASC";
        };
    }


    private static @Nullable UUID parseNullableUuid(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return UUID.fromString(raw);
    }

    protected List<StoredMail> getMailsSync(MailUser user, TriState read, int limit, int offset) {
        try (Connection conn = getConnection()) {
            String sql = read != TriState.NOT_SET
                    ? "SELECT * FROM mailbox_mails WHERE receiver = ? AND is_read = ? ORDER BY sentTime DESC LIMIT ? OFFSET ?"
                    : "SELECT * FROM mailbox_mails WHERE receiver = ? ORDER BY sentTime DESC LIMIT ? OFFSET ?";
            Object[] params = read != TriState.NOT_SET
                    ? new Object[] { user.id().toString(), read.toBoolean(), limit, offset }
                    : new Object[] { user.id().toString(), limit, offset };

            List<StoredMail> loaded = loadMails(conn, sql, user, params);
            return loaded;
        } catch (SQLException e) {
            LOGGER.error("Failed to get mails for user: {}", user.id(), e);
            throw MailException.databaseError("Failed to get mails", e);
        }
    }

    private static String orderByClause(MailSort sort) {
        return switch (sort) {
            case NEWEST_FIRST -> "ORDER BY m.sentTime DESC, m.id ASC";
            case OLDEST_FIRST -> "ORDER BY m.sentTime ASC, m.id ASC";
            case UNREAD_FIRST -> "ORDER BY m.is_read ASC, m.sentTime DESC, m.id ASC";
        };
    }

    public List<StoredMail> queryMails(MailUser owner, MailQuery query) {
        SqlCriteria criteria = buildInboxCriteria(owner, query);
        String orderBy = orderByClause(query.sort());
        String sql = "SELECT m.* FROM mailbox_mails m "
                + "LEFT JOIN mailbox_users u ON m.sender = u.uuid "
                + "WHERE " + criteria.whereClause() + " "
                + orderBy + " LIMIT ? OFFSET ?";

        List<Object> params = new ArrayList<>(criteria.params());
        params.add(query.pageSize());
        params.add((query.page() - 1) * query.pageSize());

        try (Connection conn = getConnection()) {
            return loadMails(conn, sql, owner, params.toArray());
        } catch (SQLException e) {
            LOGGER.error("Failed to query mails for owner: {}", owner.id(), e);
            throw MailException.databaseError("Failed to query mails", e);
        }
    }

    public long countMails(MailUser owner, MailQuery query) {
        SqlCriteria criteria = buildInboxCriteria(owner, query);
        String sql = "SELECT COUNT(*) FROM mailbox_mails m "
                + "LEFT JOIN mailbox_users u ON m.sender = u.uuid "
                + "WHERE " + criteria.whereClause();
        try (Connection conn = getConnection()) {
            Long count = runner.query(conn, sql, rs -> rs.next() ? rs.getLong(1) : 0L, criteria.params().toArray());
            return count == null ? 0L : count;
        } catch (SQLException e) {
            LOGGER.error("Failed to count mails by query for owner: {}", owner.id(), e);
            throw MailException.databaseError("Failed to count mails", e);
        }
    }

    private record SqlCriteria(String whereClause, List<Object> params) {
    }

    private SqlCriteria buildInboxCriteria(MailUser owner, MailQuery query) {
        StringBuilder where = new StringBuilder("m.receiver = ?");
        List<Object> params = new ArrayList<>();
        params.add(owner.id().toString());

        String searchText = query.searchText();
        if (searchText != null && !searchText.isBlank()) {
            String escaped = escapeLike(searchText.toLowerCase(Locale.ROOT));
            String pattern = "%" + escaped + "%";
            where.append(
                    " AND (LOWER(m.title) LIKE ? ESCAPE '!' OR LOWER(m.content) LIKE ? ESCAPE '!' OR LOWER(COALESCE(u.address, '')) LIKE ? ESCAPE '!')");
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
        }

        if (query.readFilter() == ReadFilter.UNREAD) {
            where.append(" AND m.is_read = FALSE");
        } else if (query.readFilter() == ReadFilter.READ) {
            where.append(" AND m.is_read = TRUE");
        }

        if (query.attachmentFilter() == AttachmentFilter.HAS_UNCLAIMED) {
            where.append("""
                     AND m.cod_status IN ('NONE', 'PAID')
                     AND EXISTS (
                        SELECT 1 FROM mailbox_mail_attachments a
                        WHERE a.mail_id = m.id
                          AND a.received = FALSE
                          AND (
                              a.expire_duration IS NULL
                              OR a.expire_duration <= 0
                              OR a.receive_time IS NULL
                              OR TIMESTAMPADD(SECOND, a.expire_duration, a.receive_time) > ?
                          )
                    )""");
            params.add(Timestamp.valueOf(LocalDateTime.now()));
        } else if (query.attachmentFilter() == AttachmentFilter.NONE) {
            where.append(" AND NOT EXISTS (SELECT 1 FROM mailbox_mail_attachments a WHERE a.mail_id = m.id)");
        }

        switch (query.codFilter()) {
            case PENDING -> where.append(" AND m.cod_status = 'PENDING'");
            case PAID -> where.append(" AND m.cod_status = 'PAID'");
            case COD_ONLY -> where.append(" AND m.cod_status <> 'NONE'");
            case NON_COD -> where.append(" AND m.cod_status = 'NONE'");
            case ALL -> {
            }
        }

        appendMetadataFilters(where, params, query.metadataFilters());

        return new SqlCriteria(where.toString(), params);
    }

    private static void appendMetadataFilters(
            StringBuilder where,
            List<Object> params,
            List<MetadataFilter> filters) {
        for (MetadataFilter filter : filters) {
            if (filter.isKeyPresenceOnly()) {
                where.append(
                        " AND EXISTS (SELECT 1 FROM mailbox_mail_metadata mm WHERE mm.mail_id = m.id AND mm.meta_key = ?)");
                params.add(filter.key().asString());
            } else {
                where.append(
                        " AND EXISTS (SELECT 1 FROM mailbox_mail_metadata mm WHERE mm.mail_id = m.id AND mm.meta_key = ? AND mm.meta_value = ?)");
                params.add(filter.key().asString());
                params.add(Objects.requireNonNull(filter.value()));
            }
        }
    }

    private static String escapeLike(String raw) {
        return raw
                .replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
    }

    private static CodStatus parseCodStatus(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return CodStatus.NONE;
        }
        try {
            return CodStatus.valueOf(raw.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return CodStatus.NONE;
        }
    }

    private record RawMailRow(
            UUID id,
            UUID senderId,
            UUID receiverId,
            String title,
            String content,
            boolean isRead,
            LocalDateTime sentTime,
            double codPrice,
            CodStatus codStatus,
            @Nullable LocalDateTime codExpiresAt,
            @Nullable LocalDateTime codPaidAt) {
    }

    private List<StoredMail> loadMails(
            Connection conn,
            String sql,
            @Nullable MailUser knownReceiver,
            Object... params) throws SQLException {
        List<StoredMail> loaded = runner.query(conn, sql, rs -> readMailRows(conn, rs, knownReceiver), params);
        if (loaded == null || loaded.isEmpty()) {
            return List.of();
        }
        return attachBatch(conn, loaded);
    }

    private List<StoredMail> readMailRows(Connection conn, ResultSet rs, @Nullable MailUser knownReceiver)
            throws SQLException {
        List<RawMailRow> rawRows = new ArrayList<>();
        Set<UUID> missingUserIds = new LinkedHashSet<>();
        Map<UUID, MailUser> userCache = new HashMap<>();
        if (knownReceiver != null) {
            userCache.put(knownReceiver.id(), knownReceiver);
        }

        while (rs.next()) {
            UUID id = UUID.fromString(rs.getString("id"));
            UUID senderId = sanitizeUUID(parseNullableUuid(rs.getString("sender")));
            UUID receiverId = UUID.fromString(rs.getString("receiver"));
            if (!userCache.containsKey(senderId)) {
                missingUserIds.add(senderId);
            }
            if (!userCache.containsKey(receiverId)) {
                missingUserIds.add(receiverId);
            }
            String title = rs.getString("title");
            String content = rs.getString("content");
            boolean isRead = rs.getBoolean("is_read");
            LocalDateTime sentTime = rs.getTimestamp("sentTime").toLocalDateTime();
            double codPrice = rs.getDouble("cod_price");
            CodStatus codStatus = parseCodStatus(rs.getString("cod_status"));
            @Nullable
            LocalDateTime codExpiresAt = Optional.ofNullable(rs.getTimestamp("cod_expires_at"))
                    .map(Timestamp::toLocalDateTime)
                    .orElse(null);
            @Nullable
            LocalDateTime codPaidAt = Optional.ofNullable(rs.getTimestamp("cod_paid_at"))
                    .map(Timestamp::toLocalDateTime)
                    .orElse(null);
            rawRows.add(new RawMailRow(id, senderId, receiverId, title, content, isRead, sentTime,
                    codPrice, codStatus, codExpiresAt, codPaidAt));
        }

        if (rawRows.isEmpty()) {
            return List.of();
        }

        if (!missingUserIds.isEmpty()) {
            userCache.putAll(loadUsersByIds(conn, missingUserIds));
        }

        List<StoredMail> mails = new ArrayList<>(rawRows.size());
        for (RawMailRow row : rawRows) {
            MailUser sender = userCache.getOrDefault(row.senderId(), SystemMailUser.SYSTEM_USER);
            MailUser receiver = userCache.getOrDefault(row.receiverId(), SystemMailUser.SYSTEM_USER);
            mails.add(new StoredMail(row.id(), sender, receiver, row.title(), row.content(), List.of(),
                    row.isRead(), row.sentTime(), row.codPrice(), row.codStatus(),
                    row.codExpiresAt(), row.codPaidAt(), MailMetadata.empty()));
        }
        return mails;
    }

    private List<StoredMail> attachBatch(Connection conn, List<StoredMail> mails) throws SQLException {
        if (mails.isEmpty()) {
            return mails;
        }
        List<UUID> ids = mails.stream().map(StoredMail::id).toList();
        Map<UUID, List<StoredAttachment>> batch = loadAttachmentsBatch(
                conn, "mailbox_mail_attachments", "mail_id", ids, true);
        Map<UUID, MailMetadata> metadataBatch = loadMetadataBatch(
                conn, "mailbox_mail_metadata", "mail_id", ids);
        List<StoredMail> enriched = new ArrayList<>(mails.size());
        for (StoredMail mail : mails) {
            enriched.add(new StoredMail(
                    mail.id(),
                    mail.sender(),
                    mail.receiver(),
                    mail.subject(),
                    mail.content(),
                    batch.getOrDefault(mail.id(), List.of()),
                    mail.read(),
                    mail.sentAt(),
                    mail.codPrice(),
                    mail.codStatus(),
                    mail.codExpiresAt(),
                    mail.codPaidAt(),
                    metadataBatch.getOrDefault(mail.id(), MailMetadata.empty())));
        }
        return enriched;
    }

    public int countMails(MailUser user, TriState read) {
        try (Connection conn = getConnection()) {
            if (read != TriState.NOT_SET) {
                Integer count = runner.query(conn,
                        "SELECT COUNT(*) FROM mailbox_mails WHERE receiver = ? AND is_read = ?",
                        rs -> rs.next() ? rs.getInt(1) : 0, user.id().toString(), read.toBoolean());
                return count == null ? 0 : count;
            } else {
                Integer count = runner.query(conn, "SELECT COUNT(*) FROM mailbox_mails WHERE receiver = ?",
                        rs -> rs.next() ? rs.getInt(1) : 0, user.id().toString());
                return count == null ? 0 : count;
            }
        } catch (SQLException e) {
            LOGGER.error("Failed to count mails for user: {}", user.id(), e);
            throw MailException.databaseError("Failed to count mails", e);
        }
    }

    public Optional<StoredMail> getMail(UUID id) {
        try (Connection conn = getConnection()) {
            List<StoredMail> rows = loadMails(conn, "SELECT * FROM mailbox_mails WHERE id = ?", null, id.toString());
            if (rows.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(rows.getFirst());
        } catch (SQLException e) {
            LOGGER.error("Failed to get mail: {}", id, e);
            throw MailException.databaseError("Failed to get mail", e);
        }
    }

    public List<StoredMail> getMailsByIds(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        try (Connection conn = getConnection()) {
            return getMailsByIds(conn, ids);
        } catch (SQLException e) {
            LOGGER.error("Failed to get mails by ids", e);
            throw MailException.databaseError("Failed to get mails by ids", e);
        }
    }

    private List<StoredMail> getMailsByIds(Connection conn, Collection<UUID> ids) throws SQLException {
        if (ids.isEmpty()) {
            return List.of();
        }
        List<UUID> uniqueIds = ids.stream().distinct().toList();
        List<StoredMail> allMails = new ArrayList<>(uniqueIds.size());
        for (List<UUID> chunk : partition(uniqueIds, IN_CLAUSE_CHUNK_SIZE)) {
            Object[] params = chunk.stream().map(UUID::toString).toArray();
            allMails.addAll(loadMails(
                    conn,
                    "SELECT * FROM mailbox_mails WHERE id IN (" + placeholders(chunk.size()) + ")",
                    null,
                    params));
        }
        return allMails;
    }

    public void createMail(StoredMail mail) {
        try {
            runInTransaction(conn -> createMailInTx(conn, mail));
        } catch (SQLException e) {
            LOGGER.error("Failed to create mail: {}", mail.id(), e);
            throw MailException.databaseError("Failed to create mail", e);
        }
    }

    private void createMailInTx(Connection conn, StoredMail mail) throws SQLException {
        runner.execute(conn,
                "INSERT INTO mailbox_mails (id, sender, receiver, title, content, is_read, sentTime, cod_price, cod_status, cod_expires_at, cod_paid_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                mail.id().toString(), mail.sender().id().toString(), mail.receiver().id().toString(),
                mail.subject(), mail.content(), mail.read(), Timestamp.valueOf(mail.sentAt()),
                mail.codPrice(), mail.codStatus().name(),
                Optional.ofNullable(mail.codExpiresAt()).map(Timestamp::valueOf).orElse(null),
                Optional.ofNullable(mail.codPaidAt()).map(Timestamp::valueOf).orElse(null));
        insertMetadataRows(conn, "mailbox_mail_metadata", "mail_id", mail.id(), mail.metadata());
        insertMailAttachmentsBatch(conn, mail, mail.attachments());
        createUserNotification(conn, mail.receiver(), mail);
    }

    public void updateMail(StoredMail mail) {
        try {
            runInTransaction(conn -> {
                runner.execute(conn,
                        "UPDATE mailbox_mails SET sender = ?, receiver = ?, title = ?, content = ?, is_read = ?, sentTime = ?, cod_price = ?, cod_status = ?, cod_expires_at = ?, cod_paid_at = ? WHERE id = ?",
                        mail.sender().id().toString(), mail.receiver().id().toString(), mail.subject(), mail.content(),
                        mail.read(), Timestamp.valueOf(mail.sentAt()),
                        mail.codPrice(), mail.codStatus().name(),
                        Optional.ofNullable(mail.codExpiresAt()).map(Timestamp::valueOf).orElse(null),
                        Optional.ofNullable(mail.codPaidAt()).map(Timestamp::valueOf).orElse(null),
                        mail.id().toString());
                updateMailAttachmentsBatch(conn, mail.id(), mail.attachments());
            });
        } catch (SQLException e) {
            LOGGER.error("Failed to update mail: {}", mail.id(), e);
            throw MailException.databaseError("Failed to update mail", e);
        }
    }

    public int markMailsRead(Collection<UUID> ids, boolean read) {
        if (ids.isEmpty()) {
            return 0;
        }
        List<UUID> uniqueIds = ids.stream().distinct().toList();
        try {
            if (uniqueIds.size() <= IN_CLAUSE_CHUNK_SIZE) {
                try (Connection conn = getConnection()) {
                    return executeMarkMailsReadChunk(conn, uniqueIds, read);
                }
            }
            return supplyInTransaction(conn -> {
                int totalUpdated = 0;
                for (List<UUID> chunk : partition(uniqueIds, IN_CLAUSE_CHUNK_SIZE)) {
                    totalUpdated += executeMarkMailsReadChunk(conn, chunk, read);
                }
                return totalUpdated;
            });
        } catch (SQLException e) {
            LOGGER.error("Failed to mark mails read state", e);
            throw MailException.databaseError("Failed to mark mails read state", e);
        }
    }

    private int executeMarkMailsReadChunk(Connection conn, List<UUID> chunk, boolean read) throws SQLException {
        Object[] params = new Object[chunk.size() + 1];
        params[0] = read;
        for (int i = 0; i < chunk.size(); i++) {
            params[i + 1] = chunk.get(i).toString();
        }
        return runner.execute(conn,
                "UPDATE mailbox_mails SET is_read = ? WHERE id IN (" + placeholders(chunk.size()) + ")",
                params);
    }

    public void deleteMail(UUID mailId) {
        deleteMails(List.of(mailId));
    }

    public int deleteMails(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return 0;
        }
        List<UUID> uniqueIds = ids.stream().distinct().toList();
        try {
            return supplyInTransaction(conn -> {
                int totalDeleted = 0;
                for (List<UUID> chunk : partition(uniqueIds, IN_CLAUSE_CHUNK_SIZE)) {
                    String inClause = placeholders(chunk.size());
                    Object[] params = chunk.stream().map(UUID::toString).toArray();
                    runner.execute(conn, "DELETE FROM mailbox_mail_attachments WHERE mail_id IN (" + inClause + ")",
                            params);
                    runner.execute(conn, "DELETE FROM mailbox_user_notifications WHERE mail_id IN (" + inClause + ")",
                            params);
                    runner.execute(conn, "DELETE FROM mailbox_mail_metadata WHERE mail_id IN (" + inClause + ")",
                            params);
                    totalDeleted += runner.execute(conn, "DELETE FROM mailbox_mails WHERE id IN (" + inClause + ")",
                            params);
                }
                return totalDeleted;
            });
        } catch (SQLException e) {
            LOGGER.error("Failed to delete mails", e);
            throw MailException.databaseError("Failed to delete mails", e);
        }
    }

    public void createMailTemplate(StoredMailTemplate template) {
        try {
            runInTransaction(conn -> {
                runner.execute(conn,
                        "INSERT INTO mailbox_templates (id, title, content, auto_send, sender, start_time, end_time, send_interval, permission, cod_price) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        template.id().toString(), template.subject(), template.content(), template.autoSend(),
                        template.sender().id().toString(),
                        Optional.ofNullable(template.startTime()).map(Timestamp::valueOf).orElse(null),
                        Optional.ofNullable(template.endTime()).map(Timestamp::valueOf).orElse(null),
                        Optional.ofNullable(template.interval()).map(Duration::getSeconds).orElse(0L),
                        template.permission(),
                        template.codPrice());
                insertMetadataRows(conn, "mailbox_template_metadata", "template_id", template.id(),
                        template.metadata());
                insertTemplateAttachmentsBatch(conn, template, template.attachments());
            });
        } catch (SQLException e) {
            LOGGER.error("Failed to create mail template: {}", template.id(), e);
            throw MailException.databaseError("Failed to create mail template", e);
        }
    }

    public void updateMailTemplate(StoredMailTemplate template) {
        try {
            runInTransaction(conn -> {
                Set<String> existingAttachmentIds = runner.query(conn,
                        "SELECT id FROM mailbox_template_attachments WHERE template_id = ?",
                        rs -> {
                            Set<String> ids = new LinkedHashSet<>();
                            while (rs.next()) {
                                String id = rs.getString("id");
                                if (id != null) {
                                    ids.add(id);
                                }
                            }
                            return ids;
                        },
                        template.id().toString());
                if (existingAttachmentIds == null) {
                    existingAttachmentIds = Set.of();
                }

                runner.execute(conn,
                        "UPDATE mailbox_templates SET title = ?, content = ?, auto_send = ?, sender = ?, start_time = ?, end_time = ?, send_interval = ?, permission = ?, cod_price = ? WHERE id = ?",
                        template.subject(), template.content(), template.autoSend(),
                        template.sender().id().toString(),
                        Optional.ofNullable(template.startTime()).map(Timestamp::valueOf).orElse(null),
                        Optional.ofNullable(template.endTime()).map(Timestamp::valueOf).orElse(null),
                        Optional.ofNullable(template.interval()).map(Duration::getSeconds).orElse(0L),
                        template.permission(),
                        template.codPrice(),
                        template.id().toString());

                List<StoredAttachment> toUpdate = new ArrayList<>();
                List<StoredAttachment> toInsert = new ArrayList<>();
                Set<String> retainedIds = new HashSet<>();
                for (StoredAttachment attachment : template.attachments()) {
                    String attId = attachment.id().toString();
                    retainedIds.add(attId);
                    if (existingAttachmentIds.contains(attId)) {
                        toUpdate.add(attachment);
                    } else {
                        toInsert.add(attachment);
                    }
                }
                if (!toUpdate.isEmpty()) {
                    updateTemplateAttachmentsBatch(conn, template.id(), toUpdate);
                }
                if (!toInsert.isEmpty()) {
                    insertTemplateAttachmentsBatch(conn, template, toInsert);
                }
                List<String> toDelete = existingAttachmentIds.stream()
                        .filter(id -> !retainedIds.contains(id))
                        .toList();
                if (!toDelete.isEmpty()) {
                    for (List<String> chunk : partition(toDelete, IN_CLAUSE_CHUNK_SIZE)) {
                        runner.execute(conn,
                                "DELETE FROM mailbox_template_attachments WHERE id IN (" + placeholders(chunk.size())
                                        + ")",
                                chunk.toArray());
                    }
                }

                replaceMetadataRows(conn, "mailbox_template_metadata", "template_id", template.id(),
                        template.metadata());
            });
        } catch (SQLException e) {
            LOGGER.error("Failed to update mail template: {}", template.id(), e);
            throw MailException.databaseError("Failed to update mail template", e);
        }
    }

    private record RawTemplateRow(
            UUID id,
            String title,
            String content,
            boolean autoSend,
            UUID senderId,
            @Nullable LocalDateTime startTime,
            @Nullable LocalDateTime endTime,
            @Nullable Duration interval,
            @Nullable String permission,
            double codPrice) {
    }

    private List<StoredMailTemplate> loadTemplates(
            Connection conn,
            String sql,
            @Nullable MailUser knownSender,
            Object... params) throws SQLException {
        List<StoredMailTemplate> templates = runner.query(conn, sql, rs -> readTemplateRows(conn, rs, knownSender),
                params);
        if (templates == null || templates.isEmpty()) {
            return List.of();
        }
        return attachTemplateBatch(conn, templates);
    }

    private List<StoredMailTemplate> readTemplateRows(
            Connection conn,
            ResultSet rs,
            @Nullable MailUser knownSender) throws SQLException {
        List<RawTemplateRow> rawRows = new ArrayList<>();
        Set<UUID> missingUserIds = new LinkedHashSet<>();
        Map<UUID, MailUser> userCache = new HashMap<>();
        if (knownSender != null) {
            userCache.put(knownSender.id(), knownSender);
        }

        while (rs.next()) {
            UUID id = UUID.fromString(rs.getString("id"));
            String title = rs.getString("title");
            String content = rs.getString("content");
            boolean autoSend = rs.getBoolean("auto_send");
            UUID senderId = sanitizeUUID(parseNullableUuid(rs.getString("sender")));
            if (!userCache.containsKey(senderId)) {
                missingUserIds.add(senderId);
            }
            @Nullable
            LocalDateTime startTime = Optional.ofNullable(rs.getTimestamp("start_time"))
                    .map(ts -> LocalDateTime.ofInstant(ts.toInstant(), ZoneId.systemDefault()))
                    .orElse(null);
            @Nullable
            LocalDateTime endTime = Optional.ofNullable(rs.getTimestamp("end_time"))
                    .map(ts -> LocalDateTime.ofInstant(ts.toInstant(), ZoneId.systemDefault()))
                    .orElse(null);
            long intervalRaw = rs.getLong("send_interval");
            @Nullable
            Duration interval = (!rs.wasNull() && intervalRaw > 0) ? Duration.ofSeconds(intervalRaw) : null;
            @Nullable
            String permission = rs.getString("permission");
            double codPrice = rs.getDouble("cod_price");
            rawRows.add(new RawTemplateRow(id, title, content, autoSend, senderId, startTime, endTime,
                    interval, permission, codPrice));
        }

        if (rawRows.isEmpty()) {
            return List.of();
        }

        if (!missingUserIds.isEmpty()) {
            userCache.putAll(loadUsersByIds(conn, missingUserIds));
        }

        List<StoredMailTemplate> templates = new ArrayList<>(rawRows.size());
        for (RawTemplateRow row : rawRows) {
            MailUser sender = userCache.getOrDefault(row.senderId(), SystemMailUser.SYSTEM_USER);
            templates.add(new StoredMailTemplate(row.id(), row.title(), row.content(), List.of(),
                    row.autoSend(), sender, row.startTime(), row.endTime(), row.interval(),
                    row.permission(), row.codPrice(), MailMetadata.empty()));
        }
        return templates;
    }

    private List<StoredMailTemplate> attachTemplateBatch(Connection conn, List<StoredMailTemplate> templates) throws SQLException {
        if (templates.isEmpty()) {
            return templates;
        }
        List<UUID> ids = templates.stream().map(StoredMailTemplate::id).toList();
        Map<UUID, List<StoredAttachment>> attachmentsBatch = loadAttachmentsBatch(
                conn, "mailbox_template_attachments", "template_id", ids, false);
        Map<UUID, MailMetadata> metadataBatch = loadMetadataBatch(
                conn, "mailbox_template_metadata", "template_id", ids);
        List<StoredMailTemplate> enriched = new ArrayList<>(templates.size());
        for (StoredMailTemplate template : templates) {
            enriched.add(new StoredMailTemplate(
                    template.id(),
                    template.subject(),
                    template.content(),
                    attachmentsBatch.getOrDefault(template.id(), List.of()),
                    template.autoSend(),
                    template.sender(),
                    template.startTime(),
                    template.endTime(),
                    template.interval(),
                    template.permission(),
                    template.codPrice(),
                    metadataBatch.getOrDefault(template.id(), MailMetadata.empty())));
        }
        return enriched;
    }

    private Map<UUID, StoredMailTemplate> getMailTemplatesByIds(Connection conn, Collection<UUID> ids)
            throws SQLException {
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<UUID> uniqueIds = ids.stream().distinct().toList();
        Map<UUID, StoredMailTemplate> result = new LinkedHashMap<>(uniqueIds.size());
        for (List<UUID> chunk : partition(uniqueIds, IN_CLAUSE_CHUNK_SIZE)) {
            Object[] params = chunk.stream().map(UUID::toString).toArray();
            List<StoredMailTemplate> loaded = loadTemplates(
                    conn,
                    "SELECT * FROM mailbox_templates WHERE id IN (" + placeholders(chunk.size()) + ")",
                    null,
                    params);
            for (StoredMailTemplate template : loaded) {
                result.put(template.id(), template);
            }
        }
        return result;
    }

    public Map<UUID, StoredMailTemplate> getMailTemplatesByIds(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        try (Connection conn = getConnection()) {
            return getMailTemplatesByIds(conn, ids);
        } catch (SQLException e) {
            LOGGER.error("Failed to batch load mail templates", e);
            throw MailException.databaseError("Failed to batch load mail templates", e);
        }
    }

    public Optional<StoredMailTemplate> getMailTemplate(UUID id) {
        try (Connection conn = getConnection()) {
            List<StoredMailTemplate> templates = loadTemplates(
                    conn, "SELECT * FROM mailbox_templates WHERE id = ?", null, id.toString());
            if (templates.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(templates.getFirst());
        } catch (SQLException e) {
            LOGGER.error("Failed to get mail template: {}", id, e);
            throw MailException.databaseError("Failed to get mail template", e);
        }
    }

    public List<StoredMailTemplate> getMailTemplates(int page, int pageSize) {
        try (Connection conn = getConnection()) {
            return loadTemplates(
                    conn,
                    "SELECT * FROM mailbox_templates ORDER BY id LIMIT ? OFFSET ?",
                    null,
                    pageSize, (page - 1) * pageSize);
        } catch (SQLException e) {
            LOGGER.error("Failed to list mail templates", e);
            throw MailException.databaseError("Failed to list mail templates", e);
        }
    }

    public int countMailTemplates() {
        try (Connection conn = getConnection()) {
            Integer count = runner.query(conn, "SELECT COUNT(*) FROM mailbox_templates",
                    rs -> rs.next() ? rs.getInt(1) : 0);
            return count == null ? 0 : count;
        } catch (SQLException e) {
            LOGGER.error("Failed to count mail templates", e);
            throw MailException.databaseError("Failed to count mail templates", e);
        }
    }

    public List<StoredMailTemplate> getMailTemplatesBySender(MailUser sender, int page, int pageSize) {
        try (Connection conn = getConnection()) {
            return loadTemplates(
                    conn,
                    "SELECT * FROM mailbox_templates WHERE sender = ? ORDER BY id LIMIT ? OFFSET ?",
                    sender,
                    sender.id().toString(), pageSize, (page - 1) * pageSize);
        } catch (SQLException e) {
            LOGGER.error("Failed to list mail templates by sender: {}", sender.id(), e);
            throw MailException.databaseError("Failed to list mail templates by sender", e);
        }
    }

    public int countMailTemplatesBySender(MailUser sender) {
        try (Connection conn = getConnection()) {
            Integer count = runner.query(conn, "SELECT COUNT(*) FROM mailbox_templates WHERE sender = ?",
                    rs -> rs.next() ? rs.getInt(1) : 0, sender.id().toString());
            return count == null ? 0 : count;
        } catch (SQLException e) {
            LOGGER.error("Failed to count mail templates by sender: {}", sender.id(), e);
            throw MailException.databaseError("Failed to count mail templates by sender", e);
        }
    }

    public List<StoredMailTemplate> getAllMailTemplates() {
        try (Connection conn = getConnection()) {
            return loadTemplates(conn, "SELECT * FROM mailbox_templates", null);
        } catch (SQLException e) {
            LOGGER.error("Failed to list all mail templates", e);
            throw MailException.databaseError("Failed to list all mail templates", e);
        }
    }

    public List<String> getAllTemplateSubjects() {
        try (Connection conn = getConnection()) {
            return runner.query(conn, "SELECT title FROM mailbox_templates ORDER BY id", rs -> {
                List<String> subjects = new ArrayList<>();
                while (rs.next()) {
                    String title = rs.getString("title");
                    if (title != null) {
                        subjects.add(title);
                    }
                }
                return subjects;
            });
        } catch (SQLException e) {
            LOGGER.error("Failed to list all mail template subjects", e);
            throw MailException.databaseError("Failed to list all mail template subjects", e);
        }
    }

    public Optional<StoredMailTemplate> getMailTemplateBySubject(String subject, boolean ignoreCase) {
        try (Connection conn = getConnection()) {
            if (ignoreCase) {
                List<StoredMailTemplate> templates = loadTemplates(
                        conn,
                        "SELECT * FROM mailbox_templates WHERE LOWER(title) = LOWER(?) ORDER BY id LIMIT 1",
                        null,
                        subject);
                return templates.isEmpty() ? Optional.empty() : Optional.of(templates.getFirst());
            }
            List<StoredMailTemplate> templates = loadTemplates(
                    conn,
                    "SELECT * FROM mailbox_templates WHERE title = ? ORDER BY id",
                    null,
                    subject);
            return templates.stream()
                    .filter(t -> t.subject().equals(subject))
                    .findFirst();
        } catch (SQLException e) {
            LOGGER.error("Failed to get mail template by subject: {}", subject, e);
            throw MailException.databaseError("Failed to get mail template by subject", e);
        }
    }

    public boolean existsMailTemplateBySubject(String subject) {
        try (Connection conn = getConnection()) {
            return Boolean.TRUE.equals(runner.query(conn,
                    "SELECT title FROM mailbox_templates WHERE title = ?",
                    rs -> {
                        while (rs.next()) {
                            if (subject.equals(rs.getString("title"))) {
                                return true;
                            }
                        }
                        return false;
                    },
                    subject));
        } catch (SQLException e) {
            LOGGER.error("Failed to check mail template subject existence: {}", subject, e);
            throw MailException.databaseError("Failed to check mail template subject", e);
        }
    }

    public List<StoredMailTemplate> getActiveAutoSendTemplates(LocalDateTime now) {
        Timestamp nowTs = Timestamp.valueOf(now);
        try (Connection conn = getConnection()) {
            return loadTemplates(
                    conn,
                    "SELECT * FROM mailbox_templates WHERE auto_send = TRUE AND start_time IS NOT NULL AND start_time < ? AND (end_time IS NULL OR end_time > ?) ORDER BY id",
                    null,
                    nowTs, nowTs);
        } catch (SQLException e) {
            LOGGER.error("Failed to load active auto-send mail templates", e);
            throw MailException.databaseError("Failed to load active auto-send mail templates", e);
        }
    }

    public List<AutoSendTemplateHeader> getActiveAutoSendTemplateHeaders(LocalDateTime now) {
        Timestamp nowTs = Timestamp.valueOf(now);
        try (Connection conn = getConnection()) {
            return runner.query(conn,
                    "SELECT t.id, t.sender, u.status AS sender_status, u.address AS sender_address, "
                            + "t.start_time, t.end_time, t.send_interval, t.permission, t.cod_price, "
                            + "EXISTS (SELECT 1 FROM mailbox_template_attachments a WHERE a.template_id = t.id) AS has_attachments, "
                            + "EXISTS (SELECT 1 FROM mailbox_template_attachments a WHERE a.template_id = t.id "
                            + "AND LOWER(a.type) IN ('mailbox:currency', 'currency', 'vault_value')) AS has_currency_attachment "
                            + "FROM mailbox_templates t "
                            + "LEFT JOIN mailbox_users u ON t.sender = u.uuid "
                            + "WHERE t.auto_send = TRUE AND t.start_time IS NOT NULL AND t.start_time < ? "
                            + "AND (t.end_time IS NULL OR t.end_time > ?) "
                            + "ORDER BY t.id",
                    rs -> {
                        List<AutoSendTemplateHeader> headers = new ArrayList<>();
                        while (rs.next()) {
                            UUID id = UUID.fromString(rs.getString("id"));
                            UUID senderId = sanitizeUUID(parseNullableUuid(rs.getString("sender")));
                            String senderStatus = rs.getString("sender_status");
                            String senderAddress = rs.getString("sender_address");
                            boolean senderActive = SystemMailUser.SYSTEM_UUID.equals(senderId)
                                    || (senderAddress != null && senderAddress.startsWith("mailbox:"))
                                    || parseUserStatus(senderStatus) == UserStatus.ACTIVE;
                            @Nullable
                            LocalDateTime startTime = Optional.ofNullable(rs.getTimestamp("start_time"))
                                    .map(ts -> LocalDateTime.ofInstant(ts.toInstant(), ZoneId.systemDefault()))
                                    .orElse(null);
                            @Nullable
                            LocalDateTime endTime = Optional.ofNullable(rs.getTimestamp("end_time"))
                                    .map(ts -> LocalDateTime.ofInstant(ts.toInstant(), ZoneId.systemDefault()))
                                    .orElse(null);
                            long intervalRaw = rs.getLong("send_interval");
                            @Nullable
                            Duration interval = (!rs.wasNull() && intervalRaw > 0) ? Duration.ofSeconds(intervalRaw) : null;
                            @Nullable
                            String permission = rs.getString("permission");
                            double codPrice = rs.getDouble("cod_price");
                            boolean hasAttachments = rs.getBoolean("has_attachments");
                            boolean hasCurrencyAttachment = rs.getBoolean("has_currency_attachment");
                            headers.add(new AutoSendTemplateHeader(
                                    id,
                                    senderId,
                                    senderActive,
                                    startTime,
                                    endTime,
                                    interval,
                                    permission,
                                    codPrice,
                                    hasAttachments,
                                    hasCurrencyAttachment));
                        }
                        return headers;
                    },
                    nowTs, nowTs);
        } catch (SQLException e) {
            LOGGER.error("Failed to load active auto-send mail template headers", e);
            throw MailException.databaseError("Failed to load active auto-send mail template headers", e);
        }
    }

    public void deleteMailTemplate(UUID templateId) {
        String templateIdStr = templateId.toString();
        try {
            runInTransaction(conn -> {
                runner.execute(conn, "UPDATE mailbox_template_announcements SET template_id = NULL WHERE template_id = ?",
                        templateIdStr);
                runner.execute(conn, "DELETE FROM mailbox_template_attachments WHERE template_id = ?", templateIdStr);
                runner.execute(conn, "DELETE FROM mailbox_template_metadata WHERE template_id = ?", templateIdStr);
                runner.execute(conn, "DELETE FROM mailbox_templates WHERE id = ?", templateIdStr);
            });
        } catch (SQLException e) {
            LOGGER.error("Failed to delete mail template: {}", templateId, e);
            throw MailException.databaseError("Failed to delete mail template", e);
        }
    }

    public static AttachmentType parseAttachmentType(String raw) {
        return AttachmentType.parse(raw);
    }

    private StoredAttachment deserializeAttachmentRow(ResultSet rs, boolean includeReceiveTime) throws SQLException {
        UUID id = UUID.fromString(rs.getString("id"));
        AttachmentType type = parseAttachmentType(rs.getString("type"));
        String name = rs.getString("name");
        boolean received = rs.getBoolean("received");
        byte[] previewBytes = rs.getBytes("preview_item");
        byte[] data = rs.getBytes("data");
        @Nullable
        LocalDateTime receivedTime = includeReceiveTime
                ? Optional.ofNullable(rs.getTimestamp("receive_time"))
                        .map(ts -> LocalDateTime.ofInstant(ts.toInstant(), ZoneId.systemDefault()))
                        .orElse(null)
                : null;
        long expireSec = rs.getLong("expire_duration");
        @Nullable
        Duration expireDuration = (!rs.wasNull() && expireSec > 0) ? Duration.ofSeconds(expireSec) : null;
        return StoredAttachment.fromRawBytes(id, type, name, previewBytes, data, received, receivedTime, expireDuration);
    }

    private Object[] mailAttachmentInsertParams(UUID mailId, StoredAttachment attachment) {
        return new Object[] {
                attachment.id().toString(),
                mailId.toString(),
                attachment.type().asString(),
                attachment.displayName(),
                attachment.received(),
                attachment.previewItemBytes(),
                attachment.toBlobBytes(),
                Optional.ofNullable(attachment.receiveTime()).map(Timestamp::valueOf).orElse(null),
                Optional.ofNullable(attachment.expireDuration()).map(Duration::getSeconds).orElse(0L)
        };
    }

    private Object[] attachmentUpdateParams(UUID parentId, StoredAttachment attachment) {
        return new Object[] {
                attachment.type().asString(),
                attachment.displayName(),
                attachment.received(),
                attachment.previewItemBytes(),
                attachment.toBlobBytes(),
                Optional.ofNullable(attachment.expireDuration()).map(Duration::getSeconds).orElse(0L),
                attachment.id().toString(),
                parentId.toString()
        };
    }

    private Object[] templateAttachmentInsertParams(UUID templateId, StoredAttachment attachment) {
        return new Object[] {
                attachment.id().toString(),
                templateId.toString(),
                attachment.type().asString(),
                attachment.displayName(),
                attachment.received(),
                attachment.previewItemBytes(),
                attachment.toBlobBytes(),
                Optional.ofNullable(attachment.expireDuration()).map(Duration::getSeconds).orElse(0L)
        };
    }

    private void insertMailAttachmentsBatch(
            Connection conn,
            StoredMail mail,
            List<StoredAttachment> attachments) throws SQLException {
        if (attachments.isEmpty()) {
            return;
        }
        Object[][] params = new Object[attachments.size()][];
        for (int i = 0; i < attachments.size(); i++) {
            params[i] = mailAttachmentInsertParams(mail.id(), attachments.get(i));
        }
        runner.batch(conn,
                "INSERT INTO mailbox_mail_attachments (id, mail_id, type, name, received, preview_item, data, receive_time, expire_duration) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                params);
    }

    private void updateMailAttachmentsBatch(
            Connection conn,
            UUID mailId,
            List<StoredAttachment> attachments) throws SQLException {
        if (attachments.isEmpty()) {
            return;
        }
        Object[][] params = new Object[attachments.size()][];
        for (int i = 0; i < attachments.size(); i++) {
            params[i] = attachmentUpdateParams(mailId, attachments.get(i));
        }
        runner.batch(conn,
                "UPDATE mailbox_mail_attachments SET type = ?, name = ?, received = ?, preview_item = ?, data = ?, expire_duration = ? WHERE id = ? AND mail_id = ?",
                params);
    }

    private void insertTemplateAttachmentsBatch(
            Connection conn,
            StoredMailTemplate template,
            List<StoredAttachment> attachments) throws SQLException {
        if (attachments.isEmpty()) {
            return;
        }
        Object[][] params = new Object[attachments.size()][];
        for (int i = 0; i < attachments.size(); i++) {
            params[i] = templateAttachmentInsertParams(template.id(), attachments.get(i));
        }
        runner.batch(conn,
                "INSERT INTO mailbox_template_attachments (id, template_id, type, name, received, preview_item, data, expire_duration) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                params);
    }

    private void updateTemplateAttachmentsBatch(
            Connection conn,
            UUID templateId,
            List<StoredAttachment> attachments) throws SQLException {
        if (attachments.isEmpty()) {
            return;
        }
        Object[][] params = new Object[attachments.size()][];
        for (int i = 0; i < attachments.size(); i++) {
            params[i] = attachmentUpdateParams(templateId, attachments.get(i));
        }
        runner.batch(conn,
                "UPDATE mailbox_template_attachments SET type = ?, name = ?, received = ?, preview_item = ?, data = ?, expire_duration = ? WHERE id = ? AND template_id = ?",
                params);
    }

    public void createMailAttachment(UUID mailId, StoredAttachment attachment) {
        try (Connection conn = getConnection()) {
            runner.execute(conn,
                    "INSERT INTO mailbox_mail_attachments (id, mail_id, type, name, received, preview_item, data, receive_time, expire_duration) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    mailAttachmentInsertParams(mailId, attachment));
        } catch (SQLException e) {
            LOGGER.error("Failed to create mail attachment: {}", attachment.id(), e);
            throw MailException.databaseError("Failed to create mail attachment", e);
        }
    }

    public void deleteMailAttachment(UUID mailId, UUID attachmentId) {
        try (Connection conn = getConnection()) {
            runner.execute(conn, "DELETE FROM mailbox_mail_attachments WHERE id = ? AND mail_id = ?",
                    attachmentId.toString(), mailId.toString());
        } catch (SQLException e) {
            LOGGER.error("Failed to delete mail attachment: {}", attachmentId, e);
            throw MailException.databaseError("Failed to delete mail attachment", e);
        }
    }

    public void deleteAllMailAttachments(UUID mailId) {
        try (Connection conn = getConnection()) {
            runner.execute(conn, "DELETE FROM mailbox_mail_attachments WHERE mail_id = ?", mailId.toString());
        } catch (SQLException e) {
            LOGGER.error("Failed to delete attachments for mail: {}", mailId, e);
            throw MailException.databaseError("Failed to delete mail attachments", e);
        }
    }

    public void updateMailAttachment(UUID mailId, StoredAttachment attachment) {
        try (Connection conn = getConnection()) {
            runner.execute(conn,
                    "UPDATE mailbox_mail_attachments SET type = ?, name = ?, received = ?, preview_item = ?, data = ?, expire_duration = ? WHERE id = ? AND mail_id = ?",
                    attachmentUpdateParams(mailId, attachment));
        } catch (SQLException e) {
            LOGGER.error("Failed to update mail attachment: {}", attachment.id(), e);
            throw MailException.databaseError("Failed to update mail attachment", e);
        }
    }

    public void setMailAttachmentOpened(UUID attachmentId, boolean opened) {
        try (Connection conn = getConnection()) {
            runner.execute(conn,
                    "UPDATE mailbox_mail_attachments SET received = ? WHERE id = ?",
                    opened,
                    attachmentId.toString());
        } catch (SQLException e) {
            LOGGER.error("Failed to update opened state for mail attachment: {}", attachmentId, e);
            throw MailException.databaseError("Failed to update mail attachment opened state", e);
        }
    }

    public boolean tryClaimMailAttachment(UUID attachmentId) {
        try (Connection conn = getConnection()) {
            int updated = runner.execute(conn,
                    "UPDATE mailbox_mail_attachments SET received = TRUE WHERE id = ? AND received = FALSE",
                    attachmentId.toString());
            return updated == 1;
        } catch (SQLException e) {
            LOGGER.error("Failed to atomically claim mail attachment: {}", attachmentId, e);
            throw MailException.databaseError("Failed to claim mail attachment", e);
        }
    }

    public List<StoredAttachment> getMailAttachments(UUID mailId) {
        try (Connection conn = getConnection()) {
            return runner.query(conn, "SELECT * FROM mailbox_mail_attachments WHERE mail_id = ?", rs -> {
                List<StoredAttachment> attachments = new ArrayList<>();
                while (rs.next()) {
                    attachments.add(deserializeAttachmentRow(rs, true));
                }
                return attachments;
            }, mailId.toString());
        } catch (SQLException e) {
            LOGGER.error("Failed to get mail attachments for mail: {}", mailId, e);
            throw MailException.databaseError("Failed to get mail attachments", e);
        }
    }

    public Map<UUID, List<StoredAttachment>> getMailAttachmentsBatch(Collection<UUID> mailIds) {
        if (mailIds.isEmpty()) {
            return Map.of();
        }
        try (Connection conn = getConnection()) {
            return loadAttachmentsBatch(conn, "mailbox_mail_attachments", "mail_id", mailIds, true);
        } catch (SQLException e) {
            LOGGER.error("Failed to batch load mail attachments", e);
            throw MailException.databaseError("Failed to batch load mail attachments", e);
        }
    }

    private Map<UUID, List<StoredAttachment>> loadAttachmentsBatch(
            Connection conn,
            String tableName,
            String idColumn,
            Collection<UUID> ownerIds,
            boolean includeReceiveTime) throws SQLException {
        if (ownerIds.isEmpty()) {
            return Map.of();
        }
        List<UUID> uniqueIds = ownerIds.stream().distinct().toList();
        Map<UUID, List<StoredAttachment>> map = new LinkedHashMap<>();
        for (List<UUID> chunk : partition(uniqueIds, IN_CLAUSE_CHUNK_SIZE)) {
            Object[] params = chunk.stream().map(UUID::toString).toArray();
            runner.query(conn,
                    "SELECT * FROM " + tableName + " WHERE " + idColumn + " IN (" + placeholders(chunk.size()) + ")",
                    rs -> {
                        while (rs.next()) {
                            UUID ownerId = UUID.fromString(rs.getString(idColumn));
                            map.computeIfAbsent(ownerId, _ -> new ArrayList<>())
                                    .add(deserializeAttachmentRow(rs, includeReceiveTime));
                        }
                        return null;
                    },
                    params);
        }
        return map;
    }

    public Optional<StoredAttachment> getMailAttachment(UUID id) {
        try (Connection conn = getConnection()) {
            return Optional.ofNullable(runner.query(conn, "SELECT * FROM mailbox_mail_attachments WHERE id = ?", rs -> {
                if (rs.next()) {
                    return deserializeAttachmentRow(rs, true);
                }
                return null;
            }, id.toString()));
        } catch (SQLException e) {
            LOGGER.error("Failed to get mail attachment: {}", id, e);
            throw MailException.databaseError("Failed to get mail attachment", e);
        }
    }

    public void createTemplateAttachment(UUID templateId, StoredAttachment attachment) {
        try (Connection conn = getConnection()) {
            createTemplateAttachment(conn, templateId, attachment);
        } catch (SQLException e) {
            LOGGER.error("Failed to create template attachment: {}", attachment.id(), e);
            throw MailException.databaseError("Failed to create template attachment", e);
        }
    }

    private void createTemplateAttachment(
            Connection conn,
            UUID templateId,
            StoredAttachment attachment) throws SQLException {
        runner.execute(conn,
                "INSERT INTO mailbox_template_attachments (id, template_id, type, name, received, preview_item, data, expire_duration) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                templateAttachmentInsertParams(templateId, attachment));
    }

    public void deleteTemplateAttachment(UUID templateId, UUID attachmentId) {
        try (Connection conn = getConnection()) {
            runner.execute(conn, "DELETE FROM mailbox_template_attachments WHERE id = ? AND template_id = ?",
                    attachmentId.toString(), templateId.toString());
        } catch (SQLException e) {
            LOGGER.error("Failed to delete template attachment: {}", attachmentId, e);
            throw MailException.databaseError("Failed to delete template attachment", e);
        }
    }

    public void deleteAllTemplateAttachments(UUID templateId) {
        try (Connection conn = getConnection()) {
            runner.execute(conn, "DELETE FROM mailbox_template_attachments WHERE template_id = ?",
                    templateId.toString());
        } catch (SQLException e) {
            LOGGER.error("Failed to delete template attachments for template: {}", templateId, e);
            throw MailException.databaseError("Failed to delete template attachments", e);
        }
    }

    public void updateTemplateAttachment(UUID templateId, StoredAttachment attachment) {
        try (Connection conn = getConnection()) {
            int row = runner.execute(conn,
                    "UPDATE mailbox_template_attachments SET type = ?, name = ?, received = ?, preview_item = ?, data = ?, expire_duration = ? WHERE id = ? AND template_id = ?",
                    attachmentUpdateParams(templateId, attachment));
            if (row == 0) {
                String existingOwner = runner.query(conn,
                        "SELECT template_id FROM mailbox_template_attachments WHERE id = ?",
                        rs -> rs.next() ? rs.getString("template_id") : null,
                        attachment.id().toString());
                if (existingOwner != null && !existingOwner.equals(templateId.toString())) {
                    throw new IllegalArgumentException(
                            "Template attachment " + attachment.id() + " belongs to template " + existingOwner
                                    + ", not " + templateId);
                }
                createTemplateAttachment(conn, templateId, attachment);
            }
        } catch (SQLException e) {
            LOGGER.error("Failed to update template attachment: {}", attachment.id(), e);
            throw MailException.databaseError("Failed to update template attachment", e);
        }
    }

    public List<StoredAttachment> getTemplateAttachments(UUID templateId) {
        try (Connection conn = getConnection()) {
            return runner.query(conn, "SELECT * FROM mailbox_template_attachments WHERE template_id = ?", rs -> {
                List<StoredAttachment> attachments = new ArrayList<>();
                while (rs.next()) {
                    attachments.add(deserializeAttachmentRow(rs, false));
                }
                return attachments;
            }, templateId.toString());
        } catch (SQLException e) {
            LOGGER.error("Failed to get template attachments for template: {}", templateId, e);
            throw MailException.databaseError("Failed to get template attachments", e);
        }
    }

    public Optional<StoredAttachment> getTemplateAttachment(UUID id) {
        try (Connection conn = getConnection()) {
            return Optional
                    .ofNullable(runner.query(conn, "SELECT * FROM mailbox_template_attachments WHERE id = ?", rs -> {
                        if (rs.next()) {
                            return deserializeAttachmentRow(rs, false);
                        }
                        return null;
                    }, id.toString()));
        } catch (SQLException e) {
            LOGGER.error("Failed to get template attachment: {}", id, e);
            throw MailException.databaseError("Failed to get template attachment", e);
        }
    }

    public boolean hasUserTemplate(MailUser user, UUID templateId, int interval) {
        try (Connection conn = getConnection()) {
            return Boolean.TRUE.equals(runner.query(conn,
                    "SELECT 1 FROM mailbox_user_templates WHERE user_id = ? AND template_id = ? AND interval_count = ? LIMIT 1",
                    ResultSet::next,
                    user.id().toString(), templateId.toString(), interval));
        } catch (SQLException e) {
            LOGGER.error("Failed to check user template", e);
            throw MailException.databaseError("Failed to check user template", e);
        }
    }

    public Optional<LocalDateTime> getUserTemplateTime(MailUser user, UUID templateId, int interval) {
        try (Connection conn = getConnection()) {
            return Optional.ofNullable(runner.query(conn,
                    "SELECT received_time FROM mailbox_user_templates WHERE user_id = ? AND template_id = ? AND interval_count = ?",
                    rs -> {
                        if (rs.next()) {
                            Timestamp receivedTime = rs.getTimestamp("received_time");
                            return LocalDateTime.ofInstant(receivedTime.toInstant(), ZoneId.systemDefault());
                        }
                        return null;
                    }, user.id().toString(), templateId.toString(), interval));
        } catch (SQLException e) {
            LOGGER.error("Failed to get user template time", e);
            throw MailException.databaseError("Failed to get user template time", e);
        }
    }

    public Map<UserTemplateKey, LocalDateTime> getUserTemplateTimesBatch(
            Collection<UUID> userIds,
            Collection<UUID> templateIds) {
        if (userIds.isEmpty() || templateIds.isEmpty()) {
            return Map.of();
        }
        List<UUID> uniqueUserIds = userIds.stream().distinct().toList();
        List<UUID> uniqueTemplateIds = templateIds.stream().distinct().toList();
        try (Connection conn = getConnection()) {
            Map<UserTemplateKey, LocalDateTime> result = new HashMap<>();
            for (List<UUID> userChunk : partition(uniqueUserIds, USER_TEMPLATE_CHUNK_SIZE)) {
                String userPlaceholders = placeholders(userChunk.size());
                for (List<UUID> templateChunk : partition(uniqueTemplateIds, USER_TEMPLATE_CHUNK_SIZE)) {
                    String templatePlaceholders = placeholders(templateChunk.size());
                    Object[] params = new Object[userChunk.size() + templateChunk.size()];
                    int idx = 0;
                    for (UUID uid : userChunk) {
                        params[idx++] = uid.toString();
                    }
                    for (UUID tid : templateChunk) {
                        params[idx++] = tid.toString();
                    }
                    runner.query(conn,
                            "SELECT user_id, template_id, interval_count, received_time FROM mailbox_user_templates "
                                    + "WHERE user_id IN (" + userPlaceholders + ") AND template_id IN ("
                                    + templatePlaceholders + ")",
                            rs -> {
                                while (rs.next()) {
                                    UUID uid = UUID.fromString(rs.getString("user_id"));
                                    UUID tid = UUID.fromString(rs.getString("template_id"));
                                    int interval = rs.getInt("interval_count");
                                    Timestamp ts = rs.getTimestamp("received_time");
                                    if (ts != null) {
                                        result.put(new UserTemplateKey(uid, tid, interval),
                                                LocalDateTime.ofInstant(ts.toInstant(), ZoneId.systemDefault()));
                                    }
                                }
                                return null;
                            },
                            params);
                }
            }
            return result;
        } catch (SQLException e) {
            LOGGER.error("Failed to batch load user template times", e);
            throw MailException.databaseError("Failed to batch load user template times", e);
        }
    }

    private record TemplateIntervalRow(UUID templateId, int interval) {
    }

    public List<UserTemplateEntry> getUserTemplates(MailUser user, int page) {
        try (Connection conn = getConnection()) {
            List<TemplateIntervalRow> rows = runner.query(conn,
                    "SELECT template_id, interval_count FROM mailbox_user_templates WHERE user_id = ? ORDER BY received_time DESC LIMIT ? OFFSET ?",
                    rs -> {
                        List<TemplateIntervalRow> list = new ArrayList<>();
                        while (rs.next()) {
                            UUID templateId = UUID.fromString(rs.getString("template_id"));
                            int interval = rs.getInt("interval_count");
                            list.add(new TemplateIntervalRow(templateId, interval));
                        }
                        return list;
                    }, user.id().toString(), DEFAULT_PAGE_SIZE, (page - 1) * DEFAULT_PAGE_SIZE);
            if (rows == null || rows.isEmpty()) {
                return List.of();
            }
            List<UUID> templateIds = rows.stream().map(TemplateIntervalRow::templateId).distinct().toList();
            Map<UUID, StoredMailTemplate> templatesById = getMailTemplatesByIds(conn, templateIds);
            List<UserTemplateEntry> result = new ArrayList<>(rows.size());
            for (TemplateIntervalRow row : rows) {
                StoredMailTemplate template = templatesById.get(row.templateId());
                if (template == null) {
                    throw new NoSuchElementException("Template not found: " + row.templateId());
                }
                result.add(new UserTemplateEntry(template, row.interval()));
            }
            return result;
        } catch (SQLException e) {
            LOGGER.error("Failed to get user templates", e);
            throw MailException.databaseError("Failed to get user templates", e);
        }
    }

    public List<MailUser> getUserTemplatesByTemplate(UUID templateId, int interval, int page) {
        try (Connection conn = getConnection()) {
            List<UUID> userIds = runner.query(conn,
                    "SELECT user_id FROM mailbox_user_templates WHERE template_id = ? AND interval_count = ? ORDER BY received_time DESC LIMIT ? OFFSET ?",
                    rs -> {
                        List<UUID> ids = new ArrayList<>();
                        while (rs.next()) {
                            ids.add(UUID.fromString(rs.getString("user_id")));
                        }
                        return ids;
                    }, templateId.toString(), interval, DEFAULT_PAGE_SIZE, (page - 1) * DEFAULT_PAGE_SIZE);
            if (userIds == null || userIds.isEmpty()) {
                return List.of();
            }
            Map<UUID, MailUser> usersById = loadUsersByIds(conn, userIds);
            List<MailUser> users = new ArrayList<>(userIds.size());
            for (UUID userId : userIds) {
                MailUser user = usersById.get(userId);
                if (user != null) {
                    users.add(user);
                }
            }
            return users;
        } catch (SQLException e) {
            LOGGER.error("Failed to get user templates by template", e);
            throw MailException.databaseError("Failed to get user templates by template", e);
        }
    }

    public void createUserTemplate(MailUser user, UUID templateId, int interval) {
        try (Connection conn = getConnection()) {
            runner.execute(conn,
                    "INSERT INTO mailbox_user_templates (user_id, template_id, interval_count, received_time) VALUES (?, ?, ?, ?)",
                    user.id().toString(), templateId.toString(), interval,
                    Timestamp.from(LocalDateTime.now().atZone(ZoneId.systemDefault()).toInstant()));
        } catch (SQLException e) {
            LOGGER.error("Failed to create user template", e);
            throw MailException.databaseError("Failed to create user template", e);
        }
    }

    private boolean lockAndVerifyActiveUsers(
            Connection conn,
            String recipientIdStr,
            @Nullable String senderIdStr) throws SQLException {
        String systemIdStr = SystemMailUser.SYSTEM_UUID.toString();
        boolean checkSender = senderIdStr != null
                && !senderIdStr.equalsIgnoreCase(systemIdStr)
                && !senderIdStr.equalsIgnoreCase(recipientIdStr);
        String firstId;
        String secondId;
        if (!checkSender) {
            firstId = recipientIdStr;
            secondId = null;
        } else if (recipientIdStr.compareTo(senderIdStr) <= 0) {
            firstId = recipientIdStr;
            secondId = senderIdStr;
        } else {
            firstId = senderIdStr;
            secondId = recipientIdStr;
        }
        String firstStatus = runner.query(conn,
                "SELECT status FROM mailbox_users WHERE uuid = ? FOR UPDATE",
                rs -> rs.next() ? rs.getString("status") : null,
                firstId);
        if (firstStatus == null || parseUserStatus(firstStatus) != UserStatus.ACTIVE) {
            return false;
        }
        if (secondId != null) {
            String secondStatus = runner.query(conn,
                    "SELECT status FROM mailbox_users WHERE uuid = ? FOR UPDATE",
                    rs -> rs.next() ? rs.getString("status") : null,
                    secondId);
            if (secondStatus == null || parseUserStatus(secondStatus) != UserStatus.ACTIVE) {
                return false;
            }
        }
        return true;
    }

    public boolean tryDeliverAutoSendMail(
            MailUser user,
            UUID templateId,
            int interval,
            @Nullable Duration expectedInterval,
            StoredMail mail) {
        String userIdStr = user.id().toString();
        String templateIdStr = templateId.toString();
        try {
            return supplyInTransaction(conn -> {
                record TemplateDeliveryState(@Nullable Duration interval, @Nullable String senderId) {}
                TemplateDeliveryState templateState = runner.query(conn,
                        "SELECT auto_send, send_interval, sender FROM mailbox_templates WHERE id = ? FOR UPDATE",
                        rs -> {
                            if (!rs.next() || !rs.getBoolean("auto_send")) {
                                return null;
                            }
                            long v = rs.getLong("send_interval");
                            Duration dur = (!rs.wasNull() && v > 0) ? Duration.ofSeconds(v) : null;
                            return new TemplateDeliveryState(dur, rs.getString("sender"));
                        },
                        templateIdStr);
                if (templateState == null) {
                    return false;
                }
                if (!lockAndVerifyActiveUsers(conn, userIdStr, templateState.senderId())) {
                    return false;
                }
                Duration intervalDuration = templateState.interval();
                if (!Objects.equals(expectedInterval, intervalDuration)) {
                    return false;
                }
                Timestamp existingTs = runner.query(conn,
                        "SELECT received_time FROM mailbox_user_templates WHERE user_id = ? AND template_id = ? AND interval_count = ?",
                        rs -> rs.next() ? rs.getTimestamp("received_time") : null,
                        userIdStr, templateIdStr, interval);
                if (existingTs != null) {
                    if (intervalDuration == null) {
                        return false;
                    }
                    LocalDateTime receivedTime = LocalDateTime.ofInstant(existingTs.toInstant(),
                            ZoneId.systemDefault());
                    if (Duration.between(receivedTime, LocalDateTime.now()).compareTo(intervalDuration) < 0) {
                        return false;
                    }
                    runner.execute(conn,
                            "DELETE FROM mailbox_user_templates WHERE user_id = ? AND template_id = ? AND interval_count = ?",
                            userIdStr, templateIdStr, interval);
                }
                try {
                    runner.execute(conn,
                            "INSERT INTO mailbox_user_templates (user_id, template_id, interval_count, received_time) VALUES (?, ?, ?, ?)",
                            userIdStr, templateIdStr, interval,
                            Timestamp.from(LocalDateTime.now().atZone(ZoneId.systemDefault()).toInstant()));
                } catch (SQLException insertEx) {
                    if (isConstraintViolation(insertEx)) {
                        return false;
                    }
                    throw insertEx;
                }
                createMailInTx(conn, mail);
                return true;
            });
        } catch (SQLException e) {
            LOGGER.error("Failed to deliver auto-send mail for user {} template {}", user.id(), templateId, e);
            throw MailException.databaseError("Failed to deliver auto-send mail", e);
        }
    }

    public void deleteUserTemplate(MailUser user, UUID templateId, int interval) {
        try (Connection conn = getConnection()) {
            runner.execute(conn,
                    "DELETE FROM mailbox_user_templates WHERE user_id = ? AND template_id = ? AND interval_count = ?",
                    user.id().toString(), templateId.toString(), interval);
        } catch (SQLException e) {
            LOGGER.error("Failed to delete user template", e);
            throw MailException.databaseError("Failed to delete user template", e);
        }
    }

    protected void createUserNotification(MailUser user, StoredMail mail) {
        try (Connection conn = getConnection()) {
            createUserNotification(conn, user, mail);
        } catch (SQLException e) {
            LOGGER.error("Failed to create user notification", e);
            throw MailException.databaseError("Failed to create user notification", e);
        }
    }

    private void createUserNotification(Connection conn, MailUser user, StoredMail mail) throws SQLException {
        runner.execute(conn,
                "INSERT INTO mailbox_user_notifications (user_id, mail_id, sent_time) VALUES (?, ?, ?)",
                user.id().toString(), mail.id().toString(),
                Timestamp.from(LocalDateTime.now().atZone(ZoneId.systemDefault()).toInstant()));
    }

    public void deleteAllUserNotification(MailUser user) {
        try (Connection conn = getConnection()) {
            runner.execute(conn, "DELETE FROM mailbox_user_notifications WHERE user_id = ?", user.id().toString());
        } catch (SQLException e) {
            LOGGER.error("Failed to delete user notifications", e);
            throw MailException.databaseError("Failed to delete user notifications", e);
        }
    }

    public List<StoredMail> getAllUserNotification(MailUser user) {
        try (Connection conn = getConnection()) {
            List<UUID> mailIds = runner.query(conn,
                    "SELECT mail_id FROM mailbox_user_notifications WHERE user_id = ? ORDER BY sent_time DESC",
                    rs -> {
                        List<UUID> ids = new ArrayList<>();
                        while (rs.next()) {
                            ids.add(UUID.fromString(rs.getString("mail_id")));
                        }
                        return ids;
                    }, user.id().toString());
            if (mailIds == null || mailIds.isEmpty()) {
                return List.of();
            }
            return getMailsByIds(conn, mailIds);
        } catch (SQLException e) {
            LOGGER.error("Failed to get user notifications", e);
            throw MailException.databaseError("Failed to get user notifications", e);
        }
    }

    public Map<UUID, Integer> consumeUnreadNotificationCounts(Collection<UUID> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        List<UUID> uniqueUserIds = userIds.stream().distinct().toList();
        try {
            return supplyInTransaction(conn -> {
                Map<UUID, Integer> unreadCounts = new HashMap<>();
                Set<String> consumedMailIds = new LinkedHashSet<>();
                for (List<UUID> chunk : partition(uniqueUserIds, IN_CLAUSE_CHUNK_SIZE)) {
                    Object[] params = chunk.stream().map(UUID::toString).toArray();
                    runner.query(conn,
                            "SELECT n.user_id, n.mail_id, m.is_read "
                                    + "FROM mailbox_user_notifications n "
                                    + "JOIN mailbox_mails m ON n.mail_id = m.id "
                                    + "WHERE n.user_id IN (" + placeholders(chunk.size()) + ")",
                            rs -> {
                                while (rs.next()) {
                                    String mailId = rs.getString("mail_id");
                                    if (mailId != null) {
                                        consumedMailIds.add(mailId);
                                    }
                                    if (!rs.getBoolean("is_read")) {
                                        UUID uid = UUID.fromString(rs.getString("user_id"));
                                        unreadCounts.merge(uid, 1, Integer::sum);
                                    }
                                }
                                return null;
                            },
                            params);
                }
                if (!consumedMailIds.isEmpty()) {
                    List<String> mailIdList = new ArrayList<>(consumedMailIds);
                    for (List<String> chunk : partition(mailIdList, IN_CLAUSE_CHUNK_SIZE)) {
                        runner.execute(conn,
                                "DELETE FROM mailbox_user_notifications WHERE mail_id IN ("
                                        + placeholders(chunk.size()) + ")",
                                chunk.toArray());
                    }
                }
                return unreadCounts;
            });
        } catch (SQLException e) {
            LOGGER.error("Failed to consume unread user notifications", e);
            throw MailException.databaseError("Failed to consume unread user notifications", e);
        }
    }

    public LoginNotificationSummary getLoginNotificationSummary(MailUser user) {
        String userIdStr = user.id().toString();
        try (Connection conn = getConnection()) {
            int[] mailCounts = runner.query(conn,
                    "SELECT COALESCE(SUM(CASE WHEN is_read = FALSE THEN 1 ELSE 0 END), 0), "
                            + "COALESCE(SUM(CASE WHEN cod_status = 'PENDING' THEN 1 ELSE 0 END), 0) "
                            + "FROM mailbox_mails WHERE receiver = ?",
                    rs -> {
                        if (rs.next()) {
                            return new int[] { rs.getInt(1), rs.getInt(2) };
                        }
                        return new int[] { 0, 0 };
                    },
                    userIdStr);
            long unclaimedAttachments = queryUnclaimedAttachmentCount(conn, userIdStr);
            int unreadMails = mailCounts != null ? mailCounts[0] : 0;
            int pendingCodMails = mailCounts != null ? mailCounts[1] : 0;
            return new LoginNotificationSummary(unreadMails, unclaimedAttachments, pendingCodMails);
        } catch (SQLException e) {
            LOGGER.error("Failed to load login notification summary for user: {}", user.id(), e);
            throw MailException.databaseError("Failed to load login notification summary", e);
        }
    }

    public PlayerMailStats getPlayerMailStats(UUID userId) {
        String userIdStr = userId.toString();
        try (Connection conn = getConnection()) {
            int[] counts = runner.query(conn,
                    "SELECT COUNT(*), "
                            + "COALESCE(SUM(CASE WHEN is_read = FALSE THEN 1 ELSE 0 END), 0), "
                            + "COALESCE(SUM(CASE WHEN cod_status = 'PENDING' THEN 1 ELSE 0 END), 0) "
                            + "FROM mailbox_mails WHERE receiver = ?",
                    rs -> {
                        if (rs.next()) {
                            return new int[] { rs.getInt(1), rs.getInt(2), rs.getInt(3) };
                        }
                        return new int[] { 0, 0, 0 };
                    },
                    userIdStr);
            int totalMails = counts != null ? counts[0] : 0;
            if (totalMails <= 0) {
                return PlayerMailStats.EMPTY;
            }
            int unreadMails = counts[1];
            int pendingCodMails = counts[2];
            long unclaimedAttachments = queryUnclaimedAttachmentCount(conn, userIdStr);

            record LatestMailInfo(@Nullable String subject, @Nullable String senderName) {
            }

            LatestMailInfo latest = runner.query(conn,
                    "SELECT m.title, u.uuid, u.user_data, u.address, u.status "
                            + "FROM mailbox_mails m "
                            + "LEFT JOIN mailbox_users u ON m.sender = u.uuid "
                            + "WHERE m.receiver = ? "
                            + "ORDER BY m.sentTime DESC, m.id ASC LIMIT 1",
                    rs -> {
                        if (!rs.next()) {
                            return new LatestMailInfo(null, null);
                        }
                        String subject = rs.getString("title");
                        String senderName = null;
                        if (rs.getString("uuid") != null) {
                            MailUser sender = readUser(rs);
                            if (sender != null) {
                                senderName = sender.name();
                            }
                        }
                        if (senderName == null) {
                            senderName = SystemMailUser.SYSTEM_USER.name();
                        }
                        return new LatestMailInfo(subject, senderName);
                    },
                    userIdStr);

            return new PlayerMailStats(
                    totalMails,
                    unreadMails,
                    unclaimedAttachments,
                    pendingCodMails,
                    latest != null ? latest.subject() : null,
                    latest != null ? latest.senderName() : null);
        } catch (SQLException e) {
            LOGGER.error("Failed to load player mail stats for user: {}", userId, e);
            throw MailException.databaseError("Failed to load player mail stats", e);
        }
    }

    private long queryUnclaimedAttachmentCount(Connection conn, String userIdStr) throws SQLException {
        Long unclaimed = runner.query(conn,
                "SELECT COUNT(*) FROM mailbox_mail_attachments a "
                        + "JOIN mailbox_mails m ON a.mail_id = m.id "
                        + "WHERE m.receiver = ? "
                        + "AND m.cod_status IN ('NONE', 'PAID') "
                        + "AND a.received = FALSE "
                        + "AND (a.expire_duration IS NULL OR a.expire_duration <= 0 OR a.receive_time IS NULL "
                        + "OR TIMESTAMPADD(SECOND, a.expire_duration, a.receive_time) > ?)",
                rs -> rs.next() ? rs.getLong(1) : 0L,
                userIdStr,
                Timestamp.valueOf(LocalDateTime.now()));
        return unclaimed != null ? unclaimed : 0L;
    }

    public boolean transitionCodStatus(
            UUID mailId,
            CodStatus expectedStatus,
            CodStatus newStatus,
            @Nullable LocalDateTime paidAt,
            @Nullable LocalDateTime requireNotExpiredAt) {
        try (Connection conn = getConnection()) {
            @Nullable
            Timestamp paidTs = Optional.ofNullable(paidAt).map(Timestamp::valueOf).orElse(null);
            int updated;
            if (requireNotExpiredAt != null) {
                updated = runner.execute(conn,
                        "UPDATE mailbox_mails SET cod_status = ?, cod_paid_at = ? WHERE id = ? AND cod_status = ? AND (cod_expires_at IS NULL OR cod_expires_at > ?)",
                        newStatus.name(), paidTs, mailId.toString(), expectedStatus.name(),
                        Timestamp.valueOf(requireNotExpiredAt));
            } else {
                updated = runner.execute(conn,
                        "UPDATE mailbox_mails SET cod_status = ?, cod_paid_at = ? WHERE id = ? AND cod_status = ?",
                        newStatus.name(), paidTs, mailId.toString(), expectedStatus.name());
            }
            return updated == 1;
        } catch (SQLException e) {
            LOGGER.error("Failed to transition COD status for mail: {}", mailId, e);
            throw MailException.databaseError("Failed to transition COD status", e);
        }
    }

    public boolean cancelCodAndCreateReturnMail(
            UUID mailId,
            CodStatus expectedStatus,
            CodStatus newStatus,
            @Nullable StoredMail returnMail) {
        try {
            return supplyInTransaction(conn -> {
                int updated = runner.execute(conn,
                        "UPDATE mailbox_mails SET cod_status = ?, cod_paid_at = NULL WHERE id = ? AND cod_status = ?",
                        newStatus.name(), mailId.toString(), expectedStatus.name());
                if (updated != 1) {
                    return false;
                }
                if (returnMail != null) {
                    createMailInTx(conn, returnMail);
                }
                return true;
            });
        } catch (SQLException e) {
            LOGGER.error("Failed to cancel COD and create return mail for mail: {}", mailId, e);
            throw MailException.databaseError("Failed to cancel COD and create return mail", e);
        }
    }

    public void resetMailAttachmentsReceiveTime(UUID mailId, LocalDateTime receiveTime) {
        try (Connection conn = getConnection()) {
            runner.execute(conn,
                    "UPDATE mailbox_mail_attachments SET receive_time = ? WHERE mail_id = ?",
                    Timestamp.valueOf(receiveTime), mailId.toString());
        } catch (SQLException e) {
            LOGGER.error("Failed to reset attachment receive_time for mail: {}", mailId, e);
            throw MailException.databaseError("Failed to reset attachment receive time", e);
        }
    }

    public void updateMailContent(UUID mailId, String subject, String content) {
        try (Connection conn = getConnection()) {
            runner.execute(conn,
                    "UPDATE mailbox_mails SET title = ?, content = ? WHERE id = ?",
                    subject, content, mailId.toString());
        } catch (SQLException e) {
            LOGGER.error("Failed to update mail content for mail: {}", mailId, e);
            throw MailException.databaseError("Failed to update mail content", e);
        }
    }

    public boolean resetMailAttachment(
            UUID mailId,
            UUID attachmentId,
            boolean received,
            LocalDateTime receiveTime,
            @Nullable Duration expireDuration) {
        try (Connection conn = getConnection()) {
            int updated;
            if (expireDuration != null) {
                updated = runner.execute(conn,
                        "UPDATE mailbox_mail_attachments SET received = ?, receive_time = ?, expire_duration = ? WHERE id = ? AND mail_id = ?",
                        received, Timestamp.valueOf(receiveTime), expireDuration.getSeconds(),
                        attachmentId.toString(), mailId.toString());
            } else {
                updated = runner.execute(conn,
                        "UPDATE mailbox_mail_attachments SET received = ?, receive_time = ? WHERE id = ? AND mail_id = ?",
                        received, Timestamp.valueOf(receiveTime),
                        attachmentId.toString(), mailId.toString());
            }
            return updated > 0;
        } catch (SQLException e) {
            LOGGER.error("Failed to reset mail attachment {} on mail {}", attachmentId, mailId, e);
            throw MailException.databaseError("Failed to reset mail attachment", e);
        }
    }

    public int resetAllMailAttachments(UUID mailId, LocalDateTime receiveTime) {
        try (Connection conn = getConnection()) {
            return runner.execute(conn,
                    "UPDATE mailbox_mail_attachments SET received = FALSE, receive_time = ? WHERE mail_id = ?",
                    Timestamp.valueOf(receiveTime), mailId.toString());
        } catch (SQLException e) {
            LOGGER.error("Failed to reset all mail attachments for mail: {}", mailId, e);
            throw MailException.databaseError("Failed to reset all mail attachments", e);
        }
    }

    public boolean deleteMailAttachmentById(UUID mailId, UUID attachmentId) {
        try (Connection conn = getConnection()) {
            return runner.execute(conn,
                    "DELETE FROM mailbox_mail_attachments WHERE id = ? AND mail_id = ?",
                    attachmentId.toString(), mailId.toString()) > 0;
        } catch (SQLException e) {
            LOGGER.error("Failed to delete mail attachment {} on mail {}", attachmentId, mailId, e);
            throw MailException.databaseError("Failed to delete mail attachment", e);
        }
    }

    public List<StoredMail> getExpiredPendingCodMails(LocalDateTime now) {
        try (Connection conn = getConnection()) {
            return loadMails(conn,
                    "SELECT * FROM mailbox_mails WHERE cod_status = 'PENDING' AND cod_expires_at IS NOT NULL AND cod_expires_at <= ?",
                    null,
                    Timestamp.valueOf(now));
        } catch (SQLException e) {
            LOGGER.error("Failed to query expired pending COD mails", e);
            throw MailException.databaseError("Failed to query expired pending COD mails", e);
        }
    }

    public List<StoredMail> getPendingCodMailsBySender(UUID senderId) {
        try (Connection conn = getConnection()) {
            return loadMails(conn,
                    "SELECT * FROM mailbox_mails WHERE sender = ? AND cod_status = 'PENDING'",
                    null,
                    senderId.toString());
        } catch (SQLException e) {
            LOGGER.error("Failed to query pending COD mails by sender {}", senderId, e);
            throw MailException.databaseError("Failed to query pending COD mails by sender", e);
        }
    }

    public Map<UUID, MailMetadata> getMailMetadataBatch(Collection<UUID> mailIds) {
        if (mailIds.isEmpty()) {
            return Map.of();
        }
        try (Connection conn = getConnection()) {
            return loadMetadataBatch(conn, "mailbox_mail_metadata", "mail_id", mailIds);
        } catch (SQLException e) {
            LOGGER.error("Failed to batch load mail metadata", e);
            throw MailException.databaseError("Failed to batch load mail metadata", e);
        }
    }

    private Map<UUID, MailMetadata> loadMetadataBatch(
            Connection conn,
            String tableName,
            String idColumn,
            Collection<UUID> ownerIds) throws SQLException {
        if (ownerIds.isEmpty()) {
            return Map.of();
        }
        List<UUID> uniqueIds = ownerIds.stream().distinct().toList();
        Map<UUID, MailMetadata.Builder> builders = new LinkedHashMap<>();
        for (List<UUID> chunk : partition(uniqueIds, IN_CLAUSE_CHUNK_SIZE)) {
            Object[] params = chunk.stream().map(UUID::toString).toArray();
            runner.query(
                    conn,
                    "SELECT " + idColumn + ", meta_key, meta_value FROM " + tableName + " WHERE " + idColumn
                            + " IN (" + placeholders(chunk.size()) + ") ORDER BY " + idColumn + ", meta_key",
                    rs -> {
                        while (rs.next()) {
                            UUID ownerId = UUID.fromString(rs.getString(idColumn));
                            Key key = parseMetadataKey(rs.getString("meta_key"));
                            String value = rs.getString("meta_value");
                            if (key != null && value != null) {
                                builders.computeIfAbsent(ownerId, _ -> MailMetadata.builder()).put(key, value);
                            }
                        }
                        return null;
                    },
                    params);
        }
        Map<UUID, MailMetadata> result = new LinkedHashMap<>(builders.size());
        for (Map.Entry<UUID, MailMetadata.Builder> entry : builders.entrySet()) {
            result.put(entry.getKey(), entry.getValue().build());
        }
        return result;
    }

    public Map<String, Boolean> getUserNotificationPreferences(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        try (Connection conn = getConnection()) {
            return runner.query(conn,
                    "SELECT channel_id, enabled FROM mailbox_user_notification_preferences WHERE user_id = ?",
                    rs -> {
                        Map<String, Boolean> map = new LinkedHashMap<>();
                        while (rs.next()) {
                            map.put(rs.getString("channel_id"), rs.getBoolean("enabled"));
                        }
                        return map;
                    },
                    userId.toString());
        } catch (SQLException e) {
            LOGGER.error("Failed to fetch notification preferences for user {}", userId, e);
            throw MailException.databaseError("Failed to fetch notification preferences", e);
        }
    }

    public void setUserNotificationPreference(UUID userId, String channelId, boolean enabled) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(channelId, "channelId");
        String userIdStr = userId.toString();
        String normalizedChannel = channelId.trim().toLowerCase(Locale.ROOT);
        final int maxAttempts = 3;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                runInTransaction(conn -> {
                    int updated = runner.execute(conn,
                            "UPDATE mailbox_user_notification_preferences SET enabled = ? WHERE user_id = ? AND channel_id = ?",
                            enabled, userIdStr, normalizedChannel);
                    if (updated == 0) {
                        runner.execute(conn,
                                "INSERT INTO mailbox_user_notification_preferences (user_id, channel_id, enabled) VALUES (?, ?, ?)",
                                userIdStr, normalizedChannel, enabled);
                    }
                });
                return;
            } catch (SQLException e) {
                if (isUniqueConstraintViolation(e) && attempt < maxAttempts) {
                    continue;
                }
                LOGGER.error("Failed to set notification preference for user {} channel {}", userId, normalizedChannel, e);
                throw MailException.databaseError("Failed to set notification preference", e);
            }
        }
    }

    private static boolean isUniqueConstraintViolation(SQLException e) {
        SQLException current = e;
        while (current != null) {
            String state = current.getSQLState();
            if (state != null && (state.equals("23505") || state.equals("23000"))) {
                return true;
            }
            current = current.getNextException();
        }
        return false;
    }

    public boolean clearUserNotificationPreference(UUID userId, String channelId) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(channelId, "channelId");
        try (Connection conn = getConnection()) {
            return runner.execute(conn,
                    "DELETE FROM mailbox_user_notification_preferences WHERE user_id = ? AND channel_id = ?",
                    userId.toString(), channelId.trim().toLowerCase(Locale.ROOT)) > 0;
        } catch (SQLException e) {
            LOGGER.error("Failed to clear notification preference for user {} channel {}", userId, channelId, e);
            throw MailException.databaseError("Failed to clear notification preference", e);
        }
    }

    public void setMailMetadata(UUID mailId, Key key, String value) {
        Key normalized = MailMetadata.normalizeKey(key);
        Objects.requireNonNull(value, "value");
        String mailIdStr = mailId.toString();
        String keyStr = normalized.asString();
        try {
            runInTransaction(conn -> {
                int updated = runner.execute(conn,
                        "UPDATE mailbox_mail_metadata SET meta_value = ? WHERE mail_id = ? AND meta_key = ?",
                        value, mailIdStr, keyStr);
                if (updated == 0) {
                    runner.execute(conn,
                            "INSERT INTO mailbox_mail_metadata (mail_id, meta_key, meta_value) VALUES (?, ?, ?)",
                            mailIdStr, keyStr, value);
                }
            });
        } catch (SQLException e) {
            LOGGER.error("Failed to set mail metadata for mail {}: {}", mailId, keyStr, e);
            throw MailException.databaseError("Failed to set mail metadata", e);
        }
    }

    public boolean removeMailMetadata(UUID mailId, Key key) {
        Key normalized = MailMetadata.normalizeKey(key);
        try (Connection conn = getConnection()) {
            return runner.execute(conn,
                    "DELETE FROM mailbox_mail_metadata WHERE mail_id = ? AND meta_key = ?",
                    mailId.toString(), normalized.asString()) > 0;
        } catch (SQLException e) {
            LOGGER.error("Failed to remove mail metadata for mail {}: {}", mailId, normalized.asString(), e);
            throw MailException.databaseError("Failed to remove mail metadata", e);
        }
    }

    public void replaceMailMetadata(UUID mailId, MailMetadata metadata) {
        try {
            runInTransaction(conn -> replaceMetadataRows(conn, "mailbox_mail_metadata", "mail_id", mailId, metadata));
        } catch (SQLException e) {
            LOGGER.error("Failed to replace metadata in mailbox_mail_metadata for {}", mailId, e);
            throw MailException.databaseError("Failed to replace metadata", e);
        }
    }

    public MailMetadata getTemplateMetadata(UUID templateId) {
        try (Connection conn = getConnection()) {
            return loadMetadataBatch(conn, "mailbox_template_metadata", "template_id", List.of(templateId))
                    .getOrDefault(templateId, MailMetadata.empty());
        } catch (SQLException e) {
            LOGGER.error("Failed to load template metadata for template {}", templateId, e);
            throw MailException.databaseError("Failed to load template metadata", e);
        }
    }

    public List<StoredMail> queryMailsByMetadata(List<MetadataFilter> filters, MailSort sort, int page, int pageSize) {
        if (filters.isEmpty()) {
            return List.of();
        }
        StringBuilder where = new StringBuilder("1=1");
        List<Object> params = new ArrayList<>();
        appendMetadataFilters(where, params, filters);

        String sql = "SELECT m.* FROM mailbox_mails m WHERE " + where + " "
                + orderByClause(sort) + " LIMIT ? OFFSET ?";
        params.add(pageSize);
        params.add((page - 1) * pageSize);

        try (Connection conn = getConnection()) {
            return loadMails(conn, sql, null, params.toArray());
        } catch (SQLException e) {
            LOGGER.error("Failed to query mails by metadata", e);
            throw MailException.databaseError("Failed to query mails by metadata", e);
        }
    }

    public long countMailsByMetadata(List<MetadataFilter> filters) {
        if (filters.isEmpty()) {
            return 0L;
        }
        StringBuilder where = new StringBuilder("1=1");
        List<Object> params = new ArrayList<>();
        appendMetadataFilters(where, params, filters);

        String sql = "SELECT COUNT(*) FROM mailbox_mails m WHERE " + where;
        try (Connection conn = getConnection()) {
            Long count = runner.query(conn, sql, rs -> rs.next() ? rs.getLong(1) : 0L, params.toArray());
            return count == null ? 0L : count;
        } catch (SQLException e) {
            LOGGER.error("Failed to count mails by metadata", e);
            throw MailException.databaseError("Failed to count mails by metadata", e);
        }
    }

    private record RawAnnouncementRow(
            UUID id,
            @Nullable UUID templateId,
            String title,
            String content,
            UUID senderId,
            double codPrice,
            LocalDateTime announcedAt,
            @Nullable LocalDateTime endAt,
            @Nullable LocalDateTime cancelledAt) {
    }

    public void createTemplateAnnouncement(StoredTemplateAnnouncement announcement) {
        try {
            runInTransaction(conn -> {
                runner.execute(conn,
                        "INSERT INTO mailbox_template_announcements (id, template_id, title, content, sender, cod_price, announced_at, end_at, cancelled_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        announcement.id().toString(),
                        announcement.templateId() != null ? announcement.templateId().toString() : null,
                        announcement.subject(),
                        announcement.content(),
                        announcement.sender().id().toString(),
                        announcement.codPrice(),
                        Timestamp.valueOf(announcement.announcedAt()),
                        Optional.ofNullable(announcement.endAt()).map(Timestamp::valueOf).orElse(null),
                        Optional.ofNullable(announcement.cancelledAt()).map(Timestamp::valueOf).orElse(null));
                insertMetadataRows(conn, "mailbox_announcement_metadata", "announcement_id",
                        announcement.id(), announcement.metadata());
                insertAnnouncementAttachmentsBatch(conn, announcement.id(), announcement.attachments());
            });
        } catch (SQLException e) {
            LOGGER.error("Failed to create template announcement: {}", announcement.id(), e);
            throw MailException.databaseError("Failed to create template announcement", e);
        }
    }

    private void insertAnnouncementAttachmentsBatch(
            Connection conn,
            UUID announcementId,
            List<StoredAttachment> attachments) throws SQLException {
        if (attachments.isEmpty()) {
            return;
        }
        String annIdStr = announcementId.toString();
        Object[][] params = new Object[attachments.size()][];
        for (int i = 0; i < attachments.size(); i++) {
            StoredAttachment attachment = attachments.get(i);
            params[i] = new Object[] {
                    attachment.id().toString(),
                    annIdStr,
                    attachment.type().asString(),
                    attachment.displayName(),
                    attachment.received(),
                    attachment.previewItemBytes(),
                    attachment.toBlobBytes(),
                    Optional.ofNullable(attachment.expireDuration()).map(Duration::getSeconds).orElse(0L)
            };
        }
        runner.batch(conn,
                "INSERT INTO mailbox_announcement_attachments (id, announcement_id, type, name, received, preview_item, data, expire_duration) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                params);
    }

    public Optional<StoredTemplateAnnouncement> getTemplateAnnouncement(UUID announcementId) {
        try (Connection conn = getConnection()) {
            List<StoredTemplateAnnouncement> loaded = loadAnnouncements(
                    conn,
                    "SELECT * FROM mailbox_template_announcements WHERE id = ?",
                    announcementId.toString());
            return loaded.isEmpty() ? Optional.empty() : Optional.of(loaded.getFirst());
        } catch (SQLException e) {
            LOGGER.error("Failed to get template announcement: {}", announcementId, e);
            throw MailException.databaseError("Failed to get template announcement", e);
        }
    }

    public List<StoredTemplateAnnouncement> getTemplateAnnouncements(int page, int pageSize) {
        int safePage = Math.max(1, page);
        int safeSize = Math.max(1, pageSize);
        try (Connection conn = getConnection()) {
            return loadAnnouncements(
                    conn,
                    "SELECT * FROM mailbox_template_announcements ORDER BY announced_at DESC, id ASC LIMIT ? OFFSET ?",
                    safeSize,
                    (long) (safePage - 1) * safeSize);
        } catch (SQLException e) {
            LOGGER.error("Failed to list template announcements", e);
            throw MailException.databaseError("Failed to list template announcements", e);
        }
    }

    public long countTemplateAnnouncements() {
        try (Connection conn = getConnection()) {
            Long count = runner.query(conn, "SELECT COUNT(*) FROM mailbox_template_announcements",
                    rs -> rs.next() ? rs.getLong(1) : 0L);
            return count == null ? 0L : count;
        } catch (SQLException e) {
            LOGGER.error("Failed to count template announcements", e);
            throw MailException.databaseError("Failed to count template announcements", e);
        }
    }

    public List<StoredTemplateAnnouncement> getTemplateAnnouncementsByTemplate(UUID templateId, int page, int pageSize) {
        int safePage = Math.max(1, page);
        int safeSize = Math.max(1, pageSize);
        try (Connection conn = getConnection()) {
            return loadAnnouncements(
                    conn,
                    "SELECT * FROM mailbox_template_announcements WHERE template_id = ? ORDER BY announced_at DESC, id ASC LIMIT ? OFFSET ?",
                    templateId.toString(),
                    safeSize,
                    (long) (safePage - 1) * safeSize);
        } catch (SQLException e) {
            LOGGER.error("Failed to list template announcements for template: {}", templateId, e);
            throw MailException.databaseError("Failed to list template announcements by template", e);
        }
    }

    public long countTemplateAnnouncementsByTemplate(UUID templateId) {
        try (Connection conn = getConnection()) {
            Long count = runner.query(conn,
                    "SELECT COUNT(*) FROM mailbox_template_announcements WHERE template_id = ?",
                    rs -> rs.next() ? rs.getLong(1) : 0L,
                    templateId.toString());
            return count == null ? 0L : count;
        } catch (SQLException e) {
            LOGGER.error("Failed to count template announcements for template: {}", templateId, e);
            throw MailException.databaseError("Failed to count template announcements by template", e);
        }
    }

    public List<StoredTemplateAnnouncement> getActiveTemplateAnnouncements(LocalDateTime now) {
        try (Connection conn = getConnection()) {
            return loadAnnouncements(
                    conn,
                    "SELECT * FROM mailbox_template_announcements WHERE cancelled_at IS NULL AND end_at IS NOT NULL AND end_at > ? ORDER BY announced_at ASC, id ASC",
                    Timestamp.valueOf(now));
        } catch (SQLException e) {
            LOGGER.error("Failed to get active template announcements", e);
            throw MailException.databaseError("Failed to get active template announcements", e);
        }
    }

    public long countActiveTemplateAnnouncementsByTemplate(UUID templateId, LocalDateTime now) {
        try (Connection conn = getConnection()) {
            Long count = runner.query(conn,
                    "SELECT COUNT(*) FROM mailbox_template_announcements WHERE template_id = ? AND cancelled_at IS NULL AND end_at IS NOT NULL AND end_at > ?",
                    rs -> rs.next() ? rs.getLong(1) : 0L,
                    templateId.toString(),
                    Timestamp.valueOf(now));
            return count == null ? 0L : count;
        } catch (SQLException e) {
            LOGGER.error("Failed to count active template announcements for template: {}", templateId, e);
            throw MailException.databaseError("Failed to count active template announcements", e);
        }
    }

    public boolean cancelTemplateAnnouncement(UUID announcementId, LocalDateTime cancelledAt) {
        try (Connection conn = getConnection()) {
            int updated = runner.execute(conn,
                    "UPDATE mailbox_template_announcements SET cancelled_at = ? WHERE id = ? AND cancelled_at IS NULL AND end_at IS NOT NULL AND end_at > ?",
                    Timestamp.valueOf(cancelledAt),
                    announcementId.toString(),
                    Timestamp.valueOf(cancelledAt));
            return updated > 0;
        } catch (SQLException e) {
            LOGGER.error("Failed to cancel template announcement: {}", announcementId, e);
            throw MailException.databaseError("Failed to cancel template announcement", e);
        }
    }

    public boolean tryDeliverAnnouncementMail(MailUser user, StoredTemplateAnnouncement announcement, StoredMail mail) {
        String userIdStr = user.id().toString();
        String annIdStr = announcement.id().toString();
        try {
            return supplyInTransaction(conn -> {
                record AnnouncementDeliveryState(boolean active, @Nullable String senderId) {}
                AnnouncementDeliveryState annState = runner.query(conn,
                        "SELECT cancelled_at, sender FROM mailbox_template_announcements WHERE id = ? FOR UPDATE",
                        rs -> {
                            if (!rs.next()) {
                                return null;
                            }
                            return new AnnouncementDeliveryState(
                                    rs.getTimestamp("cancelled_at") == null,
                                    rs.getString("sender"));
                        },
                        annIdStr);
                if (annState == null || !annState.active()) {
                    return false;
                }
                if (!lockAndVerifyActiveUsers(conn, userIdStr, annState.senderId())) {
                    return false;
                }
                try {
                    runner.execute(conn,
                            "INSERT INTO mailbox_user_announcements (user_id, announcement_id, delivered_at) VALUES (?, ?, ?)",
                            userIdStr,
                            annIdStr,
                            Timestamp.from(LocalDateTime.now().atZone(ZoneId.systemDefault()).toInstant()));
                } catch (SQLException insertEx) {
                    if (isConstraintViolation(insertEx)) {
                        return false;
                    }
                    throw insertEx;
                }
                createMailInTx(conn, mail);
                return true;
            });
        } catch (SQLException e) {
            LOGGER.error("Failed to deliver announcement mail for user {} announcement {}", user.id(),
                    announcement.id(), e);
            throw MailException.databaseError("Failed to deliver announcement mail", e);
        }
    }

    public AnnouncementStore.BatchDeliveryResult tryDeliverAnnouncementMailBatch(
            StoredTemplateAnnouncement announcement,
            List<AnnouncementStore.DeliveryEntry> deliveries) {
        if (deliveries.isEmpty()) {
            return new AnnouncementStore.BatchDeliveryResult(Set.of(), true);
        }
        Map<UUID, AnnouncementStore.DeliveryEntry> uniqueDeliveries = new LinkedHashMap<>(deliveries.size());
        for (AnnouncementStore.DeliveryEntry entry : deliveries) {
            uniqueDeliveries.putIfAbsent(entry.user().id(), entry);
        }
        List<AnnouncementStore.DeliveryEntry> entries = new ArrayList<>(uniqueDeliveries.values());
        String annIdStr = announcement.id().toString();
        String systemIdStr = SystemMailUser.SYSTEM_UUID.toString();

        try {
            return supplyInTransaction(conn -> {
                record AnnouncementDeliveryState(boolean active, @Nullable String senderId) {}
                AnnouncementDeliveryState annState = runner.query(conn,
                        "SELECT cancelled_at, sender FROM mailbox_template_announcements WHERE id = ? FOR UPDATE",
                        rs -> {
                            if (!rs.next()) {
                                return null;
                            }
                            return new AnnouncementDeliveryState(
                                    rs.getTimestamp("cancelled_at") == null,
                                    rs.getString("sender"));
                        },
                        annIdStr);
                if (annState == null || !annState.active()) {
                    return AnnouncementStore.BatchDeliveryResult.inactive();
                }

                @Nullable String senderIdStr = annState.senderId();
                boolean checkSender = senderIdStr != null && !senderIdStr.equalsIgnoreCase(systemIdStr);

                SortedSet<String> userIdsToLock = new TreeSet<>();
                for (AnnouncementStore.DeliveryEntry entry : entries) {
                    userIdsToLock.add(entry.user().id().toString());
                }
                if (checkSender) {
                    userIdsToLock.add(senderIdStr);
                }

                Map<String, UserStatus> lockedStatuses = new HashMap<>(userIdsToLock.size());
                List<String> sortedIds = new ArrayList<>(userIdsToLock);
                for (List<String> lockChunk : partition(sortedIds, IN_CLAUSE_CHUNK_SIZE)) {
                    Object[] lockParams = lockChunk.toArray();
                    runner.query(conn,
                            "SELECT uuid, status FROM mailbox_users WHERE uuid IN ("
                                    + placeholders(lockChunk.size()) + ") ORDER BY uuid FOR UPDATE",
                            rs -> {
                                while (rs.next()) {
                                    lockedStatuses.put(rs.getString("uuid"), parseUserStatus(rs.getString("status")));
                                }
                                return null;
                            },
                            lockParams);
                }

                if (checkSender && lockedStatuses.get(senderIdStr) != UserStatus.ACTIVE) {
                    return AnnouncementStore.BatchDeliveryResult.inactive();
                }

                List<AnnouncementStore.DeliveryEntry> activeEntries = new ArrayList<>(entries.size());
                List<String> activeUserIds = new ArrayList<>(entries.size());
                for (AnnouncementStore.DeliveryEntry entry : entries) {
                    String uidStr = entry.user().id().toString();
                    if (lockedStatuses.get(uidStr) == UserStatus.ACTIVE) {
                        activeEntries.add(entry);
                        activeUserIds.add(uidStr);
                    }
                }
                if (activeEntries.isEmpty()) {
                    return new AnnouncementStore.BatchDeliveryResult(Set.of(), true);
                }

                Set<String> alreadyDelivered = new HashSet<>();
                for (List<String> idChunk : partition(activeUserIds, IN_CLAUSE_CHUNK_SIZE)) {
                    Object[] queryParams = new Object[idChunk.size() + 1];
                    queryParams[0] = annIdStr;
                    for (int i = 0; i < idChunk.size(); i++) {
                        queryParams[i + 1] = idChunk.get(i);
                    }
                    runner.query(conn,
                            "SELECT user_id FROM mailbox_user_announcements WHERE announcement_id = ? AND user_id IN ("
                                    + placeholders(idChunk.size()) + ")",
                            rs -> {
                                while (rs.next()) {
                                    String raw = rs.getString("user_id");
                                    if (raw != null) {
                                        alreadyDelivered.add(raw);
                                    }
                                }
                                return null;
                            },
                            queryParams);
                }

                List<AnnouncementStore.DeliveryEntry> toDeliver = new ArrayList<>(activeEntries.size());
                for (AnnouncementStore.DeliveryEntry entry : activeEntries) {
                    if (!alreadyDelivered.contains(entry.user().id().toString())) {
                        toDeliver.add(entry);
                    }
                }
                if (toDeliver.isEmpty()) {
                    return new AnnouncementStore.BatchDeliveryResult(Set.of(), true);
                }

                Timestamp deliveredAt = Timestamp.from(LocalDateTime.now().atZone(ZoneId.systemDefault()).toInstant());
                int count = toDeliver.size();
                Object[][] userAnnParams = new Object[count][];
                Object[][] mailParams = new Object[count][];
                Object[][] notificationParams = new Object[count][];
                List<Object[]> metadataParams = new ArrayList<>();
                List<Object[]> attachmentParams = new ArrayList<>();
                Set<UUID> deliveredIds = new LinkedHashSet<>(count);

                for (int i = 0; i < count; i++) {
                    AnnouncementStore.DeliveryEntry entry = toDeliver.get(i);
                    MailUser user = entry.user();
                    StoredMail mail = entry.mail();
                    String userIdStr = user.id().toString();
                    String mailIdStr = mail.id().toString();

                    userAnnParams[i] = new Object[] { userIdStr, annIdStr, deliveredAt };
                    mailParams[i] = new Object[] {
                            mailIdStr,
                            mail.sender().id().toString(),
                            mail.receiver().id().toString(),
                            mail.subject(),
                            mail.content(),
                            mail.read(),
                            Timestamp.valueOf(mail.sentAt()),
                            mail.codPrice(),
                            mail.codStatus().name(),
                            Optional.ofNullable(mail.codExpiresAt()).map(Timestamp::valueOf).orElse(null),
                            Optional.ofNullable(mail.codPaidAt()).map(Timestamp::valueOf).orElse(null)
                    };
                    if (!mail.metadata().isEmpty()) {
                        for (Map.Entry<Key, String> metaEntry : mail.metadata().asMap().entrySet()) {
                            metadataParams.add(new Object[] {
                                    mailIdStr,
                                    metaEntry.getKey().asString(),
                                    metaEntry.getValue()
                            });
                        }
                    }
                    for (StoredAttachment attachment : mail.attachments()) {
                        attachmentParams.add(mailAttachmentInsertParams(mail.id(), attachment));
                    }
                    notificationParams[i] = new Object[] { mail.receiver().id().toString(), mailIdStr, deliveredAt };
                    deliveredIds.add(user.id());
                }

                runner.batch(conn,
                        "INSERT INTO mailbox_user_announcements (user_id, announcement_id, delivered_at) VALUES (?, ?, ?)",
                        userAnnParams);
                runner.batch(conn,
                        "INSERT INTO mailbox_mails (id, sender, receiver, title, content, is_read, sentTime, cod_price, cod_status, cod_expires_at, cod_paid_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        mailParams);
                if (!metadataParams.isEmpty()) {
                    runner.batch(conn,
                            "INSERT INTO mailbox_mail_metadata (mail_id, meta_key, meta_value) VALUES (?, ?, ?)",
                            metadataParams.toArray(Object[][]::new));
                }
                if (!attachmentParams.isEmpty()) {
                    runner.batch(conn,
                            "INSERT INTO mailbox_mail_attachments (id, mail_id, type, name, received, preview_item, data, receive_time, expire_duration) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                            attachmentParams.toArray(Object[][]::new));
                }
                runner.batch(conn,
                        "INSERT INTO mailbox_user_notifications (user_id, mail_id, sent_time) VALUES (?, ?, ?)",
                        notificationParams);

                return new AnnouncementStore.BatchDeliveryResult(deliveredIds, true);
            });
        } catch (SQLException e) {
            if (isConstraintViolation(e)) {
                LOGGER.warn("Constraint violation during batch announcement {} delivery ({} recipients); falling back to per-recipient delivery",
                        announcement.id(), entries.size());
                return deliverAnnouncementMailBatchFallback(announcement, entries);
            }
            LOGGER.error("Failed to batch-deliver announcement {} to {} recipients", announcement.id(), entries.size(), e);
            throw MailException.databaseError("Failed to batch-deliver announcement mail", e);
        }
    }

    private AnnouncementStore.BatchDeliveryResult deliverAnnouncementMailBatchFallback(
            StoredTemplateAnnouncement announcement,
            List<AnnouncementStore.DeliveryEntry> entries) {
        Set<UUID> delivered = new LinkedHashSet<>();
        for (AnnouncementStore.DeliveryEntry entry : entries) {
            if (tryDeliverAnnouncementMail(entry.user(), announcement, entry.mail())) {
                delivered.add(entry.user().id());
            }
        }
        boolean active = !delivered.isEmpty()
                || getTemplateAnnouncement(announcement.id()).map(a -> a.cancelledAt() == null).orElse(false);
        return new AnnouncementStore.BatchDeliveryResult(delivered, active);
    }

    public Set<UUID> getDeliveredAnnouncementIds(UUID userId, Collection<UUID> announcementIds) {
        if (announcementIds.isEmpty()) {
            return Set.of();
        }
        List<UUID> uniqueIds = announcementIds.stream().distinct().toList();
        Set<UUID> delivered = new HashSet<>();
        try (Connection conn = getConnection()) {
            for (List<UUID> chunk : partition(uniqueIds, IN_CLAUSE_CHUNK_SIZE)) {
                Object[] params = new Object[chunk.size() + 1];
                params[0] = userId.toString();
                for (int i = 0; i < chunk.size(); i++) {
                    params[i + 1] = chunk.get(i).toString();
                }
                runner.query(conn,
                        "SELECT announcement_id FROM mailbox_user_announcements WHERE user_id = ? AND announcement_id IN ("
                                + placeholders(chunk.size()) + ")",
                        rs -> {
                            while (rs.next()) {
                                String raw = rs.getString("announcement_id");
                                if (raw != null) {
                                    delivered.add(UUID.fromString(raw));
                                }
                            }
                            return null;
                        },
                        params);
            }
            return delivered;
        } catch (SQLException e) {
            LOGGER.error("Failed to load delivered announcement IDs for user {}", userId, e);
            throw MailException.databaseError("Failed to load delivered announcement IDs", e);
        }
    }

    private List<StoredTemplateAnnouncement> loadAnnouncements(
            Connection conn,
            String sql,
            Object... params) throws SQLException {
        List<RawAnnouncementRow> rawRows = runner.query(conn, sql, rs -> {
            List<RawAnnouncementRow> list = new ArrayList<>();
            while (rs.next()) {
                UUID id = UUID.fromString(rs.getString("id"));
                @Nullable UUID templateId = parseNullableUuid(rs.getString("template_id"));
                String title = rs.getString("title");
                String content = rs.getString("content");
                UUID senderId = sanitizeUUID(parseNullableUuid(rs.getString("sender")));
                double codPrice = rs.getDouble("cod_price");
                Timestamp announcedTs = rs.getTimestamp("announced_at");
                LocalDateTime announcedAt = announcedTs != null
                        ? LocalDateTime.ofInstant(announcedTs.toInstant(), ZoneId.systemDefault())
                        : LocalDateTime.now();
                @Nullable LocalDateTime endAt = Optional.ofNullable(rs.getTimestamp("end_at"))
                        .map(ts -> LocalDateTime.ofInstant(ts.toInstant(), ZoneId.systemDefault()))
                        .orElse(null);
                @Nullable LocalDateTime cancelledAt = Optional.ofNullable(rs.getTimestamp("cancelled_at"))
                        .map(ts -> LocalDateTime.ofInstant(ts.toInstant(), ZoneId.systemDefault()))
                        .orElse(null);
                list.add(new RawAnnouncementRow(id, templateId, title, content, senderId, codPrice,
                        announcedAt, endAt, cancelledAt));
            }
            return list;
        }, params);
        if (rawRows == null || rawRows.isEmpty()) {
            return List.of();
        }
        Set<UUID> senderIds = new LinkedHashSet<>();
        List<UUID> annIds = new ArrayList<>(rawRows.size());
        for (RawAnnouncementRow row : rawRows) {
            senderIds.add(row.senderId());
            annIds.add(row.id());
        }
        Map<UUID, MailUser> usersById = loadUsersByIds(conn, senderIds);
        Map<UUID, List<StoredAttachment>> attachmentsBatch = loadAttachmentsBatch(
                conn, "mailbox_announcement_attachments", "announcement_id", annIds, false);
        Map<UUID, MailMetadata> metadataBatch = loadMetadataBatch(
                conn, "mailbox_announcement_metadata", "announcement_id", annIds);
        Map<UUID, Long> deliveredCounts = loadAnnouncementDeliveredCounts(conn, annIds);

        List<StoredTemplateAnnouncement> result = new ArrayList<>(rawRows.size());
        for (RawAnnouncementRow row : rawRows) {
            MailUser sender = usersById.getOrDefault(row.senderId(), SystemMailUser.SYSTEM_USER);
            result.add(new StoredTemplateAnnouncement(
                    row.id(),
                    row.templateId(),
                    row.title(),
                    row.content(),
                    sender,
                    attachmentsBatch.getOrDefault(row.id(), List.of()),
                    row.codPrice(),
                    metadataBatch.getOrDefault(row.id(), MailMetadata.empty()),
                    row.announcedAt(),
                    row.endAt(),
                    row.cancelledAt(),
                    deliveredCounts.getOrDefault(row.id(), 0L)));
        }
        return result;
    }

    private Map<UUID, Long> loadAnnouncementDeliveredCounts(
            Connection conn,
            Collection<UUID> announcementIds) throws SQLException {
        if (announcementIds.isEmpty()) {
            return Map.of();
        }
        List<UUID> uniqueIds = announcementIds.stream().distinct().toList();
        Map<UUID, Long> counts = new HashMap<>();
        for (List<UUID> chunk : partition(uniqueIds, IN_CLAUSE_CHUNK_SIZE)) {
            Object[] params = chunk.stream().map(UUID::toString).toArray();
            runner.query(conn,
                    "SELECT announcement_id, COUNT(*) AS cnt FROM mailbox_user_announcements WHERE announcement_id IN ("
                            + placeholders(chunk.size()) + ") GROUP BY announcement_id",
                    rs -> {
                        while (rs.next()) {
                            String raw = rs.getString("announcement_id");
                            if (raw != null) {
                                counts.put(UUID.fromString(raw), rs.getLong("cnt"));
                            }
                        }
                        return null;
                    },
                    params);
        }
        return counts;
    }

    @FunctionalInterface
    private interface SqlWork {
        void execute(Connection conn) throws SQLException;
    }

    @FunctionalInterface
    private interface SqlFunction<T extends @Nullable Object> {
        T execute(Connection conn) throws SQLException;
    }

    private void runInTransaction(SqlWork work) throws SQLException {
        supplyInTransaction(conn -> {
            work.execute(conn);
            return null;
        });
    }

    private <T extends @Nullable Object> T supplyInTransaction(SqlFunction<T> work) throws SQLException {
        try (Connection conn = getConnection()) {
            boolean prevAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                T result = work.execute(conn);
                conn.commit();
                return result;
            } catch (Throwable t) {
                try {
                    conn.rollback();
                } catch (SQLException rollbackEx) {
                    t.addSuppressed(rollbackEx);
                }
                if (t instanceof SQLException sqlEx) {
                    throw sqlEx;
                }
                if (t instanceof RuntimeException runtimeEx) {
                    throw runtimeEx;
                }
                if (t instanceof Error err) {
                    throw err;
                }
                throw new RuntimeException(t);
            } finally {
                if (prevAutoCommit) {
                    try {
                        conn.setAutoCommit(true);
                    } catch (SQLException ignored) {
                    }
                }
            }
        }
    }

    private void replaceMetadataRows(
            Connection conn,
            String tableName,
            String idColumn,
            UUID ownerId,
            MailMetadata metadata) throws SQLException {
        runner.execute(conn, "DELETE FROM " + tableName + " WHERE " + idColumn + " = ?", ownerId.toString());
        insertMetadataRows(conn, tableName, idColumn, ownerId, metadata);
    }

    private void insertMetadataRows(
            Connection conn,
            String tableName,
            String idColumn,
            UUID ownerId,
            MailMetadata metadata) throws SQLException {
        if (metadata.isEmpty()) {
            return;
        }
        String sql = "INSERT INTO " + tableName + " (" + idColumn + ", meta_key, meta_value) VALUES (?, ?, ?)";
        String ownerIdStr = ownerId.toString();
        Map<Key, String> map = metadata.asMap();
        Object[][] params = new Object[map.size()][];
        int i = 0;
        for (Map.Entry<Key, String> entry : map.entrySet()) {
            params[i++] = new Object[] { ownerIdStr, entry.getKey().asString(), entry.getValue() };
        }
        runner.batch(conn, sql, params);
    }

    private static boolean isConstraintViolation(SQLException e) {
        for (SQLException cur = e; cur != null; cur = cur.getNextException()) {
            String state = cur.getSQLState();
            if (state != null && state.startsWith("23")) {
                return true;
            }
        }
        return false;
    }

    private static <T> List<List<T>> partition(List<T> items, int chunkSize) {
        if (items.size() <= chunkSize) {
            return List.of(items);
        }
        List<List<T>> chunks = new ArrayList<>((items.size() + chunkSize - 1) / chunkSize);
        for (int i = 0; i < items.size(); i += chunkSize) {
            chunks.add(items.subList(i, Math.min(items.size(), i + chunkSize)));
        }
        return chunks;
    }

    private static String placeholders(int count) {
        return String.join(",", Collections.nCopies(count, "?"));
    }

    @SuppressWarnings("PatternValidation")
    private static @Nullable Key parseMetadataKey(@Nullable String rawKey) {
        if (rawKey == null || rawKey.isBlank() || !Key.parseable(rawKey)) {
            LOGGER.warn("Ignoring invalid metadata key in database: {}", rawKey);
            return null;
        }
        return Key.key(rawKey);
    }

    private final class JdbcUserStore implements UserStore {
        @Override
        public CompletableFuture<Boolean> createUser(MailUser user) {
            return supplyAsync(() -> JdbcDataStore.this.createUser(user));
        }

        @Override
        public CompletableFuture<Boolean> updateUser(MailUser user) {
            return supplyAsync(() -> JdbcDataStore.this.updateUser(user));
        }

        @Override
        public CompletableFuture<Boolean> setUserStatus(UUID uuid, UserStatus status) {
            return supplyAsync(() -> JdbcDataStore.this.setUserStatus(uuid, status));
        }

        @Override
        public CompletableFuture<Boolean> deleteUser(UUID uuid) {
            return supplyAsync(() -> JdbcDataStore.this.deleteUser(uuid));
        }

        @Override
        public <U extends MailUser> CompletableFuture<U> getOrCreateUser(U user) {
            return supplyAsync(() -> JdbcDataStore.this.getOrCreateUser(user));
        }

        @Override
        public CompletableFuture<Optional<MailUser>> getUser(@Nullable UUID uuid) {
            return supplyAsync(() -> Optional.ofNullable(JdbcDataStore.this.getUser(uuid)));
        }

        @Override
        public CompletableFuture<Optional<MailUser>> getUserByAddress(Key address) {
            return supplyAsync(() -> Optional.ofNullable(JdbcDataStore.this.getUserByAddress(address)));
        }

        @Override
        public CompletableFuture<Boolean> isUserExists(UUID uuid) {
            return supplyAsync(() -> JdbcDataStore.this.isUserExists(uuid));
        }

        @Override
        public CompletableFuture<List<MailUser>> getAllUsers() {
            return supplyAsync(JdbcDataStore.this::getAllUsers);
        }

        @Override
        public CompletableFuture<Integer> countActivePlayerUsers() {
            return supplyAsync(JdbcDataStore.this::countActivePlayerUsers);
        }

        @Override
        public CompletableFuture<List<PlayerUser>> getUndeliveredActivePlayerUsers(
                UUID announcementId, @Nullable UUID afterUserId, int limit) {
            return supplyAsync(() -> JdbcDataStore.this.getUndeliveredActivePlayerUsers(
                    announcementId, afterUserId, limit));
        }

        @Override
        public CompletableFuture<Map<UUID, MailUser>> getUsersByIds(Collection<UUID> ids) {
            return supplyAsync(() -> JdbcDataStore.this.getUsersByIds(ids));
        }

        @Override
        public CompletableFuture<Set<UUID>> getActivePlayerUserIds(Collection<UUID> ids) {
            return supplyAsync(() -> JdbcDataStore.this.getActivePlayerUserIds(ids));
        }

        @Override
        public CompletableFuture<List<Key>> getAllUserAddresses() {
            return supplyAsync(JdbcDataStore.this::getAllUserAddresses);
        }

        @Override
        public CompletableFuture<List<MailUser>> queryUsers(UserQuery query) {
            Objects.requireNonNull(query, "query");
            return supplyAsync(() -> JdbcDataStore.this.queryUsers(query));
        }

        @Override
        public CompletableFuture<Long> countUsers(UserQuery query) {
            Objects.requireNonNull(query, "query");
            return supplyAsync(() -> JdbcDataStore.this.countUsers(query));
        }

        @Override
        public CompletableFuture<List<Key>> searchUserAddresses(@Nullable String prefix, int limit) {
            return searchUserAddresses(prefix, limit, null);
        }

        @Override
        public CompletableFuture<List<Key>> searchUserAddresses(
                @Nullable String prefix, int limit, @Nullable String afterAddress) {
            if (limit < 1) {
                return CompletableFuture.failedFuture(new IllegalArgumentException("limit must be >= 1: " + limit));
            }
            return supplyAsync(() -> JdbcDataStore.this.searchUserAddresses(prefix, limit, afterAddress));
        }
    }

    private final class JdbcMailStore implements MailStore {
        @Override
        public CompletableFuture<List<StoredMail>> getMails(MailUser user, TriState read, int limit, int offset) {
            return supplyAsync(() -> JdbcDataStore.this.getMailsSync(user, read, limit, offset));
        }

        @Override
        public CompletableFuture<List<StoredMail>> queryMails(MailUser owner, MailQuery query) {
            return supplyAsync(() -> JdbcDataStore.this.queryMails(owner, query));
        }

        @Override
        public CompletableFuture<Long> countMails(MailUser owner, MailQuery query) {
            return supplyAsync(() -> JdbcDataStore.this.countMails(owner, query));
        }

        @Override
        public CompletableFuture<Integer> countMails(MailUser user, TriState read) {
            return supplyAsync(() -> JdbcDataStore.this.countMails(user, read));
        }

        @Override
        public CompletableFuture<Optional<StoredMail>> getMail(UUID id) {
            return supplyAsync(() -> JdbcDataStore.this.getMail(id));
        }

        @Override
        public CompletableFuture<List<StoredMail>> getMailsByIds(Collection<UUID> ids) {
            return supplyAsync(() -> JdbcDataStore.this.getMailsByIds(ids));
        }

        @Override
        public CompletableFuture<Void> createMail(StoredMail mail) {
            return runAsync(() -> JdbcDataStore.this.createMail(mail));
        }

        @Override
        public CompletableFuture<Void> updateMail(StoredMail mail) {
            return runAsync(() -> JdbcDataStore.this.updateMail(mail));
        }

        @Override
        public CompletableFuture<Void> updateMailContent(UUID mailId, String subject, String content) {
            return runAsync(() -> JdbcDataStore.this.updateMailContent(mailId, subject, content));
        }

        @Override
        public CompletableFuture<Integer> markMailsRead(Collection<UUID> ids, boolean read) {
            return supplyAsync(() -> JdbcDataStore.this.markMailsRead(ids, read));
        }

        @Override
        public CompletableFuture<Void> deleteMail(UUID mailId) {
            return runAsync(() -> JdbcDataStore.this.deleteMail(mailId));
        }

        @Override
        public CompletableFuture<Integer> deleteMails(Collection<UUID> ids) {
            return supplyAsync(() -> JdbcDataStore.this.deleteMails(ids));
        }

        @Override
        public CompletableFuture<Boolean> transitionCodStatus(
                UUID mailId,
                CodStatus expectedStatus,
                CodStatus newStatus,
                @Nullable LocalDateTime paidAt,
                @Nullable LocalDateTime requireNotExpiredAt) {
            return supplyAsync(() -> JdbcDataStore.this.transitionCodStatus(
                    mailId, expectedStatus, newStatus, paidAt, requireNotExpiredAt));
        }

        @Override
        public CompletableFuture<Boolean> cancelCodAndCreateReturnMail(
                UUID mailId,
                CodStatus expectedStatus,
                CodStatus newStatus,
                @Nullable StoredMail returnMail) {
            return supplyAsync(() -> JdbcDataStore.this.cancelCodAndCreateReturnMail(
                    mailId, expectedStatus, newStatus, returnMail));
        }

        @Override
        public CompletableFuture<List<StoredMail>> getExpiredPendingCodMails(LocalDateTime now) {
            return supplyAsync(() -> JdbcDataStore.this.getExpiredPendingCodMails(now));
        }

        @Override
        public CompletableFuture<List<StoredMail>> getPendingCodMailsBySender(UUID senderId) {
            return supplyAsync(() -> JdbcDataStore.this.getPendingCodMailsBySender(senderId));
        }

        @Override
        public CompletableFuture<Map<UUID, MailMetadata>> getMailMetadataBatch(Collection<UUID> mailIds) {
            return supplyAsync(() -> JdbcDataStore.this.getMailMetadataBatch(mailIds));
        }

        @Override
        public CompletableFuture<Void> setMailMetadata(UUID mailId, Key key, String value) {
            return runAsync(() -> JdbcDataStore.this.setMailMetadata(mailId, key, value));
        }

        @Override
        public CompletableFuture<Boolean> removeMailMetadata(UUID mailId, Key key) {
            return supplyAsync(() -> JdbcDataStore.this.removeMailMetadata(mailId, key));
        }

        @Override
        public CompletableFuture<Void> replaceMailMetadata(UUID mailId, MailMetadata metadata) {
            return runAsync(() -> JdbcDataStore.this.replaceMailMetadata(mailId, metadata));
        }

        @Override
        public CompletableFuture<List<StoredMail>> queryMailsByMetadata(
                List<MetadataFilter> filters, MailSort sort, int page, int pageSize) {
            return supplyAsync(() -> JdbcDataStore.this.queryMailsByMetadata(filters, sort, page, pageSize));
        }

        @Override
        public CompletableFuture<Long> countMailsByMetadata(List<MetadataFilter> filters) {
            return supplyAsync(() -> JdbcDataStore.this.countMailsByMetadata(filters));
        }

        @Override
        public CompletableFuture<LoginNotificationSummary> getLoginNotificationSummary(MailUser user) {
            return supplyAsync(() -> JdbcDataStore.this.getLoginNotificationSummary(user));
        }

        @Override
        public CompletableFuture<PlayerMailStats> getPlayerMailStats(UUID userId) {
            return supplyAsync(() -> JdbcDataStore.this.getPlayerMailStats(userId));
        }
    }

    private final class JdbcAttachmentStore implements AttachmentStore {
        @Override
        public CompletableFuture<Void> createMailAttachment(UUID mailId, StoredAttachment attachment) {
            return runAsync(() -> JdbcDataStore.this.createMailAttachment(mailId, attachment));
        }

        @Override
        public CompletableFuture<Void> deleteMailAttachment(UUID mailId, UUID attachmentId) {
            return runAsync(() -> JdbcDataStore.this.deleteMailAttachment(mailId, attachmentId));
        }

        @Override
        public CompletableFuture<Boolean> deleteMailAttachmentById(UUID mailId, UUID attachmentId) {
            return supplyAsync(() -> JdbcDataStore.this.deleteMailAttachmentById(mailId, attachmentId));
        }

        @Override
        public CompletableFuture<Void> deleteAllMailAttachments(UUID mailId) {
            return runAsync(() -> JdbcDataStore.this.deleteAllMailAttachments(mailId));
        }

        @Override
        public CompletableFuture<Void> updateMailAttachment(UUID mailId, StoredAttachment attachment) {
            return runAsync(() -> JdbcDataStore.this.updateMailAttachment(mailId, attachment));
        }

        @Override
        public CompletableFuture<Void> setMailAttachmentOpened(UUID attachmentId, boolean opened) {
            return runAsync(() -> JdbcDataStore.this.setMailAttachmentOpened(attachmentId, opened));
        }

        @Override
        public CompletableFuture<Boolean> tryClaimMailAttachment(UUID attachmentId) {
            return supplyAsync(() -> JdbcDataStore.this.tryClaimMailAttachment(attachmentId));
        }

        @Override
        public CompletableFuture<List<StoredAttachment>> getMailAttachments(UUID mailId) {
            return supplyAsync(() -> JdbcDataStore.this.getMailAttachments(mailId));
        }

        @Override
        public CompletableFuture<Map<UUID, List<StoredAttachment>>> getMailAttachmentsBatch(Collection<UUID> mailIds) {
            return supplyAsync(() -> JdbcDataStore.this.getMailAttachmentsBatch(mailIds));
        }

        @Override
        public CompletableFuture<Optional<StoredAttachment>> getMailAttachment(UUID id) {
            return supplyAsync(() -> JdbcDataStore.this.getMailAttachment(id));
        }

        @Override
        public CompletableFuture<Void> resetMailAttachmentsReceiveTime(UUID mailId, LocalDateTime receiveTime) {
            return runAsync(() -> JdbcDataStore.this.resetMailAttachmentsReceiveTime(mailId, receiveTime));
        }

        @Override
        public CompletableFuture<Boolean> resetMailAttachment(
                UUID mailId,
                UUID attachmentId,
                boolean received,
                LocalDateTime receiveTime,
                @Nullable Duration expireDuration) {
            return supplyAsync(() -> JdbcDataStore.this.resetMailAttachment(
                    mailId, attachmentId, received, receiveTime, expireDuration));
        }

        @Override
        public CompletableFuture<Integer> resetAllMailAttachments(UUID mailId, LocalDateTime receiveTime) {
            return supplyAsync(() -> JdbcDataStore.this.resetAllMailAttachments(mailId, receiveTime));
        }

        @Override
        public CompletableFuture<Void> createTemplateAttachment(UUID templateId, StoredAttachment attachment) {
            return runAsync(() -> JdbcDataStore.this.createTemplateAttachment(templateId, attachment));
        }

        @Override
        public CompletableFuture<Void> deleteTemplateAttachment(UUID templateId, UUID attachmentId) {
            return runAsync(() -> JdbcDataStore.this.deleteTemplateAttachment(templateId, attachmentId));
        }

        @Override
        public CompletableFuture<Void> deleteAllTemplateAttachments(UUID templateId) {
            return runAsync(() -> JdbcDataStore.this.deleteAllTemplateAttachments(templateId));
        }

        @Override
        public CompletableFuture<Void> updateTemplateAttachment(UUID templateId, StoredAttachment attachment) {
            return runAsync(() -> JdbcDataStore.this.updateTemplateAttachment(templateId, attachment));
        }

        @Override
        public CompletableFuture<List<StoredAttachment>> getTemplateAttachments(UUID templateId) {
            return supplyAsync(() -> JdbcDataStore.this.getTemplateAttachments(templateId));
        }

        @Override
        public CompletableFuture<Optional<StoredAttachment>> getTemplateAttachment(UUID id) {
            return supplyAsync(() -> JdbcDataStore.this.getTemplateAttachment(id));
        }
    }

    private final class JdbcNotificationStore implements NotificationStore {
        @Override
        public CompletableFuture<Void> deleteAllUserNotifications(MailUser user) {
            return runAsync(() -> JdbcDataStore.this.deleteAllUserNotification(user));
        }

        @Override
        public CompletableFuture<List<StoredMail>> getAllUserNotifications(MailUser user) {
            return supplyAsync(() -> JdbcDataStore.this.getAllUserNotification(user));
        }

        @Override
        public CompletableFuture<Map<UUID, Integer>> consumeUnreadNotificationCounts(Collection<UUID> userIds) {
            return supplyAsync(() -> JdbcDataStore.this.consumeUnreadNotificationCounts(userIds));
        }

        @Override
        public CompletableFuture<Map<String, Boolean>> getUserNotificationPreferences(UUID userId) {
            return supplyAsync(() -> JdbcDataStore.this.getUserNotificationPreferences(userId));
        }

        @Override
        public CompletableFuture<Void> setUserNotificationPreference(UUID userId, String channelId, boolean enabled) {
            return runAsync(() -> JdbcDataStore.this.setUserNotificationPreference(userId, channelId, enabled));
        }

        @Override
        public CompletableFuture<Boolean> clearUserNotificationPreference(UUID userId, String channelId) {
            return supplyAsync(() -> JdbcDataStore.this.clearUserNotificationPreference(userId, channelId));
        }
    }

    private final class JdbcTemplateStore implements TemplateStore {
        @Override
        public CompletableFuture<Void> createTemplate(StoredMailTemplate template) {
            return runAsync(() -> JdbcDataStore.this.createMailTemplate(template));
        }

        @Override
        public CompletableFuture<Void> updateTemplate(StoredMailTemplate template) {
            return runAsync(() -> JdbcDataStore.this.updateMailTemplate(template));
        }

        @Override
        public CompletableFuture<Optional<StoredMailTemplate>> getTemplate(UUID id) {
            return supplyAsync(() -> JdbcDataStore.this.getMailTemplate(id));
        }

        @Override
        public CompletableFuture<List<StoredMailTemplate>> getTemplates(int page, int pageSize) {
            return supplyAsync(() -> JdbcDataStore.this.getMailTemplates(page, pageSize));
        }

        @Override
        public CompletableFuture<Integer> countTemplates() {
            return supplyAsync(JdbcDataStore.this::countMailTemplates);
        }

        @Override
        public CompletableFuture<List<StoredMailTemplate>> getTemplatesBySender(
                MailUser sender, int page, int pageSize) {
            return supplyAsync(() -> JdbcDataStore.this.getMailTemplatesBySender(sender, page, pageSize));
        }

        @Override
        public CompletableFuture<Integer> countTemplatesBySender(MailUser sender) {
            return supplyAsync(() -> JdbcDataStore.this.countMailTemplatesBySender(sender));
        }

        @Override
        public CompletableFuture<List<StoredMailTemplate>> getAllTemplates() {
            return supplyAsync(JdbcDataStore.this::getAllMailTemplates);
        }

        @Override
        public CompletableFuture<Void> deleteTemplate(UUID templateId) {
            return runAsync(() -> JdbcDataStore.this.deleteMailTemplate(templateId));
        }

        @Override
        public CompletableFuture<MailMetadata> getTemplateMetadata(UUID templateId) {
            return supplyAsync(() -> JdbcDataStore.this.getTemplateMetadata(templateId));
        }

        @Override
        public CompletableFuture<List<String>> getAllTemplateSubjects() {
            return supplyAsync(JdbcDataStore.this::getAllTemplateSubjects);
        }

        @Override
        public CompletableFuture<Optional<StoredMailTemplate>> getTemplateBySubject(
                String subject, boolean ignoreCase) {
            return supplyAsync(() -> JdbcDataStore.this.getMailTemplateBySubject(subject, ignoreCase));
        }

        @Override
        public CompletableFuture<Boolean> existsTemplateBySubject(String subject) {
            return supplyAsync(() -> JdbcDataStore.this.existsMailTemplateBySubject(subject));
        }

        @Override
        public CompletableFuture<List<StoredMailTemplate>> getActiveAutoSendTemplates(LocalDateTime now) {
            return supplyAsync(() -> JdbcDataStore.this.getActiveAutoSendTemplates(now));
        }

        @Override
        public CompletableFuture<List<AutoSendTemplateHeader>> getActiveAutoSendTemplateHeaders(LocalDateTime now) {
            return supplyAsync(() -> JdbcDataStore.this.getActiveAutoSendTemplateHeaders(now));
        }

        @Override
        public CompletableFuture<Map<UUID, StoredMailTemplate>> getTemplatesByIds(Collection<UUID> ids) {
            return supplyAsync(() -> JdbcDataStore.this.getMailTemplatesByIds(ids));
        }

        @Override
        public CompletableFuture<Void> createUserTemplate(MailUser user, UUID templateId, int interval) {
            return runAsync(() -> JdbcDataStore.this.createUserTemplate(user, templateId, interval));
        }

        @Override
        public CompletableFuture<Void> deleteUserTemplate(MailUser user, UUID templateId, int interval) {
            return runAsync(() -> JdbcDataStore.this.deleteUserTemplate(user, templateId, interval));
        }

        @Override
        public CompletableFuture<Boolean> hasUserTemplate(MailUser user, UUID templateId, int interval) {
            return supplyAsync(() -> JdbcDataStore.this.hasUserTemplate(user, templateId, interval));
        }

        @Override
        public CompletableFuture<Optional<LocalDateTime>> getUserTemplateTime(
                MailUser user, UUID templateId, int interval) {
            return supplyAsync(() -> JdbcDataStore.this.getUserTemplateTime(user, templateId, interval));
        }

        @Override
        public CompletableFuture<List<UserTemplateEntry>> getUserTemplates(MailUser user, int page) {
            return supplyAsync(() -> JdbcDataStore.this.getUserTemplates(user, page));
        }

        @Override
        public CompletableFuture<List<MailUser>> getUserTemplatesByTemplate(
                UUID templateId, int interval, int page) {
            return supplyAsync(() -> JdbcDataStore.this.getUserTemplatesByTemplate(templateId, interval, page));
        }

        @Override
        public CompletableFuture<Map<UserTemplateKey, LocalDateTime>> getUserTemplateTimesBatch(
                Collection<UUID> userIds, Collection<UUID> templateIds) {
            return supplyAsync(() -> JdbcDataStore.this.getUserTemplateTimesBatch(userIds, templateIds));
        }

        @Override
        public CompletableFuture<Boolean> tryDeliverAutoSendMail(
                MailUser user, UUID templateId, int interval, @Nullable Duration expectedInterval, StoredMail mail) {
            return supplyAsync(() -> JdbcDataStore.this.tryDeliverAutoSendMail(
                    user, templateId, interval, expectedInterval, mail));
        }
    }

    private final class JdbcAnnouncementStore implements AnnouncementStore {
        @Override
        public CompletableFuture<Void> createAnnouncement(StoredTemplateAnnouncement announcement) {
            return runAsync(() -> JdbcDataStore.this.createTemplateAnnouncement(announcement));
        }

        @Override
        public CompletableFuture<Optional<StoredTemplateAnnouncement>> getAnnouncement(UUID announcementId) {
            return supplyAsync(() -> JdbcDataStore.this.getTemplateAnnouncement(announcementId));
        }

        @Override
        public CompletableFuture<List<StoredTemplateAnnouncement>> getAnnouncements(int page, int pageSize) {
            return supplyAsync(() -> JdbcDataStore.this.getTemplateAnnouncements(page, pageSize));
        }

        @Override
        public CompletableFuture<Long> countAnnouncements() {
            return supplyAsync(JdbcDataStore.this::countTemplateAnnouncements);
        }

        @Override
        public CompletableFuture<List<StoredTemplateAnnouncement>> getAnnouncementsByTemplate(
                UUID templateId, int page, int pageSize) {
            return supplyAsync(() -> JdbcDataStore.this.getTemplateAnnouncementsByTemplate(
                    templateId, page, pageSize));
        }

        @Override
        public CompletableFuture<Long> countAnnouncementsByTemplate(UUID templateId) {
            return supplyAsync(() -> JdbcDataStore.this.countTemplateAnnouncementsByTemplate(templateId));
        }

        @Override
        public CompletableFuture<List<StoredTemplateAnnouncement>> getActiveAnnouncements(LocalDateTime now) {
            return supplyAsync(() -> JdbcDataStore.this.getActiveTemplateAnnouncements(now));
        }

        @Override
        public CompletableFuture<Long> countActiveAnnouncementsByTemplate(UUID templateId, LocalDateTime now) {
            return supplyAsync(() -> JdbcDataStore.this.countActiveTemplateAnnouncementsByTemplate(templateId, now));
        }

        @Override
        public CompletableFuture<Boolean> cancelAnnouncement(UUID announcementId, LocalDateTime cancelledAt) {
            return supplyAsync(() -> JdbcDataStore.this.cancelTemplateAnnouncement(announcementId, cancelledAt));
        }

        @Override
        public CompletableFuture<Boolean> tryDeliverAnnouncementMail(
                MailUser user, StoredTemplateAnnouncement announcement, StoredMail mail) {
            return supplyAsync(() -> JdbcDataStore.this.tryDeliverAnnouncementMail(user, announcement, mail));
        }

        @Override
        public CompletableFuture<BatchDeliveryResult> tryDeliverAnnouncementMailBatch(
                StoredTemplateAnnouncement announcement, List<DeliveryEntry> deliveries) {
            return supplyAsync(() -> JdbcDataStore.this.tryDeliverAnnouncementMailBatch(announcement, deliveries));
        }

        @Override
        public CompletableFuture<Set<UUID>> getDeliveredAnnouncementIds(
                UUID userId, Collection<UUID> announcementIds) {
            return supplyAsync(() -> JdbcDataStore.this.getDeliveredAnnouncementIds(userId, announcementIds));
        }
    }
}
