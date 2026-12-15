package net.sabafly.mailbox.api.model;

import com.google.common.base.Preconditions;
import net.kyori.adventure.key.Key;

import java.util.Objects;

/**
 * Reserved metadata keys populated and managed by MailBox itself.
 *
 * <p>All keys in the {@value #NAMESPACE} namespace are read-only for external
 * plugins. External callers may read and query mails using these keys, but
 * attempting to set, modify, or remove keys in this namespace via public APIs
 * will fail with an {@link IllegalArgumentException}.
 */
public final class MailMetadataKeys {

    /**
     * Reserved metadata namespace owned by MailBox.
     */
    public static final String NAMESPACE = "mailbox";

    /**
     * Origin/channel through which the mail was created.
     */
    public static final Key SOURCE = Key.key(NAMESPACE, "source");

    public static final String SOURCE_PLAYER = "player";
    public static final String SOURCE_API = "api";
    public static final String SOURCE_TEMPLATE = "template";
    public static final String SOURCE_TEMPLATE_AUTO = "template_auto";
    public static final String SOURCE_TEMPLATE_ANNOUNCE = "template_announce";
    public static final String SOURCE_COD_PAYOUT = "cod_payout";
    public static final String SOURCE_COD_RETURN = "cod_return";
    public static final String SOURCE_ADMIN = "admin";

    /**
     * UUID of the template used to generate this mail, when applicable.
     */
    public static final Key TEMPLATE_ID = Key.key(NAMESPACE, "template_id");

    /**
     * Auto-send interval index recorded for scheduled template deliveries.
     */
    public static final Key TEMPLATE_INTERVAL = Key.key(NAMESPACE, "template_interval");

    /**
     * UUID of the {@link TemplateAnnouncement} that generated this mail, when applicable.
     */
    public static final Key ANNOUNCEMENT_ID = Key.key(NAMESPACE, "announcement_id");

    /**
     * UUID of the original mail to which this mail is a reply.
     */
    public static final Key REPLY_TO = Key.key(NAMESPACE, "reply_to");

    /**
     * UUID of the related COD mail for payout and return notifications.
     */
    public static final Key RELATED_MAIL_ID = Key.key(NAMESPACE, "related_mail_id");

    /**
     * Reason code for a COD return mail ({@value #COD_RETURN_REASON_REJECTED} or
     * {@value #COD_RETURN_REASON_EXPIRED}).
     */
    public static final Key COD_RETURN_REASON = Key.key(NAMESPACE, "cod_return_reason");

    public static final String COD_RETURN_REASON_REJECTED = "rejected";
    public static final String COD_RETURN_REASON_EXPIRED = "expired";

    /**
     * UUID of the player who paid for a COD mail, stored on the payout mail.
     */
    public static final Key COD_BUYER_ID = Key.key(NAMESPACE, "cod_buyer_id");

    /**
     * Gross COD price paid before tax deduction, stored on the payout mail.
     */
    public static final Key COD_GROSS_AMOUNT = Key.key(NAMESPACE, "cod_gross_amount");

    /**
     * Tax deducted from a COD payment, stored on the payout mail.
     */
    public static final Key COD_TAX_AMOUNT = Key.key(NAMESPACE, "cod_tax_amount");

    /**
     * Net payout credited to the seller's payout mail after tax deduction.
     */
    public static final Key COD_NET_AMOUNT = Key.key(NAMESPACE, "cod_net_amount");

    /**
     * Total Vault fee charged when a player sent this mail.
     */
    public static final Key SEND_FEE = Key.key(NAMESPACE, "send_fee");

    /**
     * Name of the world the sending player was in when sending this mail.
     */
    public static final Key SENDER_WORLD = Key.key(NAMESPACE, "sender_world");

    private MailMetadataKeys() {
    }

    /**
     * Returns {@code true} if the given key belongs to the reserved
     * {@value #NAMESPACE} namespace.
     *
     * @param key metadata key to inspect
     * @return whether the key is reserved for internal MailBox use
     */
    public static boolean isReserved(Key key) {
        Objects.requireNonNull(key, "key");
        return NAMESPACE.equals(key.namespace());
    }

    /**
     * Validates that the given key does not belong to the reserved
     * {@value #NAMESPACE} namespace.
     *
     * @param key metadata key to validate
     * @throws IllegalArgumentException if the key is in the reserved namespace
     */
    public static void requireNotReserved(Key key) {
        Objects.requireNonNull(key, "key");
        Preconditions.checkArgument(
                !isReserved(key),
                "Metadata namespace '%s' is reserved for MailBox internal use: %s",
                NAMESPACE,
                key.asString());
    }
}
