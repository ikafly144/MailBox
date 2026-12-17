package net.sabafly.mailbox.api.exception;

import net.sabafly.mailbox.api.model.MailUser;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.UUID;

/**
 * Unchecked exception thrown (or completed exceptionally in futures) by MailBox
 * API operations.
 */
public class MailException extends RuntimeException {

    /**
     * Structured error categories for MailBox API failures.
     */
    public enum ErrorCode {
        USER_NOT_FOUND,
        USER_ALREADY_EXISTS,
        USER_DISABLED,
        MAIL_NOT_FOUND,
        MAILBOX_FULL,
        ATTACHMENT_NOT_FOUND,
        ATTACHMENT_UNCLAIMABLE,
        TEMPLATE_NOT_FOUND,
        TEMPLATE_ALREADY_EXISTS,
        ANNOUNCEMENT_NOT_FOUND,
        INSUFFICIENT_FUNDS,
        MISSING_REQUIREMENTS,
        PERMISSION_DENIED,
        CANCELLED,
        DATABASE_ERROR,
        COD_DISABLED,
        COD_INVALID_AMOUNT,
        COD_PAYMENT_REQUIRED,
        COD_STATE_INVALID,
        UNSUPPORTED_OPERATION
    }

    private final ErrorCode errorCode;

    public MailException(ErrorCode errorCode, String message) {
        super(Objects.requireNonNull(message, "message"));
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode");
    }

    public MailException(ErrorCode errorCode, String message, @Nullable Throwable cause) {
        super(Objects.requireNonNull(message, "message"), cause);
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode");
    }

    public ErrorCode errorCode() {
        return errorCode;
    }

    public static MailException userNotFound(String detail) {
        return new MailException(ErrorCode.USER_NOT_FOUND, "User not found: " + detail);
    }

    public static MailException userAlreadyExists(String detail) {
        return new MailException(ErrorCode.USER_ALREADY_EXISTS, "User already exists: " + detail);
    }

    public static MailException userDisabled(String detail) {
        return new MailException(ErrorCode.USER_DISABLED, "User is disabled: " + detail);
    }

    public static MailException mailNotFound(UUID mailId) {
        return new MailException(ErrorCode.MAIL_NOT_FOUND, "Mail not found: " + mailId);
    }

    public static MailException mailboxFull(MailUser receiver) {
        return new MailException(ErrorCode.MAILBOX_FULL,
                "Receiver's mailbox is full: " + receiver.key().asMinimalString());
    }

    public static MailException attachmentNotFound(UUID attachmentId) {
        return new MailException(ErrorCode.ATTACHMENT_NOT_FOUND, "Attachment not found: " + attachmentId);
    }

    public static MailException attachmentUnclaimable(String reason) {
        return new MailException(ErrorCode.ATTACHMENT_UNCLAIMABLE, "Attachment cannot be claimed: " + reason);
    }

    public static MailException templateNotFound(String detail) {
        return new MailException(ErrorCode.TEMPLATE_NOT_FOUND, "Template not found: " + detail);
    }

    public static MailException templateAlreadyExists(String subject) {
        return new MailException(ErrorCode.TEMPLATE_ALREADY_EXISTS, "Template already exists: " + subject);
    }

    public static MailException announcementNotFound(UUID announcementId) {
        return new MailException(ErrorCode.ANNOUNCEMENT_NOT_FOUND, "Announcement not found: " + announcementId);
    }

    public static MailException insufficientFunds(String detail) {
        return new MailException(ErrorCode.INSUFFICIENT_FUNDS, "Insufficient funds: " + detail);
    }

    public static MailException missingRequirements(String detail) {
        return new MailException(ErrorCode.MISSING_REQUIREMENTS, "Missing attachment requirements: " + detail);
    }

    public static MailException permissionDenied(String detail) {
        return new MailException(ErrorCode.PERMISSION_DENIED, "Permission denied: " + detail);
    }

    public static MailException cancelled(String detail) {
        return new MailException(ErrorCode.CANCELLED, "Operation cancelled: " + detail);
    }

    public static MailException databaseError(String detail, @Nullable Throwable cause) {
        return new MailException(ErrorCode.DATABASE_ERROR, detail, cause);
    }

    public static MailException codDisabled(String detail) {
        return new MailException(ErrorCode.COD_DISABLED, "COD is disabled: " + detail);
    }

    public static MailException codInvalidAmount(String detail) {
        return new MailException(ErrorCode.COD_INVALID_AMOUNT, "Invalid COD amount: " + detail);
    }

    public static MailException codPaymentRequired(UUID mailId) {
        return new MailException(ErrorCode.COD_PAYMENT_REQUIRED, "COD payment required for mail: " + mailId);
    }

    public static MailException codStateInvalid(String detail) {
        return new MailException(ErrorCode.COD_STATE_INVALID, "Invalid COD state: " + detail);
    }

    public static MailException unsupportedOperation(String detail) {
        return new MailException(ErrorCode.UNSUPPORTED_OPERATION, "Unsupported operation: " + detail);
    }
}
