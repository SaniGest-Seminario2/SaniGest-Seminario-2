package com.sanigest.notification.config;

import com.sanigest.validation.ValidEmail;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;
import com.sanigest.notification.enums.MailDeliveryMode;

/**
 * Envío de correos de Notification Service ({@code notification.mail.*}). Se valida al arrancar.
 * <p>
 * Host, puerto, protocolo y timeouts SMTP <b>no</b> se duplican aquí: son {@code spring.mail.*} (MailProperties).
 * Este registro añade lo propio de SaniGest: interruptor de envío, modo, remitente y destinos SMTP autorizados.
 * El remitente sale solo de aquí; nunca de datos del evento ni del invitador.
 *
 * @param enabled          {@code false} por defecto: ningún correo se envía hasta habilitarlo explícitamente
 * @param mode             solo {@link MailDeliveryMode#CAPTURE} en esta etapa
 * @param fromAddress      dirección del remitente; en producción debe estar autorizada (SPF/DKIM/DMARC)
 * @param fromName         nombre visible del remitente; sin caracteres de control (no puede inyectar cabeceras)
 * @param allowedSmtpHosts hosts SMTP permitidos en modo CAPTURE; solo admite destinos locales
 *                         (ver {@code SmtpTargetPolicy})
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
