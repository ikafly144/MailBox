package net.sabafly.mailBox.database.impl;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.util.TriState;
import net.sabafly.mailBox.database.Database;
import net.sabafly.mailBox.database.ItemCodec;
import net.sabafly.mailBox.database.UserConverter;
import net.sabafly.mailBox.mail.IAttachment;
import net.sabafly.mailBox.mail.MailImpl;
import net.sabafly.mailBox.mail.MailTemplateImpl;
import net.sabafly.mailBox.mail.SystemMailUser;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.CodStatus;
import net.sabafly.mailbox.api.model.MailMetadata;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.query.AttachmentFilter;
import net.sabafly.mailbox.api.query.CodFilter;
import net.sabafly.mailbox.api.query.MailQuery;
import net.sabafly.mailbox.api.query.MailSort;
import net.sabafly.mailbox.api.query.MetadataFilter;
import net.sabafly.mailbox.api.query.ReadFilter;
import org.apache.commons.dbutils.QueryRunner;
import org.apache.commons.lang3.tuple.Pair;
import org.bukkit.inventory.ItemStack;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.UUID;

@NullMarked
public abstract class Base implements Database {

    private static final Logger LOGGER = LoggerFactory.getLogger(Base.class);

    private final ItemCodec itemCodec;
    private final QueryRunner runner = new QueryRunner();

