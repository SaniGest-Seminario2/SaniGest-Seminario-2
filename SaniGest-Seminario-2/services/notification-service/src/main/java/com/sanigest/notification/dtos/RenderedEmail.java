package com.sanigest.notification.dtos;


import java.util.Objects;
import java.util.UUID;

/**
 * Correo completamente renderizado y todavía <b>no enviado</b>, para {@code EmailSender}
 * ({@code multipart/alternative} con {@link #textBody()} y {@link #htmlBody()}).
 * <ul>
 *   <li>Solo lo necesario para la entrega: destinatario (de {@code Notification.recipient}), asunto validado, cuerpos
 *       HTML y texto, y para trazabilidad {@code notificationId} y la plantilla usada. El remitente y demás
 *       cabeceras los fija el emisor desde su configuración ({@code notification.mail.*}), nunca desde datos del
 *       evento; solo {@link #replyTo()} puede venir de él, para contestar a quien escribió a SaniGest. No hay CC/BCC ni destinatarios adicionales.</li>
 *   <li><b>Material sensible:</b> ambos cuerpos contienen el enlace de invitación con el token original (debe llegar al
 *       destinatario). {@link #toString()} no muestra cuerpos, asunto ni destinatario.</li>
 *   <li>No es {@link java.io.Serializable}, no es entidad JPA, no tiene getters JavaBean (un serializador JSON no
 *       encuentra propiedades) y no debe persistirse, cachearse, publicarse en Kafka ni devolverse por REST o gRPC.</li>
 *   <li>Vida corta: el emisor debe usarlo y descartarlo de inmediato. Los {@link String} son inmutables y no pueden
 *       borrarse de memoria; quedan hasta que el recolector de basura los reclame.</li>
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

    /** PNG que el HTML muestra con {@code cid:<contentId>}: va dentro del correo, no se descarga de ningún sitio. */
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

    /** @param image imagen del HTML; {@code null} si no lleva */
    public RenderedEmail(UUID notificationId, TemplateIdentifier template, String recipient, String subject,
                         String htmlBody, String textBody, InlineImage image) {
        this(notificationId, template, recipient, subject, htmlBody, textBody, image, null);
    }

    /** @param replyTo a quién se responde, si no es al remitente; {@code null} si no aplica */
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
    /** {@code null} si no lleva. */
    public InlineImage image() { return image; }
    /** {@code null} si no lleva. */
    public String replyTo() { return replyTo; }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " es obligatorio");
        }
        return value;
    }

    /** Sin destinatario, asunto ni contenido. */
    @Override
    public String toString() {
        return "RenderedEmail[notificationId=" + notificationId + ", template=" + template + ", content=REDACTED]";
    }
}
