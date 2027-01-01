package com.sanigest.notification.mail;

import com.sanigest.notification.config.properties.NotificationMailProperties;
import com.sanigest.notification.dtos.EmailDeliveryResult;
import com.sanigest.notification.dtos.RenderedEmail;
import com.sanigest.notification.enums.failure.MailDeliveryFailure;
import com.sanigest.notification.enums.type.NotificationChannel;
import com.sanigest.notification.exceptions.MailDeliveryException;
import com.sanigest.notification.metrics.EmailDeliveryMetrics;
import com.sanigest.notification.policy.EmailSubjectPolicy;
import com.sanigest.notification.policy.RecipientPolicy;
import com.sanigest.notification.policy.SmtpTargetPolicy;
import com.sanigest.notification.policy.SmtpTargetPolicy.SmtpTarget;
import com.sanigest.notification.utils.classifier.SmtpFailureClassifier;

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

/**
 * {@link EmailSender} on top of {@link JavaMailSender} (Jakarta Mail, autoconfigured by Spring Boot from
 * {@code spring.mail.*}). At this stage the target is always a local capture server (Mailpit).
 * <p>
 * <b>Flow</b> (all the checks happen before opening any connection):
 * <ol>
 *   <li>Sending enabled ({@code notification.mail.enabled}); otherwise, {@link MailDeliveryFailure#MAIL_DISABLED}.</li>
 *   <li>CAPTURE mode and authorized target ({@link SmtpTargetPolicy}) on the <b>effective</b> sender.</li>
 *   <li>Recipient, subject and content of the {@link RenderedEmail}: they are <b>rejected</b>, never sanitized or
 *       replaced.</li>
 *   <li>MIME message: From (only from configuration), a single To, Reply-To if the email has it, Subject and Date; {@code multipart/alternative} body
 *       with {@code text/plain} and {@code text/html} in UTF-8 (the latter, with its image in {@code multipart/related} if it has one); its own
 *       {@code Message-ID}.</li>
 *   <li>A single {@code JavaMailSender.send}; failures are classified ({@link SmtpFailureClassifier}).</li>
 * </ol>
 * <b>Message-ID</b>: {@code <random-uuid@sender-domain>}, new on each call. That way neither the user
 * nor the local hostname leaks (Jakarta Mail uses them by default) and it contains no token, email or company data.
 * {@code JavaMailSenderImpl} keeps an explicitly set Message-ID. An equal Message-ID does <b>not</b> prevent
 * duplicates: SMTP does not offer exactly-once delivery.
 * <p>
 * <b>Security</b>: it does not log recipient, subject, bodies, link or the MIME message; the logs only carry notificationId, template, reason and
 * Message-ID. Without {@code @Transactional}, without repositories and without retries:
 * the orchestration (claim, rendering, status, retries) belongs to the future {@code NotificationDeliveryWorker}.
 */
@Component
public class SmtpEmailSender implements EmailSender {

    private static final Logger log = LoggerFactory.getLogger(SmtpEmailSender.class);

    /** Limit per body (characters). The invitation template takes up a few KB. */
    public static final int MAX_BODY_LENGTH = 512 * 1024;
    static final String CHARSET = "UTF-8";

