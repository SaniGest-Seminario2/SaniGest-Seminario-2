package com.sanigest.notification.mail;

import com.sanigest.notification.config.NotificationMailProperties;
import com.sanigest.notification.policy.SmtpTargetPolicy.SmtpTarget;
import com.sanigest.notification.enums.NotificationChannel;
import com.sanigest.notification.dtos.RenderedEmail;

import jakarta.activation.DataHandler;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import jakarta.mail.util.ByteArrayDataSource;

import java.io.UnsupportedEncodingException;
import java.time.Clock;
import java.time.Duration;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.mail.autoconfigure.MailProperties;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import com.sanigest.notification.dtos.EmailDeliveryResult;
import com.sanigest.notification.enums.MailDeliveryFailure;
import com.sanigest.notification.exceptions.MailDeliveryException;
import com.sanigest.notification.metrics.EmailDeliveryMetrics;
import com.sanigest.notification.policy.EmailSubjectPolicy;
import com.sanigest.notification.policy.RecipientPolicy;
import com.sanigest.notification.policy.SmtpTargetPolicy;

/**
 * {@link EmailSender} sobre {@link JavaMailSender} (Jakarta Mail, autoconfigurado por Spring Boot desde
 * {@code spring.mail.*}). En esta etapa el destino es siempre un servidor de captura local (Mailpit).
 * <p>
 * <b>Flujo</b> (todas las comprobaciones ocurren antes de abrir ninguna conexión):
 * <ol>
 *   <li>Envío habilitado ({@code notification.mail.enabled}); si no, {@link MailDeliveryFailure#MAIL_DISABLED}.</li>
 *   <li>Modo CAPTURE y destino autorizado ({@link SmtpTargetPolicy}) sobre el emisor <b>efectivo</b>.</li>
 *   <li>Destinatario, asunto y contenido del {@link RenderedEmail}: se <b>rechazan</b>, nunca se sanean ni se
 *       sustituyen.</li>
 *   <li>Mensaje MIME: From (solo de configuración), un único To, Reply-To si el correo lo lleva, Subject y Date; cuerpo {@code multipart/alternative}
 *       con {@code text/plain} y {@code text/html} en UTF-8 (este, con su imagen en {@code multipart/related} si lleva); {@code Message-ID} propio.</li>
 *   <li>Un único {@code JavaMailSender.send}; los fallos se clasifican ({@link SmtpFailureClassifier}).</li>
 * </ol>
 * <b>Message-ID</b>: {@code <uuid-aleatorio@dominio-del-remitente>}, nuevo en cada llamada. Así no se filtra el
 * usuario ni el hostname local (Jakarta Mail los usa por defecto) y no contiene token, correo ni datos de empresa.
 * {@code JavaMailSenderImpl} conserva un Message-ID fijado explícitamente. Un Message-ID igual <b>no</b> evita
 * duplicados: SMTP no ofrece entrega exactamente una vez.
 * <p>
 * <b>Seguridad</b>: no registra destinatario, asunto, cuerpos, enlace ni el mensaje MIME; los logs solo llevan
 * notificationId, plantilla, motivo y Message-ID. Sin {@code @Transactional}, sin repositorios y sin reintentos:
 * la orquestación (claim, renderizado, estado, reintentos) pertenece al futuro {@code NotificationDeliveryWorker}.
 */
@Component
public class SmtpEmailSender implements EmailSender {

    private static final Logger log = LoggerFactory.getLogger(SmtpEmailSender.class);

    /** Límite por cuerpo (caracteres). La plantilla de invitación ocupa unos pocos KB. */
    public static final int MAX_BODY_LENGTH = 512 * 1024;
    static final String CHARSET = "UTF-8";

