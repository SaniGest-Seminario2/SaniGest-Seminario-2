package com.sanigest.notification.mail;

import com.sanigest.notification.dtos.RenderedEmail;
import com.sanigest.notification.dtos.EmailDeliveryResult;

/**
 * Delivers an <b>already rendered</b> email to an SMTP server. Minimal abstraction so that the future
 * {@code NotificationDeliveryWorker} does not depend on the provider: changing it does not touch the business logic.
 * <p>
 * Responsibilities: validate the {@link RenderedEmail} (recipient, subject, content), build the message with the
 * configured sender, deliver it and return the server's acceptance, or throw {@link MailDeliveryException} with a
 * controlled reason ({@link MailDeliveryFailure}).
 * <p>
 * It does <b>not</b> render templates, decrypt tokens, generate links, query PostgreSQL, open transactions, change
 * the {@code Notification}'s status, retry, or talk to Kafka, Keycloak, Company Service or User Service.
 * Each call is <b>one</b> attempt to <b>one</b> recipient.
 */
public interface EmailSender {

    /**
     * @return the message's acceptance by the SMTP server (never {@code null})
     * @throws MailDeliveryException if it was not sent or if the result is unknown
     * ({@link MailDeliveryFailure.Disposition#UNKNOWN})
     */
    EmailDeliveryResult send(RenderedEmail email);
}
