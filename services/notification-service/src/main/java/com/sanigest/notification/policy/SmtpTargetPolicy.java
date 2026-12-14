package com.sanigest.notification.policy;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Destinos SMTP admitidos en modo {@code CAPTURE}: impide que una variable de entorno mal configurada convierta
 * Notification Service en un emisor hacia un proveedor real. Se aplica <b>al arrancar</b> ({@code MailConfiguration})
 * y <b>antes de cada envío</b> ({@link SmtpEmailSender}), siempre antes de abrir ninguna conexión.
 * <p>
 * Reglas del modo CAPTURE:
 * <ul>
 *   <li>Cada host de {@code notification.mail.allowed-smtp-hosts} debe ser local: {@code localhost}, una dirección
 *       loopback literal ({@code 127.x.x.x}, {@code ::1}) o un nombre de servicio <b>sin dominio</b> (p. ej.
 *       {@code mailpit}), que solo resuelve la red interna (Docker Compose). Ampliar la lista con
 *       {@code smtp.gmail.com} o una IP pública se rechaza.</li>
 *   <li>{@code spring.mail.host} debe estar en esa lista; el protocolo debe ser {@code smtp} (no {@code smtps});
 *       sin {@code spring.mail.jndi-name} (una sesión JNDI decidiría el destino fuera de esta validación).</li>
 *   <li>Sin credenciales ({@code spring.mail.username}/{@code password}) ni {@code mail.smtp.auth=true}: el servidor de
 *       captura no las necesita y su presencia indica un proveedor real.</li>
 *   <li>Sin TLS ({@code starttls}/{@code ssl}) ni proxy ({@code proxy.host}/{@code socks.host}), que podría encaminar
 *       la conexión hacia otro destino.</li>
 * </ul>
 * Los mensajes de error nombran la propiedad, nunca su valor.
 */
public final class SmtpTargetPolicy {

    /** Destino SMTP efectivo que se va a usar (de {@code JavaMailSenderImpl} o de {@code spring.mail.*}). */
    public record SmtpTarget(String host, String protocol, String username, String password, String jndiName,
                             Map<String, String> properties) {

        public SmtpTarget {
            properties = properties == null ? Map.of() : Map.copyOf(properties);
        }

        /** Sin usuario ni contraseña. */
        @Override
        public String toString() {
            return "SmtpTarget[host=" + host + ", protocol=" + protocol + "]";
        }
    }

    private static final Pattern IPV4_LOOPBACK = Pattern.compile("127\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})");
    /** Una sola etiqueta DNS que empieza por letra: nunca es un literal IP (Java admite {@code 2130706433}). */
    private static final Pattern SERVICE_NAME = Pattern.compile("[a-z](?:[a-z0-9-]{0,61}[a-z0-9])?");

    private static final List<String> FORBIDDEN_TRUE = List.of(
        "mail.smtp.auth", "mail.smtp.starttls.enable", "mail.smtp.starttls.required", "mail.smtp.ssl.enable");
    private static final List<String> FORBIDDEN_PRESENT = List.of(
        "mail.smtp.proxy.host", "mail.smtp.socks.host");

    private SmtpTargetPolicy() {}

    /** @throws IllegalStateException si el destino no es un servidor de captura local autorizado */
    public static void requireCaptureTarget(SmtpTarget target, List<String> allowedHosts) {
        if (allowedHosts == null || allowedHosts.isEmpty()
            || !allowedHosts.stream().allMatch(SmtpTargetPolicy::isLocalHost)) {
            throw new IllegalStateException("notification.mail.allowed-smtp-hosts solo admite destinos locales en modo "
                + "CAPTURE (localhost, loopback o nombre de servicio sin dominio)");
        }
        if (target == null) {
            throw new IllegalStateException("spring.mail.host es obligatorio");
        }
        if (target.jndiName() != null && !target.jndiName().isBlank()) {
            throw new IllegalStateException("spring.mail.jndi-name no se admite en modo CAPTURE");
        }
        String host = normalize(target.host());
        if (host.isEmpty()) {
            throw new IllegalStateException("spring.mail.host es obligatorio");
        }
        if (allowedHosts.stream().map(SmtpTargetPolicy::normalize).noneMatch(host::equals)) {
            throw new IllegalStateException("spring.mail.host no está autorizado en modo CAPTURE "
                + "(notification.mail.allowed-smtp-hosts)");
        }
        if (target.protocol() != null && !"smtp".equalsIgnoreCase(target.protocol().strip())) {
            throw new IllegalStateException("spring.mail.protocol debe ser smtp en modo CAPTURE");
        }
        if (notBlank(target.username()) || notBlank(target.password())) {
            throw new IllegalStateException("spring.mail.username y spring.mail.password no se admiten en modo CAPTURE");
        }
        for (String key : FORBIDDEN_TRUE) {
            String value = target.properties().get(key);
            if (value != null && Boolean.parseBoolean(value.strip())) {
                throw new IllegalStateException("spring.mail.properties." + key + " debe ser false en modo CAPTURE");
            }
        }
        for (String key : FORBIDDEN_PRESENT) {
            if (notBlank(target.properties().get(key))) {
                throw new IllegalStateException("spring.mail.properties." + key + " no se admite en modo CAPTURE");
            }
        }
    }

    /** {@code localhost}, loopback literal o nombre de servicio de una sola etiqueta. */
    public static boolean isLocalHost(String host) {
        String h = normalize(host);
        if (h.equals("localhost") || h.equals("::1") || h.equals("[::1]") || h.equals("0:0:0:0:0:0:0:1")) {
            return true;
        }
        var ipv4 = IPV4_LOOPBACK.matcher(h);
        if (ipv4.matches()) {
            for (int group = 1; group <= 3; group++) {
                if (Integer.parseInt(ipv4.group(group)) > 255) {
                    return false;
                }
            }
            return true;
        }
        return SERVICE_NAME.matcher(h).matches();
    }

    private static String normalize(String host) {
        return host == null ? "" : host.strip().toLowerCase(Locale.ROOT);
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