    /**
     * Caracteres que nunca aparecen en un destinatario canónico de SaniGest y que permitirían listas
     * ({@code ,} {@code ;}), nombres visibles o rutas ({@code <} {@code >} {@code "} {@code (} {@code )}), grupos
     * ({@code :}), o inyección de cabeceras (controles, CR, LF y cualquier espacio, incluidos los Unicode).
     */
    private static final Pattern FORBIDDEN_IN_RECIPIENT =
        Pattern.compile("[\\p{Cc}\\p{Z}\\s,;:<>()\\[\\]\"\\\\\\u2028\\u2029]");
    private static final Pattern HTML_START = Pattern.compile("^(?:<!doctype html[^>]*>\\s*)?(?:<!--.*?-->\\s*)*<html[\\s>]",
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private final JavaMailSender mailSender;
    private final NotificationMailProperties properties;
    private final MailProperties mailProperties;
    private final EmailDeliveryMetrics metrics;
    private final Clock clock;

    public SmtpEmailSender(JavaMailSender mailSender, NotificationMailProperties properties, MailProperties mailProperties,
                           EmailDeliveryMetrics metrics, Clock clock) {
        this.mailSender = Objects.requireNonNull(mailSender, "mailSender");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.mailProperties = Objects.requireNonNull(mailProperties, "mailProperties");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public EmailDeliveryResult send(RenderedEmail email) {
        Objects.requireNonNull(email, "email");
        long start = System.nanoTime();
        try {
            EmailDeliveryResult result = doSend(email);
            metrics.accepted(result.mode(), elapsed(start));
            log.info("Correo aceptado por el servidor SMTP: notificationId={}, template={}, mode={}, messageId={}",
                email.notificationId(), email.template(), result.mode(), result.messageId());
            return result;
        } catch (MailDeliveryException e) {
            metrics.failure(e.failure(), elapsed(start));
            log.warn("Correo no aceptado por el servidor SMTP: notificationId={}, template={}, reason={}, disposition={}, "
                    + "smtpReplyCode={}, cause={}", email.notificationId(), email.template(), e.failure(), e.disposition(),
                e.smtpReplyCode().isPresent() ? e.smtpReplyCode().getAsInt() : null, e.causeType());
            throw e;
        }
    }

    private EmailDeliveryResult doSend(RenderedEmail email) {
        if (!properties.enabled()) {
            throw new MailDeliveryException(MailDeliveryFailure.MAIL_DISABLED);
        }
        switch (properties.mode()) {
            case CAPTURE -> requireCaptureTarget();
        }
        InternetAddress recipient = recipient(email.recipient());
        String subject = subject(email.subject());
        requireContent(email.htmlBody(), email.textBody());

        InternetAddress replyTo = email.replyTo() == null ? null : recipient(email.replyTo());

        String messageId = newMessageId();
        MimeMessage message = prepare(recipient, replyTo, subject, email, messageId);
        try {
            mailSender.send(message);
        } catch (RuntimeException e) {
            throw SmtpFailureClassifier.classify(e).toException();
        }
        return new EmailDeliveryResult(messageId, clock.instant(), properties.mode());
    }

    // ---------- configuración ----------

    private void requireCaptureTarget() {
        try {
            SmtpTargetPolicy.requireCaptureTarget(currentTarget(), properties.allowedSmtpHosts());
        } catch (IllegalStateException e) {
            log.error("Configuración SMTP rechazada antes de conectar: {}", e.getMessage());
            throw new MailDeliveryException(MailDeliveryFailure.INVALID_MAIL_CONFIGURATION);
        }
    }

    /** Destino del emisor efectivo; si no es un {@link JavaMailSenderImpl}, el de {@code spring.mail.*}. */
    private SmtpTarget currentTarget() {
        if (mailSender instanceof JavaMailSenderImpl impl) {
            Map<String, String> props = new HashMap<>();
            impl.getJavaMailProperties().forEach((k, v) -> props.put(String.valueOf(k), String.valueOf(v)));
            return new SmtpTarget(impl.getHost(), impl.getProtocol(), impl.getUsername(), impl.getPassword(), null, props);
        }
        return new SmtpTarget(mailProperties.getHost(), mailProperties.getProtocol(), mailProperties.getUsername(),
            mailProperties.getPassword(), mailProperties.getJndiName(), mailProperties.getProperties());
    }

    // ---------- validación del correo ----------

    /** Un único destinatario, ya canónico ({@code Notification.recipient}); nunca se normaliza ni se sustituye. */
    static InternetAddress recipient(String value) {
        if (value == null || value.isEmpty() || value.length() > RecipientPolicy.EMAIL_MAX_LENGTH
            || FORBIDDEN_IN_RECIPIENT.matcher(value).find() || !value.chars().allMatch(c -> c < 0x80)
            || value.indexOf('@') != value.lastIndexOf('@')) {
            throw new MailDeliveryException(MailDeliveryFailure.INVALID_RECIPIENT);
        }
        try {
            if (!RecipientPolicy.normalize(NotificationChannel.EMAIL, value).equals(value)) {
                throw new MailDeliveryException(MailDeliveryFailure.INVALID_RECIPIENT);
            }
            InternetAddress[] parsed = InternetAddress.parse(value, true);
            if (parsed.length != 1 || parsed[0].isGroup() || parsed[0].getPersonal() != null
                || !value.equals(parsed[0].getAddress())) {
                throw new MailDeliveryException(MailDeliveryFailure.INVALID_RECIPIENT);
            }
            return parsed[0];
        } catch (IllegalArgumentException | AddressException e) {
            throw new MailDeliveryException(MailDeliveryFailure.INVALID_RECIPIENT);
        }
    }

    /** Misma política que el renderer ({@link EmailSubjectPolicy}): se rechaza, nunca se sanea. */
    static String subject(String value) {
        if (value == null || value.isBlank() || value.length() > EmailSubjectPolicy.MAX_LENGTH
            || !EmailSubjectPolicy.isSafeFragment(value)) {
            throw new MailDeliveryException(MailDeliveryFailure.INVALID_SUBJECT);
        }
        return value;
    }

    static void requireContent(String html, String text) {
        if (html == null || text == null || html.isBlank() || text.isBlank()
            || html.length() > MAX_BODY_LENGTH || text.length() > MAX_BODY_LENGTH
            || html.indexOf('\0') >= 0 || text.indexOf('\0') >= 0
            || !HTML_START.matcher(html.stripLeading()).lookingAt()) {
            throw new MailDeliveryException(MailDeliveryFailure.INVALID_EMAIL_CONTENT);
        }
    }

    // ---------- mensaje MIME ----------

    private MimeMessage prepare(InternetAddress recipient, InternetAddress replyTo, String subject, RenderedEmail email, String messageId) {
        try {
            MimeMessage message = mailSender.createMimeMessage();
            var helper = new MimeMessageHelper(message, MimeMessageHelper.MULTIPART_MODE_NO, CHARSET);
            helper.setFrom(properties.fromAddress(), properties.fromName());
            helper.setTo(recipient);
            if (replyTo != null) helper.setReplyTo(replyTo);
            helper.setSubject(subject);
            helper.setSentDate(Date.from(clock.instant()));

            // multipart/alternative en la raíz: texto primero, HTML después (el cliente muestra la última que soporte).
            var alternative = new MimeMultipart("alternative");
            alternative.addBodyPart(textPart(email.textBody(), "plain"));
            alternative.addBodyPart(email.image() == null ? textPart(email.htmlBody(), "html")
                : withImage(email.htmlBody(), email.image()));
            message.setContent(alternative);
            message.setHeader("Message-ID", messageId);
            return message;
        } catch (MessagingException | UnsupportedEncodingException | RuntimeException e) {
            throw new MailDeliveryException(MailDeliveryFailure.MAIL_PREPARATION_FAILED, null, e.getClass().getSimpleName());
        }
    }

    /** {@code multipart/related}: el HTML y la imagen que muestra. */
    private static MimeBodyPart withImage(String html, RenderedEmail.InlineImage image) throws MessagingException {
        var picture = new MimeBodyPart();
        picture.setDataHandler(new DataHandler(new ByteArrayDataSource(image.png(), "image/png")));
        picture.setContentID("<" + image.contentId() + ">");
        picture.setDisposition(MimeBodyPart.INLINE);
        var related = new MimeMultipart("related");
        related.addBodyPart(textPart(html, "html"));
        related.addBodyPart(picture);
        var part = new MimeBodyPart();
        part.setContent(related);
        return part;
    }

    private static MimeBodyPart textPart(String body, String subtype) throws MessagingException {
        var part = new MimeBodyPart();
        part.setText(body, CHARSET, subtype);
        return part;
    }

    private String newMessageId() {
        String from = properties.fromAddress();
        String domain = from.substring(from.lastIndexOf('@') + 1).toLowerCase(Locale.ROOT);
        return "<" + UUID.randomUUID() + "@" + domain + ">";
    }

    private static Duration elapsed(long start) {
        return Duration.ofNanos(System.nanoTime() - start);
    }
}
