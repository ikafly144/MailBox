package net.sabafly.mailbox.api.model;

/**
 * Payment lifecycle status for a Cash on Delivery (COD) mail.
 */
public enum CodStatus {
    /**
     * Regular mail with no COD payment required.
     */
    NONE,
    /**
     * COD mail awaiting payment from the receiver.
     */
    PENDING,
    /**
     * COD mail that has been paid by the receiver; attachments may be claimed.
     */
    PAID,
    /**
     * COD mail rejected by the receiver and returned to the sender.
     */
    REJECTED,
    /**
     * COD mail whose payment deadline elapsed and was returned to the sender.
     */
    EXPIRED
}
