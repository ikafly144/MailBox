package net.sabafly.mailbox.api.query;

/**
 * Filter on Cash on Delivery (COD) status of mails.
 */
public enum CodFilter {
    ALL,
    PENDING,
    PAID,
    COD_ONLY,
    NON_COD
}
