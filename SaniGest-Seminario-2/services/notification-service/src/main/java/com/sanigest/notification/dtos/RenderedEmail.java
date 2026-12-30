package com.sanigest.notification.dtos;


import java.util.Objects;
import java.util.UUID;

/**
 * Email fully rendered and still <b>not sent</b>, for {@code EmailSender}
 * ({@code multipart/alternative} with {@link #textBody()} and {@link #htmlBody()}).
 * <ul>
 *   <li>Only what delivery needs: recipient (from {@code Notification.recipient}), validated subject, HTML and
 *       text bodies, and for traceability {@code notificationId} and the template used. The sender and the other
 *       headers are set by the emitter from its configuration ({@code notification.mail.*}), never from the event's
 *       data; only {@link #replyTo()} can come from it, to answer whoever wrote to SaniGest. There is no CC/BCC or additional recipients.</li>
 *   <li><b>Sensitive material:</b> both bodies contain the invitation link with the original token (it must reach the
 *       recipient). {@link #toString()} shows neither bodies, subject nor recipient.</li>
 *   <li>It is not {@link java.io.Serializable}, is not a JPA entity, has no JavaBean getters (a JSON serializer finds no
 *       properties) and must not be persisted, cached, published to Kafka or returned over REST or gRPC.</li>
 *   <li>Short life: the emitter must use it and discard it immediately. {@link String}s are immutable and cannot be
 *       erased from memory; they stay until the garbage collector reclaims them.</li>
 * </ul>
 */
public final class RenderedEmail {

    private final UUID notificationId;
    private final TemplateIdentifier template;
    private final String recipient;
    private final String subject;
    private final String htmlBody;
    private final String textBody;
    private final InlineImage image;
    private final String replyTo;

    /** PNG that the HTML shows with {@code cid:<contentId>}: it goes inside the email, it is not downloaded from anywhere. */
    public record InlineImage(String contentId, byte[] png) {
        public InlineImage {
            requireText(contentId, "contentId");
            Objects.requireNonNull(png, "png");
        }
    }

    public RenderedEmail(UUID notificationId, TemplateIdentifier template, String recipient, String subject,
                         String htmlBody, String textBody) {
        this(notificationId, template, recipient, subject, htmlBody, textBody, null);
    }

    /** @param image the HTML's image; {@code null} if it has none */
    public RenderedEmail(UUID notificationId, TemplateIdentifier template, String recipient, String subject,
                         String htmlBody, String textBody, InlineImage image) {
        this(notificationId, template, recipient, subject, htmlBody, textBody, image, null);
    }

    /** @param replyTo who to reply to, if it is not the sender; {@code null} if not applicable */
    public RenderedEmail(UUID notificationId, TemplateIdentifier template, String recipient, String subject,
                         String htmlBody, String textBody, InlineImage image, String replyTo) {
        this.notificationId = Objects.requireNonNull(notificationId, "notificationId");
        this.template = Objects.requireNonNull(template, "template");
        this.recipient = requireText(recipient, "recipient");
        this.subject = requireText(subject, "subject");
        this.htmlBody = requireText(htmlBody, "htmlBody");
        this.textBody = requireText(textBody, "textBody");
        this.image = image;
        this.replyTo = replyTo;
    }

    public UUID notificationId() { return notificationId; }
    public TemplateIdentifier template() { return template; }
    public String recipient() { return recipient; }
    public String subject() { return subject; }
    public String htmlBody() { return htmlBody; }
    public String textBody() { return textBody; }
    /** {@code null} if it has none. */
    public InlineImage image() { return image; }
    /** {@code null} if it has none. */
    public String replyTo() { return replyTo; }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " es obligatorio");
        }
        return value;
    }

    /** Without recipient, subject or content. */
    @Override
    public String toString() {
        return "RenderedEmail[notificationId=" + notificationId + ", template=" + template + ", content=REDACTED]";
    }
}
