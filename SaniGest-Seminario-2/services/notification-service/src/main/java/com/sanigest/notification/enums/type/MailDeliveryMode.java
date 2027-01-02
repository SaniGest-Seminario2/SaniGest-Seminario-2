package com.sanigest.notification.enums.type;

/**
 * Notification Service's email delivery mode ({@code notification.mail.mode}).
 * <p>
 * At this stage only {@link #CAPTURE} exists: every email goes to a development capture SMTP server (Mailpit) and
 * never leaves for the Internet. An unknown value (e.g. {@code REAL}) makes startup fail: enabling an external
 * provider will require adding a new mode explicitly, with its own validation and infrastructure, not an environment
 * variable.
 */
public enum MailDeliveryMode {

    /** Local capture SMTP (Mailpit): without authentication, without TLS and only to authorized local hosts. */
    CAPTURE
}
