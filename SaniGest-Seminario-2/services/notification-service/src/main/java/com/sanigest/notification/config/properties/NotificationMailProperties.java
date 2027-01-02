package com.sanigest.notification.config.properties;

import com.sanigest.notification.enums.type.MailDeliveryMode;
import com.sanigest.validation.constraint.ValidEmail;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Notification Service's email sending ({@code notification.mail.*}). It is validated on startup.
 * <p>
 * SMTP host, port, protocol and timeouts are <b>not</b> duplicated here: they are {@code spring.mail.*}
 * (MailProperties).
 * This record adds what is specific to SaniGest: sending switch, mode, sender and authorized SMTP targets.
 * The sender only comes from here; never from the event's or the inviter's data.
 *
 * @param enabled          {@code false} by default: no email is sent until it is explicitly enabled
 * @param mode             only {@link MailDeliveryMode#CAPTURE} at this stage
 * @param fromAddress      sender's address; in production it must be authorized (SPF/DKIM/DMARC)
 * @param fromName         sender's visible name; without control characters (it cannot inject headers)
 * @param allowedSmtpHosts SMTP hosts allowed in CAPTURE mode; it only accepts local targets (see
 * {@code SmtpTargetPolicy})
 */
@Validated
@ConfigurationProperties("notification.mail")
public record NotificationMailProperties(
    @DefaultValue("false") boolean enabled,
    @NotNull @DefaultValue("CAPTURE") MailDeliveryMode mode,
    @NotBlank @ValidEmail @Size(max = 254) @Pattern(regexp = "\\p{ASCII}+") String fromAddress,
    @NotBlank @Size(max = 100) @Pattern(regexp = "[^\\p{Cntrl}]+") String fromName,
    @NotEmpty @DefaultValue({"localhost", "127.0.0.1", "mailpit"}) List<@NotBlank String> allowedSmtpHosts
) {

    public NotificationMailProperties {
        allowedSmtpHosts = allowedSmtpHosts == null ? List.of() : List.copyOf(allowedSmtpHosts);
    }
}