    /**
     * Characters that never appear in a canonical SaniGest recipient and that would allow lists ({@code ,}
     * {@code ;}), visible names or routes ({@code <} {@code >} {@code "} {@code (} {@code )}), groups
     * ({@code :}), or header injection (controls, CR, LF and any space, including the Unicode ones).
     */
    private static final Pattern FORBIDDEN_IN_RECIPIENT =
        Pattern.compile("[\\p{Cc}\\p{Z}\\s,;:<>()\\[\\]\"\\\\\\u2028\\u2029]");
    private static final Pattern DOCTYPE = Pattern.compile("<!doctype html[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern HTML_TAG = Pattern.compile("<html[\\s>]", Pattern.CASE_INSENSITIVE);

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
            metrics.recordAccepted(result.mode(), elapsedSince(start));
            log.info("Email accepted by the SMTP server: notificationId={}, template={}, mode={}, messageId={}",
                email.notificationId(), email.template(), result.mode(), result.messageId());
            return result;
        } catch (MailDeliveryException exception) {
            metrics.recordFailure(exception.failure(), elapsedSince(start));
            log.warn("Email not accepted by the SMTP server: notificationId={}, template={}, reason={}, disposition={}, "
                    + "smtpReplyCode={}, cause={}", email.notificationId(), email.template(), exception.failure(),
                    exception.disposition(),
                exception.smtpReplyCode().isPresent() ? exception.smtpReplyCode().getAsInt() : null,
                exception.causeType());
            throw exception;
        }
    }

    private EmailDeliveryResult doSend(RenderedEmail email) {
        if (!properties.enabled()) {
            throw new MailDeliveryException(MailDeliveryFailure.MAIL_DISABLED);
        }
        switch (properties.mode()) {
            case CAPTURE -> requireCaptureTarget();
        }
        InternetAddress recipient = toRecipient(email.recipient());
        String subject = encodeSubject(email.subject());
        requireContent(email.htmlBody(), email.textBody());

        InternetAddress replyTo = email.replyTo() == null ? null : toRecipient(email.replyTo());

        String messageId = newMessageId();
        MimeMessage message = prepare(recipient, replyTo, subject, email, messageId);
        try {
            mailSender.send(message);
        } catch (RuntimeException exception) {
            throw SmtpFailureClassifier.classify(exception).toException();
        }
        return new EmailDeliveryResult(messageId, clock.instant(), properties.mode());
    }

    // ---------- configuration ----------

    private void requireCaptureTarget() {
        try {
            SmtpTargetPolicy.requireCaptureTarget(currentTarget(), properties.allowedSmtpHosts());
        } catch (IllegalStateException exception) {
            log.error("SMTP configuration rejected before connecting: {}", exception.getMessage());
            throw new MailDeliveryException(MailDeliveryFailure.INVALID_MAIL_CONFIGURATION);
        }
    }

    /** Target of the effective sender; if it is not a {@link JavaMailSenderImpl}, the one in {@code spring.mail.*}. */
    private SmtpTarget currentTarget() {
        if (mailSender instanceof JavaMailSenderImpl impl) {
            Map<String, String> props = new HashMap<>();
            impl.getJavaMailProperties().forEach((propertyName,
                propertyValue) -> props.put(String.valueOf(propertyName), String.valueOf(propertyValue)));
            return new SmtpTarget(impl.getHost(), impl.getProtocol(), impl.getUsername(), impl.getPassword(), null, props);
        }
        return new SmtpTarget(mailProperties.getHost(), mailProperties.getProtocol(), mailProperties.getUsername(),
            mailProperties.getPassword(), mailProperties.getJndiName(), mailProperties.getProperties());
    }

    // ---------- email validation ----------

    /** A single recipient, already canonical ({@code Notification.recipient}); it is never normalized or replaced. */
    static InternetAddress toRecipient(String value) {
        if (value == null || value.isEmpty() || value.length() > RecipientPolicy.EMAIL_MAX_LENGTH
            || FORBIDDEN_IN_RECIPIENT.matcher(value).find() || !value.chars().allMatch(character -> character < 0x80)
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
        } catch (IllegalArgumentException | AddressException exception) {
            throw new MailDeliveryException(MailDeliveryFailure.INVALID_RECIPIENT);
        }
    }

    /** Same policy as the renderer ({@link EmailSubjectPolicy}): it is rejected, never sanitized. */
    static String encodeSubject(String value) {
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
            || !startsAsHtml(html)) {
            throw new MailDeliveryException(MailDeliveryFailure.INVALID_EMAIL_CONTENT);
        }
    }

    /**
     * Optional doctype, any number of comments and {@code <html>}. The comments are skipped one by one: a single
     * expression for all of them could take exponential time.
     */
    private static boolean startsAsHtml(String html) {
        String rest = html.stripLeading();
        var doctype = DOCTYPE.matcher(rest);
        int at = skipSpaces(rest, doctype.lookingAt() ? doctype.end() : 0);
        while (rest.startsWith("<!--", at)) {
            int end = rest.indexOf("-->", at + 4);
            if (end < 0) return false;
            at = skipSpaces(rest, end + 3);
        }
        return HTML_TAG.matcher(rest).region(at, rest.length()).lookingAt();
    }

    private static int skipSpaces(String text, int from) {
        int at = from;
        while (at < text.length() && Character.isWhitespace(text.charAt(at))) at++;
        return at;
    }

    // ---------- MIME message ----------

    private MimeMessage prepare(InternetAddress recipient, InternetAddress replyTo, String subject, RenderedEmail email, String messageId) {
        try {
            MimeMessage message = mailSender.createMimeMessage();
            var helper = new MimeMessageHelper(message, MimeMessageHelper.MULTIPART_MODE_NO, CHARSET);
            helper.setFrom(properties.fromAddress(), properties.fromName());
            helper.setTo(recipient);
            if (replyTo != null) helper.setReplyTo(replyTo);
            helper.setSubject(subject);
            helper.setSentDate(Date.from(clock.instant()));

            // multipart/alternative at the root: text first, HTML after (the client shows the last one it supports).
            var alternative = new MimeMultipart("alternative");
            alternative.addBodyPart(textPart(email.textBody(), "plain"));
            alternative.addBodyPart(email.image() == null ? textPart(email.htmlBody(), "html")
                : withImage(email.htmlBody(), email.image()));
            message.setContent(alternative);
            message.setHeader("Message-ID", messageId);
            return message;
        } catch (MessagingException | UnsupportedEncodingException | RuntimeException exception) {
            throw new MailDeliveryException(MailDeliveryFailure.MAIL_PREPARATION_FAILED, null,
                exception.getClass().getSimpleName());
        }
    }

    /** {@code multipart/related}: the HTML and the image it shows. */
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

    private static Duration elapsedSince(long start) {
        return Duration.ofNanos(System.nanoTime() - start);
    }
}
