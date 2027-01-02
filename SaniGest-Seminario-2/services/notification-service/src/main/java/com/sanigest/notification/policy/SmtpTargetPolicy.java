package com.sanigest.notification.policy;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * SMTP targets accepted in {@code CAPTURE} mode: it prevents a badly configured environment variable from turning
 * Notification Service into a sender to a real provider. It is applied <b>on startup</b> ({@code MailConfiguration})
 * and <b>before each send</b> ({@link SmtpEmailSender}), always before opening any connection.
 * <p>
 * Rules of CAPTURE mode:
 * <ul>
 *   <li>Each host in {@code notification.mail.allowed-smtp-hosts} must be local: {@code localhost}, a literal
 *       loopback address ({@code 127.x.x.x}, {@code ::1}) or a service name <b>without a domain</b> (e.g.
 *       {@code mailpit}), which only the internal network (Docker Compose) resolves. Extending the list with
 *       {@code smtp.gmail.com} or a public IP is rejected.</li>
 *   <li>{@code spring.mail.host} must be in that list; the protocol must be {@code smtp} (not {@code smtps});
 *       without {@code spring.mail.jndi-name} (a JNDI session would decide the target outside this validation).</li>
 *   <li>Without credentials ({@code spring.mail.username}/{@code password}) or {@code mail.smtp.auth=true}: the capture
 *       server does not need them and their presence indicates a real provider.</li>
 *   <li>Without TLS ({@code starttls}/{@code ssl}) or a proxy ({@code proxy.host}/{@code socks.host}), which could
 *   route
 *       the connection to another target.</li>
 * </ul>
 * The error messages name the property, never its value.
 */
public final class SmtpTargetPolicy {

    /** Effective SMTP target that is going to be used (from {@code JavaMailSenderImpl} or from {@code spring.mail.*}). */
    public record SmtpTarget(String host, String protocol, String username, String password, String jndiName,
                             Map<String, String> properties) {

        public SmtpTarget {
            properties = properties == null ? Map.of() : Map.copyOf(properties);
        }

        /** Without user or password. */
        @Override
        public String toString() {
            return "SmtpTarget[host=" + host + ", protocol=" + protocol + "]";
        }
    }

    private static final Pattern IPV4_LOOPBACK = Pattern.compile("127\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})");
    /** A single DNS label that starts with a letter: it is never an IP literal (Java accepts {@code 2130706433}). */
    private static final Pattern SERVICE_NAME = Pattern.compile("[a-z](?:[a-z0-9-]{0,61}[a-z0-9])?");

    private static final List<String> FORBIDDEN_TRUE = List.of(
        "mail.smtp.auth", "mail.smtp.starttls.enable", "mail.smtp.starttls.required", "mail.smtp.ssl.enable");
    private static final List<String> FORBIDDEN_PRESENT = List.of(
        "mail.smtp.proxy.host", "mail.smtp.socks.host");

    private SmtpTargetPolicy() {}

    /** @throws IllegalStateException if the target is not an authorized local capture server */
    public static void requireCaptureTarget(SmtpTarget target, List<String> allowedHosts) {
        if (allowedHosts == null || allowedHosts.isEmpty()
            || !allowedHosts.stream().allMatch(SmtpTargetPolicy::isLocalHost)) {
            throw new IllegalStateException("notification.mail.allowed-smtp-hosts only allows local destinations in "
                + "CAPTURE mode (localhost, loopback or a service name without a domain)");
        }
        if (target == null) {
            throw new IllegalStateException("spring.mail.host is required");
        }
        if (target.jndiName() != null && !target.jndiName().isBlank()) {
            throw new IllegalStateException("spring.mail.jndi-name is not allowed in CAPTURE mode");
        }
        String host = normalize(target.host());
        if (host.isEmpty()) {
            throw new IllegalStateException("spring.mail.host is required");
        }
        if (allowedHosts.stream().map(SmtpTargetPolicy::normalize).noneMatch(host::equals)) {
            throw new IllegalStateException("spring.mail.host is not authorized in CAPTURE mode "
                + "(notification.mail.allowed-smtp-hosts)");
        }
        if (target.protocol() != null && !"smtp".equalsIgnoreCase(target.protocol().strip())) {
            throw new IllegalStateException("spring.mail.protocol must be smtp in CAPTURE mode");
        }
        if (notBlank(target.username()) || notBlank(target.password())) {
            throw new IllegalStateException("spring.mail.username and spring.mail.password are not allowed in CAPTURE mode");
        }
        for (String key : FORBIDDEN_TRUE) {
            String value = target.properties().get(key);
            if (value != null && Boolean.parseBoolean(value.strip())) {
                throw new IllegalStateException("spring.mail.properties." + key + " must be false in CAPTURE mode");
            }
        }
        for (String key : FORBIDDEN_PRESENT) {
            if (notBlank(target.properties().get(key))) {
                throw new IllegalStateException("spring.mail.properties." + key + " is not allowed in CAPTURE mode");
            }
        }
    }

    /** {@code localhost}, literal loopback or a single-label service name. */
    public static boolean isLocalHost(String host) {
        String normalizedHost = normalize(host);
        if (normalizedHost.equals("localhost") || normalizedHost.equals("::1") || normalizedHost.equals("[::1]")
            || normalizedHost.equals("0:0:0:0:0:0:0:1")) {
            return true;
        }
        var ipv4 = IPV4_LOOPBACK.matcher(normalizedHost);
        if (ipv4.matches()) {
            for (int group = 1; group <= 3; group++) {
                if (Integer.parseInt(ipv4.group(group)) > 255) {
                    return false;
                }
            }
            return true;
        }
        return SERVICE_NAME.matcher(normalizedHost).matches();
    }

    private static String normalize(String host) {
        return host == null ? "" : host.strip().toLowerCase(Locale.ROOT);
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