    private static final String CREATE_TABLE_USERS = """
            CREATE TABLE IF NOT EXISTS mailbox_users (
                uuid VARCHAR(36) PRIMARY KEY,
                user_data LONGBLOB DEFAULT NULL,
                address TEXT DEFAULT NULL UNIQUE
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

    protected Base() {
        this(ItemCodec.BUKKIT);
    }

    protected Base(ItemCodec itemCodec) {
        this.itemCodec = Objects.requireNonNull(itemCodec, "itemCodec");
    }

    public abstract Connection getConnection();

    @Override
    public void setup() {
        try (Connection conn = getConnection()) {
            runner.execute(conn, CREATE_TABLE_USERS);
            runner.execute(conn, CREATE_TABLE_MAILS);
            runner.execute(conn, CREATE_TABLE_MAIL_ATTACHMENTS);
            runner.execute(conn, CREATE_TABLE_TEMPLATES);
            runner.execute(conn, CREATE_TABLE_TEMPLATE_ATTACHMENTS);
            runner.execute(conn, CREATE_TABLE_USER_TEMPLATE);
            runner.execute(conn, CREATE_TABLE_USER_NOTIFICATION);
            runner.execute(conn, CREATE_TABLE_MAIL_METADATA);
            runner.execute(conn, CREATE_TABLE_TEMPLATE_METADATA);
        } catch (SQLException e) {
            LOGGER.error("Failed to create database tables", e);
            throw MailException.databaseError("Failed to create database tables", e);
        }
        reload();
    }

    @SuppressWarnings("PrimitiveArrayArgumentToVarargsMethod")
    @Override
    public void reload() {
        try (Connection conn = getConnection()) {
            runner.execute(conn,
                    "ALTER TABLE mailbox_mail_attachments ADD COLUMN IF NOT EXISTS preview_item LONGBLOB DEFAULT NULL");
            runner.execute(conn, "ALTER TABLE mailbox_mail_attachments DROP COLUMN IF EXISTS item_type");
            int nullMailPreviews = runner.query(conn,
                    "SELECT COUNT(*) FROM mailbox_mail_attachments WHERE preview_item IS NULL",
                    rs -> rs.next() ? rs.getInt(1) : 0);
            if (nullMailPreviews > 0) {
                runner.execute(conn, "UPDATE mailbox_mail_attachments SET preview_item = ? WHERE preview_item IS NULL",
                        itemCodec.fallbackPreviewBytes());
            }

            runner.execute(conn,
                    "ALTER TABLE mailbox_template_attachments ADD COLUMN IF NOT EXISTS preview_item LONGBLOB DEFAULT NULL");
            runner.execute(conn, "ALTER TABLE mailbox_template_attachments DROP COLUMN IF EXISTS item_type");
            int nullTemplatePreviews = runner.query(conn,
                    "SELECT COUNT(*) FROM mailbox_template_attachments WHERE preview_item IS NULL",
                    rs -> rs.next() ? rs.getInt(1) : 0);
            if (nullTemplatePreviews > 0) {
                runner.execute(conn,
                        "UPDATE mailbox_template_attachments SET preview_item = ? WHERE preview_item IS NULL",
                        itemCodec.fallbackPreviewBytes());
            }

            runner.execute(conn, "ALTER TABLE mailbox_users ADD COLUMN IF NOT EXISTS user_data LONGBLOB DEFAULT NULL");
            runner.execute(conn, "ALTER TABLE mailbox_users ADD COLUMN IF NOT EXISTS address TEXT DEFAULT NULL UNIQUE");

            addColumnIfMissing(conn, "mailbox_mails", "cod_price", "DOUBLE NOT NULL DEFAULT 0");
            addColumnIfMissing(conn, "mailbox_mails", "cod_status", "VARCHAR(16) NOT NULL DEFAULT 'NONE'");
            addColumnIfMissing(conn, "mailbox_mails", "cod_expires_at", "TIMESTAMP DEFAULT NULL");
            addColumnIfMissing(conn, "mailbox_mails", "cod_paid_at", "TIMESTAMP DEFAULT NULL");
            addColumnIfMissing(conn, "mailbox_templates", "cod_price", "DOUBLE NOT NULL DEFAULT 0");
            addIndexIfMissing(conn, "mailbox_mail_metadata", "idx_mailbox_mail_metadata_key", "meta_key");

            getOrCreateUser(SystemMailUser.SYSTEM_USER);
        } catch (SQLException e) {
            LOGGER.error("Failed to migrate/reload database", e);
            throw MailException.databaseError("Failed to reload database", e);
        }
    }

    private void addIndexIfMissing(Connection conn, String tableName, String indexName, String columnsSql)
            throws SQLException {
        DatabaseMetaData meta = conn.getMetaData();
        @Nullable
        String actualTableName = null;
        try (ResultSet tables = meta.getTables(conn.getCatalog(), conn.getSchema(), "%", new String[] { "TABLE" })) {
            while (tables.next()) {
                String tbl = tables.getString("TABLE_NAME");
                if (tableName.equalsIgnoreCase(tbl)) {
                    actualTableName = tbl;
                    break;
                }
            }
        }
        if (actualTableName == null) {
            actualTableName = tableName;
        }
        boolean exists = false;
        try (ResultSet rs = meta.getIndexInfo(conn.getCatalog(), conn.getSchema(), actualTableName, false, true)) {
            while (rs.next()) {
                String idx = rs.getString("INDEX_NAME");
                if (indexName.equalsIgnoreCase(idx)) {
                    exists = true;
                    break;
                }
            }
        }
        if (!exists) {
            runner.execute(conn, "CREATE INDEX " + indexName + " ON " + tableName + " (" + columnsSql + ")");
        }
    }

    private void addColumnIfMissing(Connection conn, String tableName, String columnName, String columnDefinition)
            throws SQLException {
        DatabaseMetaData meta = conn.getMetaData();
        boolean exists = false;
        try (ResultSet rs = meta.getColumns(conn.getCatalog(), conn.getSchema(), "%", "%")) {
            while (rs.next()) {
                String tbl = rs.getString("TABLE_NAME");
                String col = rs.getString("COLUMN_NAME");
                if (tableName.equalsIgnoreCase(tbl) && columnName.equalsIgnoreCase(col)) {
                    exists = true;
                    break;
                }
            }
        }
        if (!exists) {
            runner.execute(conn, "ALTER TABLE " + tableName + " ADD COLUMN " + columnName + " " + columnDefinition);
        }
    }

    @Override
    public boolean isUserExists(UUID uuid) {
        try (Connection conn = getConnection()) {
            return Boolean.TRUE.equals(runner.query(conn, "SELECT COUNT(*) FROM mailbox_users WHERE uuid = ?", rs -> {
                if (rs.next()) {
                    return rs.getInt(1) > 0;
                }
                return false;
            }, uuid.toString()));
        } catch (SQLException e) {
            LOGGER.error("Failed to check if user exists: {}", uuid, e);
            throw MailException.databaseError("Failed to check if user exists", e);
        }
    }

    private UUID sanitizeUUID(@Nullable UUID uuid) {
        return uuid == null ? SystemMailUser.SYSTEM_UUID : uuid;
    }

    @Override
    public boolean createUser(MailUser user) {
        if (isUserExists(user.id())) {
            return false;
        }
        try (Connection conn = getConnection()) {
            runner.execute(conn,
                    "INSERT INTO mailbox_users (uuid, user_data, address) VALUES (?, ?, ?)",
                    user.id().toString(), UserConverter.toJson(user), user.key().asMinimalString());
            return true;
        } catch (SQLException e) {
            LOGGER.error("Failed to create user: {}", user.id(), e);
            throw MailException.databaseError("Failed to create user", e);
        }
    }

    private @Nullable <U extends MailUser> U readUser(ResultSet rs) throws SQLException {
        UUID uuid = UUID.fromString(rs.getString("uuid"));
        InputStream stream = rs.getBinaryStream("user_data");
        if (stream == null) {
            return null;
        }
        Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8);
        @Nullable
        Key key = Optional.ofNullable(rs.getString("address")).map(Key::key).orElse(null);
        return UserConverter.readUser(uuid, reader, key);
    }

    @Override
    public <U extends MailUser> U getOrCreateUser(U user) {
        try (Connection conn = getConnection()) {
            boolean exists = Boolean.TRUE.equals(runner.query(
                    conn,
                    "SELECT 1 FROM mailbox_users WHERE uuid = ?",
                    ResultSet::next,
                    user.id().toString()));
            if (exists) {
                runner.execute(conn,
                        "UPDATE mailbox_users SET user_data = ?, address = ? WHERE uuid = ?",
                        UserConverter.toJson(user), user.key().asMinimalString(), user.id().toString());
            } else {
                runner.execute(conn,
                        "INSERT INTO mailbox_users (uuid, user_data, address) VALUES (?, ?, ?)",
                        user.id().toString(), UserConverter.toJson(user), user.key().asMinimalString());
            }
            return user;
        } catch (SQLException e) {
            LOGGER.error("Failed to register/update user: {}", user.id(), e);
            throw MailException.databaseError("Failed to register user", e);
        }
    }

    @Override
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

    @Override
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

    @Override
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

    private MailUser resolveUserCached(@Nullable UUID uuid, Map<UUID, MailUser> cache) {
        UUID sanitized = sanitizeUUID(uuid);
        MailUser cached = cache.get(sanitized);
        if (cached != null) {
            return cached;
        }
        MailUser loaded = getUser(sanitized);
        if (loaded == null) {
            loaded = SystemMailUser.SYSTEM_USER;
        }
        cache.put(sanitized, loaded);
        return loaded;
    }

    private static @Nullable UUID parseNullableUuid(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return UUID.fromString(raw);
    }

    @Override
    public SortedSet<MailImpl> getMails(MailUser user, TriState read, int limit, int offset) {
        try (Connection conn = getConnection()) {
            String sql = read != TriState.NOT_SET
                    ? "SELECT * FROM mailbox_mails WHERE receiver = ? AND is_read = ? ORDER BY sentTime DESC LIMIT ? OFFSET ?"
                    : "SELECT * FROM mailbox_mails WHERE receiver = ? ORDER BY sentTime DESC LIMIT ? OFFSET ?";
            Object[] params = read != TriState.NOT_SET
                    ? new Object[] { user.id().toString(), read.toBoolean(), limit, offset }
                    : new Object[] { user.id().toString(), limit, offset };

            List<MailImpl> loaded = runner.query(conn, sql, rs -> readMailRows(rs, user, new HashMap<>()), params);
            attachBatch(loaded);
            return new TreeSet<>(loaded);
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

    @Override
    public List<MailImpl> queryMails(MailUser owner, MailQuery query) {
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
            List<MailImpl> loaded = runner.query(conn, sql, rs -> readMailRows(rs, owner, new HashMap<>()),
                    params.toArray());
            attachBatch(loaded);
            return loaded;
        } catch (SQLException e) {
            LOGGER.error("Failed to query mails for owner: {}", owner.id(), e);
            throw MailException.databaseError("Failed to query mails", e);
        }
    }

    @Override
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

    private List<MailImpl> readMailRows(ResultSet rs, @Nullable MailUser knownReceiver, Map<UUID, MailUser> userCache)
            throws SQLException {
        if (knownReceiver != null) {
            userCache.put(knownReceiver.id(), knownReceiver);
        }
        List<MailImpl> mails = new ArrayList<>();
        while (rs.next()) {
            UUID id = UUID.fromString(rs.getString("id"));
            UUID senderId = parseNullableUuid(rs.getString("sender"));
            MailUser sender = resolveUserCached(senderId, userCache);
            UUID receiverId = UUID.fromString(rs.getString("receiver"));
            MailUser receiver = resolveUserCached(receiverId, userCache);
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
            mails.add(new MailImpl(id, sender, receiver, title, content, List.of(), isRead, sentTime, codPrice,
                    codStatus, codExpiresAt, codPaidAt));
        }
        return mails;
    }

    private void attachBatch(List<MailImpl> mails) {
        if (mails.isEmpty()) {
            return;
        }
        List<UUID> ids = mails.stream().map(MailImpl::id).toList();
        Map<UUID, List<IAttachment<?, ?>>> batch = getMailAttachmentsBatch(ids);
        Map<UUID, MailMetadata> metadataBatch = getMailMetadataBatch(ids);
        for (MailImpl mail : mails) {
            mail.setAttachments(batch.getOrDefault(mail.id(), List.of()));
            mail.setMetadata(metadataBatch.getOrDefault(mail.id(), MailMetadata.empty()));
        }
    }

    @Override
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

    @Override
    public Optional<MailImpl> getMail(UUID id) {
        try (Connection conn = getConnection()) {
            List<MailImpl> rows = runner.query(conn, "SELECT * FROM mailbox_mails WHERE id = ?",
                    rs -> readMailRows(rs, null, new HashMap<>()), id.toString());
            if (rows == null || rows.isEmpty()) {
                return Optional.empty();
            }
            attachBatch(rows);
            return Optional.of(rows.getFirst());
        } catch (SQLException e) {
            LOGGER.error("Failed to get mail: {}", id, e);
            throw MailException.databaseError("Failed to get mail", e);
        }
    }

    @Override
    public List<MailImpl> getMailsByIds(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        List<UUID> uniqueIds = ids.stream().distinct().toList();
        String placeholders = String.join(",", Collections.nCopies(uniqueIds.size(), "?"));
        Object[] params = uniqueIds.stream().map(UUID::toString).toArray();
        try (Connection conn = getConnection()) {
            List<MailImpl> rows = runner.query(
                    conn,
                    "SELECT * FROM mailbox_mails WHERE id IN (" + placeholders + ")",
                    rs -> readMailRows(rs, null, new HashMap<>()),
                    params);
            attachBatch(rows);
            return rows;
        } catch (SQLException e) {
            LOGGER.error("Failed to get mails by ids", e);
            throw MailException.databaseError("Failed to get mails by ids", e);
        }
    }

    @Override
    public void createMail(MailImpl mail) {
        try (Connection conn = getConnection()) {
            runner.execute(conn,
                    "INSERT INTO mailbox_mails (id, sender, receiver, title, content, is_read, sentTime, cod_price, cod_status, cod_expires_at, cod_paid_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    mail.id().toString(), mail.senderIdString(), mail.receiver().id().toString(),
                    mail.subject(), mail.content(), mail.read(), Timestamp.valueOf(mail.sentTime()),
                    mail.codPrice(), mail.codStatus().name(),
                    Optional.ofNullable(mail.codExpiresTime()).map(Timestamp::valueOf).orElse(null),
                    Optional.ofNullable(mail.codPaidTime()).map(Timestamp::valueOf).orElse(null));
            insertMetadataRows(conn, "mailbox_mail_metadata", "mail_id", mail.id(), mail.metadata());
            for (IAttachment<?, ?> attachment : mail.attachmentsInternal()) {
                createMailAttachment(mail, attachment);
            }
            createUserNotification(mail.receiver(), mail);
        } catch (SQLException e) {
            LOGGER.error("Failed to create mail: {}", mail.id(), e);
            throw MailException.databaseError("Failed to create mail", e);
        }
    }

    @Override
    public void updateMail(MailImpl mail) {
        try (Connection conn = getConnection()) {
            runner.execute(conn,
                    "UPDATE mailbox_mails SET sender = ?, receiver = ?, title = ?, content = ?, is_read = ?, sentTime = ?, cod_price = ?, cod_status = ?, cod_expires_at = ?, cod_paid_at = ? WHERE id = ?",
                    mail.senderIdString(), mail.receiver().id().toString(), mail.subject(), mail.content(),
                    mail.read(), Timestamp.valueOf(mail.sentTime()),
                    mail.codPrice(), mail.codStatus().name(),
                    Optional.ofNullable(mail.codExpiresTime()).map(Timestamp::valueOf).orElse(null),
                    Optional.ofNullable(mail.codPaidTime()).map(Timestamp::valueOf).orElse(null),
                    mail.id().toString());
            for (IAttachment<?, ?> attachment : mail.attachmentsInternal()) {
                updateMailAttachment(mail, attachment);
            }
        } catch (SQLException e) {
            LOGGER.error("Failed to update mail: {}", mail.id(), e);
            throw MailException.databaseError("Failed to update mail", e);
        }
    }

    @Override
    public int markMailsRead(Collection<UUID> ids, boolean read) {
        if (ids.isEmpty()) {
            return 0;
        }
        List<UUID> uniqueIds = ids.stream().distinct().toList();
        String placeholders = String.join(",", Collections.nCopies(uniqueIds.size(), "?"));
        List<Object> params = new ArrayList<>(uniqueIds.size() + 1);
        params.add(read);
        uniqueIds.forEach(id -> params.add(id.toString()));
        try (Connection conn = getConnection()) {
            return runner.execute(conn, "UPDATE mailbox_mails SET is_read = ? WHERE id IN (" + placeholders + ")",
                    params.toArray());
        } catch (SQLException e) {
            LOGGER.error("Failed to mark mails read state", e);
            throw MailException.databaseError("Failed to mark mails read state", e);
        }
    }

    @Override
    public void deleteMail(MailImpl mail) {
        deleteMails(List.of(mail.id()));
    }

    @Override
    public int deleteMails(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return 0;
        }
        List<UUID> uniqueIds = ids.stream().distinct().toList();
        String placeholders = String.join(",", Collections.nCopies(uniqueIds.size(), "?"));
        Object[] params = uniqueIds.stream().map(UUID::toString).toArray();
        try (Connection conn = getConnection()) {
            runner.execute(conn, "DELETE FROM mailbox_mail_attachments WHERE mail_id IN (" + placeholders + ")",
                    params);
            runner.execute(conn, "DELETE FROM mailbox_user_notifications WHERE mail_id IN (" + placeholders + ")",
                    params);
            runner.execute(conn, "DELETE FROM mailbox_mail_metadata WHERE mail_id IN (" + placeholders + ")",
                    params);
            return runner.execute(conn, "DELETE FROM mailbox_mails WHERE id IN (" + placeholders + ")", params);
        } catch (SQLException e) {
            LOGGER.error("Failed to delete mails", e);
            throw MailException.databaseError("Failed to delete mails", e);
        }
    }

    @Override
    public void createMailTemplate(MailTemplateImpl template) {
        try (Connection conn = getConnection()) {
            runner.execute(conn,
                    "INSERT INTO mailbox_templates (id, title, content, auto_send, sender, start_time, end_time, send_interval, permission, cod_price) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    template.id().toString(), template.subject(), template.content(), template.autoSend(),
                    template.sender().id().toString(),
                    Optional.ofNullable(template.startTime()).map(Timestamp::valueOf).orElse(null),
                    Optional.ofNullable(template.endTime()).map(Timestamp::valueOf).orElse(null),
                    template.intervalSeconds(),
                    template.permission(),
                    template.codPrice());
            insertMetadataRows(conn, "mailbox_template_metadata", "template_id", template.id(), template.metadata());
            for (IAttachment<?, ?> attachment : template.attachmentsInternal()) {
                createTemplateAttachment(template, attachment);
            }
        } catch (SQLException e) {
            LOGGER.error("Failed to create mail template: {}", template.id(), e);
            throw MailException.databaseError("Failed to create mail template", e);
        }
    }

    @Override
    public void updateMailTemplate(MailTemplateImpl template) {
        try (Connection conn = getConnection()) {
            var old = getTemplateAttachments(template);
            runner.execute(conn,
                    "UPDATE mailbox_templates SET title = ?, content = ?, auto_send = ?, sender = ?, start_time = ?, end_time = ?, send_interval = ?, permission = ?, cod_price = ? WHERE id = ?",
                    template.subject(), template.content(), template.autoSend(),
                    template.sender().id().toString(),
                    Optional.ofNullable(template.startTime()).map(Timestamp::valueOf).orElse(null),
                    Optional.ofNullable(template.endTime()).map(Timestamp::valueOf).orElse(null),
                    template.intervalSeconds(),
                    template.permission(),
                    template.codPrice(),
                    template.id().toString());
            for (IAttachment<?, ?> attachment : template.attachmentsInternal()) {
                updateTemplateAttachment(template, attachment);
            }
            old.stream()
                    .filter(a -> !template.attachmentsInternal().contains(a))
                    .forEach(a -> deleteTemplateAttachment(template, a));
        } catch (SQLException e) {
            LOGGER.error("Failed to update mail template: {}", template.id(), e);
            throw MailException.databaseError("Failed to update mail template", e);
        }
        replaceMetadataRows("mailbox_template_metadata", "template_id", template.id(), template.metadata());
    }

    private MailTemplateImpl readTemplateRow(ResultSet rs, Map<UUID, MailUser> userCache) throws SQLException {
        UUID id = UUID.fromString(rs.getString("id"));
        String title = rs.getString("title");
        String content = rs.getString("content");
        boolean autoSend = rs.getBoolean("auto_send");
        UUID senderId = parseNullableUuid(rs.getString("sender"));
        MailUser sender = resolveUserCached(senderId, userCache);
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
        MailTemplateImpl template = new MailTemplateImpl(id, title, content, List.of(), autoSend, sender, startTime,
                endTime, interval, permission, codPrice);
        template.setAttachments(getTemplateAttachments(template));
        template.setMetadata(getTemplateMetadata(id));
        return template;
    }

    @Override
    public Optional<MailTemplateImpl> getMailTemplate(UUID id) {
        try (Connection conn = getConnection()) {
            return Optional.ofNullable(runner.query(conn, "SELECT * FROM mailbox_templates WHERE id = ?", rs -> {
                if (rs.next()) {
                    return readTemplateRow(rs, new HashMap<>());
                }
                return null;
            }, id.toString()));
        } catch (SQLException e) {
            LOGGER.error("Failed to get mail template: {}", id, e);
            throw MailException.databaseError("Failed to get mail template", e);
        }
    }

    @Override
    public List<MailTemplateImpl> getMailTemplates(int page, int pageSize) {
        try (Connection conn = getConnection()) {
            return runner.query(conn, "SELECT * FROM mailbox_templates ORDER BY id LIMIT ? OFFSET ?", rs -> {
                Map<UUID, MailUser> cache = new HashMap<>();
                List<MailTemplateImpl> templates = new ArrayList<>();
                while (rs.next()) {
                    templates.add(readTemplateRow(rs, cache));
                }
                return templates;
            }, pageSize, (page - 1) * pageSize);
        } catch (SQLException e) {
            LOGGER.error("Failed to list mail templates", e);
            throw MailException.databaseError("Failed to list mail templates", e);
        }
    }

    @Override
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

    @Override
    public List<MailTemplateImpl> getMailTemplatesBySender(MailUser sender, int page, int pageSize) {
        try (Connection conn = getConnection()) {
            return runner.query(conn, "SELECT * FROM mailbox_templates WHERE sender = ? ORDER BY id LIMIT ? OFFSET ?",
                    rs -> {
                        Map<UUID, MailUser> cache = new HashMap<>();
                        cache.put(sender.id(), sender);
                        List<MailTemplateImpl> templates = new ArrayList<>();
                        while (rs.next()) {
                            templates.add(readTemplateRow(rs, cache));
                        }
                        return templates;
                    }, sender.id().toString(), pageSize, (page - 1) * pageSize);
        } catch (SQLException e) {
            LOGGER.error("Failed to list mail templates by sender: {}", sender.id(), e);
            throw MailException.databaseError("Failed to list mail templates by sender", e);
        }
    }

    @Override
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

    @Override
    public List<MailTemplateImpl> getAllMailTemplates() {
        try (Connection conn = getConnection()) {
            return runner.query(conn, "SELECT * FROM mailbox_templates", rs -> {
                Map<UUID, MailUser> cache = new HashMap<>();
                List<MailTemplateImpl> templates = new ArrayList<>();
                while (rs.next()) {
                    templates.add(readTemplateRow(rs, cache));
                }
                return templates;
            });
        } catch (SQLException e) {
            LOGGER.error("Failed to list all mail templates", e);
            throw MailException.databaseError("Failed to list all mail templates", e);
        }
    }

    @Override
    public void deleteMailTemplate(MailTemplateImpl template) {
        try (Connection conn = getConnection()) {
            deleteAllTemplateAttachments(template);
            runner.execute(conn, "DELETE FROM mailbox_template_metadata WHERE template_id = ?",
                    template.id().toString());
            runner.execute(conn, "DELETE FROM mailbox_templates WHERE id = ?", template.id().toString());
        } catch (SQLException e) {
            LOGGER.error("Failed to delete mail template: {}", template.id(), e);
            throw MailException.databaseError("Failed to delete mail template", e);
        }
    }

    private IAttachment<?, ?> deserializeAttachmentRow(ResultSet rs, boolean includeReceiveTime) throws SQLException {
        UUID id = UUID.fromString(rs.getString("id"));
        AttachmentType type = AttachmentType.valueOf(rs.getString("type"));
        String name = rs.getString("name");
        boolean received = rs.getBoolean("received");
        ItemStack previewItem = itemCodec.deserialize(rs.getBytes("preview_item"));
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
        return IAttachment.deserialize(type, id, name, received, data, previewItem, receivedTime, expireDuration,
                itemCodec);
    }

    @Override
    public void createMailAttachment(MailImpl mail, IAttachment<?, ?> attachment) {
        try (Connection conn = getConnection()) {
            runner.execute(conn,
                    "INSERT INTO mailbox_mail_attachments (id, mail_id, type, name, received, preview_item, data, receive_time, expire_duration) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    attachment.getId().toString(),
                    mail.id().toString(),
                    attachment.getType().name(),
                    attachment.getPlainName(),
                    attachment.opened(),
                    itemCodec.serialize(attachment.getPreviewItem()),
                    attachment.serialize(itemCodec),
                    Optional.ofNullable(attachment.getReceivedTime()).map(Timestamp::valueOf).orElse(null),
                    Optional.ofNullable(attachment.expireDuration()).map(Duration::getSeconds).orElse(0L));
        } catch (SQLException e) {
            LOGGER.error("Failed to create mail attachment: {}", attachment.getId(), e);
            throw MailException.databaseError("Failed to create mail attachment", e);
        }
    }

    @Override
    public void deleteMailAttachment(MailImpl mail, IAttachment<?, ?> attachment) {
        try (Connection conn = getConnection()) {
            runner.execute(conn, "DELETE FROM mailbox_mail_attachments WHERE id = ?", attachment.getId().toString());
        } catch (SQLException e) {
            LOGGER.error("Failed to delete mail attachment: {}", attachment.getId(), e);
            throw MailException.databaseError("Failed to delete mail attachment", e);
        }
    }

    @Override
    public void deleteAllMailAttachments(MailImpl mail) {
        try (Connection conn = getConnection()) {
            runner.execute(conn, "DELETE FROM mailbox_mail_attachments WHERE mail_id = ?", mail.id().toString());
        } catch (SQLException e) {
            LOGGER.error("Failed to delete attachments for mail: {}", mail.id(), e);
            throw MailException.databaseError("Failed to delete mail attachments", e);
        }
    }

    @Override
    public void updateMailAttachment(MailImpl mail, IAttachment<?, ?> attachment) {
        try (Connection conn = getConnection()) {
            runner.execute(conn,
                    "UPDATE mailbox_mail_attachments SET type = ?, name = ?, received = ?, preview_item = ?, data = ?, expire_duration = ? WHERE id = ?",
                    attachment.getType().name(),
                    attachment.getPlainName(),
                    attachment.opened(),
                    itemCodec.serialize(attachment.getPreviewItem()),
                    attachment.serialize(itemCodec),
                    Optional.ofNullable(attachment.expireDuration()).map(Duration::getSeconds).orElse(0L),
                    attachment.getId().toString());
        } catch (SQLException e) {
            LOGGER.error("Failed to update mail attachment: {}", attachment.getId(), e);
            throw MailException.databaseError("Failed to update mail attachment", e);
        }
    }

    @Override
    public List<IAttachment<?, ?>> getMailAttachments(MailImpl mail) {
        try (Connection conn = getConnection()) {
            return runner.query(conn, "SELECT * FROM mailbox_mail_attachments WHERE mail_id = ?", rs -> {
                List<IAttachment<?, ?>> attachments = new ArrayList<>();
                while (rs.next()) {
                    attachments.add(deserializeAttachmentRow(rs, true));
                }
                return attachments;
            }, mail.id().toString());
        } catch (SQLException e) {
            LOGGER.error("Failed to get mail attachments for mail: {}", mail.id(), e);
            throw MailException.databaseError("Failed to get mail attachments", e);
        }
    }

    @Override
    public Map<UUID, List<IAttachment<?, ?>>> getMailAttachmentsBatch(Collection<UUID> mailIds) {
        if (mailIds.isEmpty()) {
            return Map.of();
        }
        List<UUID> uniqueIds = mailIds.stream().distinct().toList();
        String placeholders = String.join(",", Collections.nCopies(uniqueIds.size(), "?"));
        Object[] params = uniqueIds.stream().map(UUID::toString).toArray();
        try (Connection conn = getConnection()) {
            return runner.query(conn, "SELECT * FROM mailbox_mail_attachments WHERE mail_id IN (" + placeholders + ")",
                    rs -> {
                        Map<UUID, List<IAttachment<?, ?>>> map = new LinkedHashMap<>();
                        while (rs.next()) {
                            UUID mailId = UUID.fromString(rs.getString("mail_id"));
                            map.computeIfAbsent(mailId, _ -> new ArrayList<>())
                                    .add(deserializeAttachmentRow(rs, true));
                        }
                        return map;
                    }, params);
        } catch (SQLException e) {
            LOGGER.error("Failed to batch load mail attachments", e);
            throw MailException.databaseError("Failed to batch load mail attachments", e);
        }
    }

    @Override
    public Optional<IAttachment<?, ?>> getMailAttachment(UUID id) {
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

    @Override
    public void createTemplateAttachment(MailTemplateImpl template, IAttachment<?, ?> attachment) {
        try (Connection conn = getConnection()) {
            runner.execute(conn,
                    "INSERT INTO mailbox_template_attachments (id, template_id, type, name, received, preview_item, data, expire_duration) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    attachment.getId().toString(),
                    template.id().toString(),
                    attachment.getType().name(),
                    attachment.getPlainName(),
                    attachment.opened(),
                    itemCodec.serialize(attachment.getPreviewItem()),
                    attachment.serialize(itemCodec),
                    Optional.ofNullable(attachment.expireDuration()).map(Duration::getSeconds).orElse(0L));
        } catch (SQLException e) {
            LOGGER.error("Failed to create template attachment: {}", attachment.getId(), e);
            throw MailException.databaseError("Failed to create template attachment", e);
        }
    }

    @Override
    public void deleteTemplateAttachment(MailTemplateImpl template, IAttachment<?, ?> attachment) {
        try (Connection conn = getConnection()) {
            runner.execute(conn, "DELETE FROM mailbox_template_attachments WHERE id = ?",
                    attachment.getId().toString());
        } catch (SQLException e) {
            LOGGER.error("Failed to delete template attachment: {}", attachment.getId(), e);
            throw MailException.databaseError("Failed to delete template attachment", e);
        }
    }

    @Override
    public void deleteAllTemplateAttachments(MailTemplateImpl template) {
        try (Connection conn = getConnection()) {
            runner.execute(conn, "DELETE FROM mailbox_template_attachments WHERE template_id = ?",
                    template.id().toString());
        } catch (SQLException e) {
            LOGGER.error("Failed to delete template attachments for template: {}", template.id(), e);
            throw MailException.databaseError("Failed to delete template attachments", e);
        }
    }

    @Override
    public void updateTemplateAttachment(MailTemplateImpl template, IAttachment<?, ?> attachment) {
        try (Connection conn = getConnection()) {
            int row = runner.execute(conn,
                    "UPDATE mailbox_template_attachments SET type = ?, name = ?, received = ?, preview_item = ?, data = ?, expire_duration = ? WHERE id = ?",
                    attachment.getType().name(),
                    attachment.getPlainName(),
                    attachment.opened(),
                    itemCodec.serialize(attachment.getPreviewItem()),
                    attachment.serialize(itemCodec),
                    Optional.ofNullable(attachment.expireDuration()).map(Duration::getSeconds).orElse(0L),
                    attachment.getId().toString());
            if (row == 0) {
                createTemplateAttachment(template, attachment);
            }
        } catch (SQLException e) {
            LOGGER.error("Failed to update template attachment: {}", attachment.getId(), e);
            throw MailException.databaseError("Failed to update template attachment", e);
        }
    }

    @Override
    public List<IAttachment<?, ?>> getTemplateAttachments(MailTemplateImpl template) {
        try (Connection conn = getConnection()) {
            return runner.query(conn, "SELECT * FROM mailbox_template_attachments WHERE template_id = ?", rs -> {
                List<IAttachment<?, ?>> attachments = new ArrayList<>();
                while (rs.next()) {
                    attachments.add(deserializeAttachmentRow(rs, false));
                }
                return attachments;
            }, template.id().toString());
        } catch (SQLException e) {
            LOGGER.error("Failed to get template attachments for template: {}", template.id(), e);
            throw MailException.databaseError("Failed to get template attachments", e);
        }
    }

    @Override
    public Optional<IAttachment<?, ?>> getTemplateAttachment(UUID id) {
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

    @Override
    public boolean hasUserTemplate(MailUser user, MailTemplateImpl template, int interval) {
        try (Connection conn = getConnection()) {
            return Boolean.TRUE.equals(runner.query(conn,
                    "SELECT * FROM mailbox_user_templates WHERE user_id = ? AND template_id = ? AND interval_count = ?",
                    ResultSet::next,
                    user.id().toString(), template.id().toString(), interval));
        } catch (SQLException e) {
            LOGGER.error("Failed to check user template", e);
            throw MailException.databaseError("Failed to check user template", e);
        }
    }

    @Override
    public Optional<LocalDateTime> getUserTemplateTime(MailUser user, MailTemplateImpl template, int interval) {
        try (Connection conn = getConnection()) {
            return Optional.ofNullable(runner.query(conn,
                    "SELECT received_time FROM mailbox_user_templates WHERE user_id = ? AND template_id = ? AND interval_count = ?",
                    rs -> {
                        if (rs.next()) {
                            Timestamp receivedTime = rs.getTimestamp("received_time");
                            return LocalDateTime.ofInstant(receivedTime.toInstant(), ZoneId.systemDefault());
                        }
                        return null;
                    }, user.id().toString(), template.id().toString(), interval));
        } catch (SQLException e) {
            LOGGER.error("Failed to get user template time", e);
            throw MailException.databaseError("Failed to get user template time", e);
        }
    }

    @Override
    public List<Pair<MailTemplateImpl, Integer>> getUserTemplates(MailUser user, int page) {
        try (Connection conn = getConnection()) {
            return runner.query(conn,
                    "SELECT * FROM mailbox_user_templates WHERE user_id = ? ORDER BY received_time DESC LIMIT ? OFFSET ?",
                    rs -> {
                        List<Pair<MailTemplateImpl, Integer>> templates = new ArrayList<>();
                        while (rs.next()) {
                            UUID templateId = UUID.fromString(rs.getString("template_id"));
                            MailTemplateImpl template = getMailTemplate(templateId).orElseThrow();
                            int interval = rs.getInt("interval_count");
                            templates.add(Pair.of(template, interval));
                        }
                        return templates;
                    }, user.id().toString(), PAGE_SIZE, (page - 1) * PAGE_SIZE);
        } catch (SQLException e) {
            LOGGER.error("Failed to get user templates", e);
            throw MailException.databaseError("Failed to get user templates", e);
        }
    }

    @Override
    public List<MailUser> getUserTemplatesByTemplate(MailTemplateImpl template, int interval, int page) {
        try (Connection conn = getConnection()) {
            return runner.query(conn,
                    "SELECT user_id FROM mailbox_user_templates WHERE template_id = ? AND interval_count = ? ORDER BY received_time DESC LIMIT ? OFFSET ?",
                    rs -> {
                        List<MailUser> users = new ArrayList<>();
                        while (rs.next()) {
                            UUID userId = UUID.fromString(rs.getString("user_id"));
                            MailUser user = getUser(userId);
                            if (user != null) {
                                users.add(user);
                            }
                        }
                        return users;
                    }, template.id().toString(), interval, PAGE_SIZE, (page - 1) * PAGE_SIZE);
        } catch (SQLException e) {
            LOGGER.error("Failed to get user templates by template", e);
            throw MailException.databaseError("Failed to get user templates by template", e);
        }
    }

    @Override
    public void createUserTemplate(MailUser user, MailTemplateImpl template, int interval) {
        try (Connection conn = getConnection()) {
            runner.execute(conn,
                    "INSERT INTO mailbox_user_templates (user_id, template_id, interval_count, received_time) VALUES (?, ?, ?, ?)",
                    user.id().toString(), template.id().toString(), interval,
                    Timestamp.from(LocalDateTime.now().atZone(ZoneId.systemDefault()).toInstant()));
        } catch (SQLException e) {
            LOGGER.error("Failed to create user template", e);
            throw MailException.databaseError("Failed to create user template", e);
        }
    }

    @Override
    public void deleteUserTemplate(MailUser user, MailTemplateImpl template, int interval) {
        try (Connection conn = getConnection()) {
            runner.execute(conn,
                    "DELETE FROM mailbox_user_templates WHERE user_id = ? AND template_id = ? AND interval_count = ?",
                    user.id().toString(), template.id().toString(), interval);
        } catch (SQLException e) {
            LOGGER.error("Failed to delete user template", e);
            throw MailException.databaseError("Failed to delete user template", e);
        }
    }

    protected void createUserNotification(MailUser user, MailImpl mail) {
        try (Connection conn = getConnection()) {
            runner.execute(conn,
                    "INSERT INTO mailbox_user_notifications (user_id, mail_id, sent_time) VALUES (?, ?, ?)",
                    user.id().toString(), mail.id().toString(),
                    Timestamp.from(LocalDateTime.now().atZone(ZoneId.systemDefault()).toInstant()));
        } catch (SQLException e) {
            LOGGER.error("Failed to create user notification", e);
            throw MailException.databaseError("Failed to create user notification", e);
        }
    }

    @Override
    public void deleteAllUserNotification(MailUser user) {
        try (Connection conn = getConnection()) {
            runner.execute(conn, "DELETE FROM mailbox_user_notifications WHERE user_id = ?", user.id().toString());
        } catch (SQLException e) {
            LOGGER.error("Failed to delete user notifications", e);
            throw MailException.databaseError("Failed to delete user notifications", e);
        }
    }

    @Override
    public List<MailImpl> getAllUserNotification(MailUser user) {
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
            return getMailsByIds(mailIds);
        } catch (SQLException e) {
            LOGGER.error("Failed to get user notifications", e);
            throw MailException.databaseError("Failed to get user notifications", e);
        }
    }

    @Override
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

    @Override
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

    @Override
    public List<MailImpl> getExpiredPendingCodMails(LocalDateTime now) {
        try (Connection conn = getConnection()) {
            List<MailImpl> loaded = runner.query(conn,
                    "SELECT * FROM mailbox_mails WHERE cod_status = 'PENDING' AND cod_expires_at IS NOT NULL AND cod_expires_at <= ?",
                    rs -> readMailRows(rs, null, new HashMap<>()),
                    Timestamp.valueOf(now));
            attachBatch(loaded);
            return loaded;
        } catch (SQLException e) {
            LOGGER.error("Failed to query expired pending COD mails", e);
            throw MailException.databaseError("Failed to query expired pending COD mails", e);
        }
    }

    @Override
    public Map<UUID, MailMetadata> getMailMetadataBatch(Collection<UUID> mailIds) {
        if (mailIds.isEmpty()) {
            return Map.of();
        }
        List<UUID> uniqueIds = mailIds.stream().distinct().toList();
        String placeholders = String.join(",", Collections.nCopies(uniqueIds.size(), "?"));
        Object[] params = uniqueIds.stream().map(UUID::toString).toArray();
        try (Connection conn = getConnection()) {
            return runner.query(
                    conn,
                    "SELECT mail_id, meta_key, meta_value FROM mailbox_mail_metadata WHERE mail_id IN ("
                            + placeholders + ") ORDER BY mail_id, meta_key",
                    rs -> {
                        Map<UUID, MailMetadata.Builder> builders = new LinkedHashMap<>();
                        while (rs.next()) {
                            UUID mailId = UUID.fromString(rs.getString("mail_id"));
                            Key key = parseMetadataKey(rs.getString("meta_key"));
                            String value = rs.getString("meta_value");
                            if (key != null && value != null) {
                                builders.computeIfAbsent(mailId, _ -> MailMetadata.builder()).put(key, value);
                            }
                        }
                        Map<UUID, MailMetadata> result = new LinkedHashMap<>();
                        for (Map.Entry<UUID, MailMetadata.Builder> entry : builders.entrySet()) {
                            result.put(entry.getKey(), entry.getValue().build());
                        }
                        return result;
                    },
                    params);
        } catch (SQLException e) {
            LOGGER.error("Failed to batch load mail metadata", e);
            throw MailException.databaseError("Failed to batch load mail metadata", e);
        }
    }

    @Override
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

    @Override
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

    @Override
    public void replaceMailMetadata(UUID mailId, MailMetadata metadata) {
        replaceMetadataRows("mailbox_mail_metadata", "mail_id", mailId, metadata);
    }

    @Override
    public MailMetadata getTemplateMetadata(UUID templateId) {
        try (Connection conn = getConnection()) {
            return runner.query(
                    conn,
                    "SELECT meta_key, meta_value FROM mailbox_template_metadata WHERE template_id = ? ORDER BY meta_key",
                    rs -> {
                        MailMetadata.Builder builder = MailMetadata.builder();
                        while (rs.next()) {
                            Key key = parseMetadataKey(rs.getString("meta_key"));
                            String value = rs.getString("meta_value");
                            if (key != null && value != null) {
                                builder.put(key, value);
                            }
                        }
                        return builder.build();
                    },
                    templateId.toString());
        } catch (SQLException e) {
            LOGGER.error("Failed to load template metadata for template {}", templateId, e);
            throw MailException.databaseError("Failed to load template metadata", e);
        }
    }

    @Override
    public List<MailImpl> queryMailsByMetadata(List<MetadataFilter> filters, MailSort sort, int page, int pageSize) {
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
            List<MailImpl> loaded = runner.query(conn, sql, rs -> readMailRows(rs, null, new HashMap<>()),
                    params.toArray());
            attachBatch(loaded);
            return loaded;
        } catch (SQLException e) {
            LOGGER.error("Failed to query mails by metadata", e);
            throw MailException.databaseError("Failed to query mails by metadata", e);
        }
    }

    @Override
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

    @FunctionalInterface
    private interface SqlWork {
        void execute(Connection conn) throws SQLException;
    }

    private void runInTransaction(SqlWork work) throws SQLException {
        try (Connection conn = getConnection()) {
            boolean prevAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                work.execute(conn);
                conn.commit();
            } catch (SQLException e) {
                try {
                    conn.rollback();
                } catch (SQLException rollbackEx) {
                    e.addSuppressed(rollbackEx);
                }
                throw e;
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

    private void replaceMetadataRows(String tableName, String idColumn, UUID ownerId, MailMetadata metadata) {
        try {
            runInTransaction(conn -> {
                runner.execute(conn, "DELETE FROM " + tableName + " WHERE " + idColumn + " = ?", ownerId.toString());
                insertMetadataRows(conn, tableName, idColumn, ownerId, metadata);
            });
        } catch (SQLException e) {
            LOGGER.error("Failed to replace metadata in {} for {}", tableName, ownerId, e);
            throw MailException.databaseError("Failed to replace metadata", e);
        }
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
        for (Map.Entry<Key, String> entry : metadata.asMap().entrySet()) {
            runner.execute(conn, sql, ownerIdStr, entry.getKey().asString(), entry.getValue());
        }
    }

    @SuppressWarnings("PatternValidation")
    private static @Nullable Key parseMetadataKey(@Nullable String rawKey) {
        if (rawKey == null || rawKey.isBlank() || !Key.parseable(rawKey)) {
            LOGGER.warn("Ignoring invalid metadata key in database: {}", rawKey);
            return null;
        }
        return Key.key(rawKey);
    }
}
