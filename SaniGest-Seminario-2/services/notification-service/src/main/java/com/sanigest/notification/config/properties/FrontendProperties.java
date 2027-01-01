package com.sanigest.notification.config.properties;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Public URL of SaniGest's frontend ({@code notification.frontend.*}), which the emails' links point to.
 * Only the infrastructure sets it (Config Server / environment variables): never an event, a payload, a user or an HTTP
 * header. It is validated on startup; an invalid configuration prevents the service from starting.
 * <ul>
 *   <li>{@code base-url}: absolute URI {@code https://host[:port][/path]}. Without credentials ({@code user@}),
 *       query ({@code ?}) or fragment ({@code #}). {@code http} only for {@code localhost}/loopback (local
 *       development). Single-segment names other than {@code localhost} (e.g. {@code gateway-service},
 *       Docker internal names) and {@code *.internal} are rejected: the link must open from the recipient's browser.</li>
 *   <li>{@code invitation-accept-path}: controlled absolute path (segments {@code [A-Za-z0-9._~-]}, without {@code .} or
 *       {@code ..}, without query or fragment).</li>
 * </ul>
 * The error messages name the property, never its value.
 *
 * @param baseUrl              e.g. {@code https://app.sanigest.example} or {@code http://localhost:3000}
 * @param invitationAcceptPath e.g. {@code /invitations/accept}
 */
@ConfigurationProperties("notification.frontend")
public record FrontendProperties(String baseUrl, String invitationAcceptPath) {

    private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]");
    /** DNS labels (RFC 1123) separated by dots, or an IPv4 literal. */
    private static final Pattern HOST = Pattern.compile(
        "(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)*");
    /** Path segments without encoding: only RFC 3986 unreserved characters. */
    private static final Pattern PATH = Pattern.compile("(?:/[A-Za-z0-9._~-]+)+");

    public FrontendProperties {
        URI base = parseBase(baseUrl);
        validatePath(invitationAcceptPath, "notification.frontend.invitation-accept-path", false);
        // Normalized form: scheme and host in lowercase, without a trailing "/" in the base path.
        String path = base.getRawPath() == null || base.getRawPath().equals("/") ? "" : stripTrailingSlash(base.getRawPath());
        baseUrl = base.getScheme().toLowerCase(Locale.ROOT) + "://" + base.getHost().toLowerCase(Locale.ROOT)
            + (base.getPort() == -1 ? "" : ":" + base.getPort()) + path;
    }

    /** Acceptance URL, without a fragment: {@code baseUrl + invitationAcceptPath}. */
    public String invitationAcceptUrl() {
        return baseUrl + invitationAcceptPath;
    }

    /** {@code true} if the configured frontend is local (loopback) and therefore accepts HTTP. */
    public boolean local() {
        return LOOPBACK_HOSTS.contains(URI.create(baseUrl).getHost());
    }

    private static URI parseBase(String value) {
        String property = "notification.frontend.base-url";
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(property + " is required");
        }
        if (!value.equals(value.strip()) || value.chars()
            .anyMatch(character -> character <= 0x20 || character >= 0x7F)) {
            throw new IllegalArgumentException(property + " contiene espacios o caracteres no permitidos");
        }
        URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException exception) {
            throw new IllegalArgumentException(property + " is not a valid URI");
        }
        if (!uri.isAbsolute() || uri.isOpaque()) {
            throw new IllegalArgumentException(property + " must be an absolute URI");
        }
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("https") && !scheme.equals("http")) {
            throw new IllegalArgumentException(property + " only allows the https and http (local) schemes");
        }
        if (uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException(property + " no puede incluir credenciales");
        }
        if (uri.getRawQuery() != null) {
            throw new IllegalArgumentException(property + " cannot include query parameters");
        }
        if (uri.getRawFragment() != null) {
            throw new IllegalArgumentException(property + " cannot include a fragment");
        }
        String host = uri.getHost();
        if (host == null || host.isEmpty()) {
            throw new IllegalArgumentException(property + " must include a valid host");
        }
        host = host.toLowerCase(Locale.ROOT);
        boolean loopback = LOOPBACK_HOSTS.contains(host);
        if (!loopback) {
            if (!HOST.matcher(host).matches() || !host.contains(".") || host.endsWith(".internal")) {
                throw new IllegalArgumentException(property + " must use a public host reachable from the browser");
            }
            if (scheme.equals("http")) {
                throw new IllegalArgumentException(property + " must use https outside localhost");
            }
        }
        if (uri.getPort() != -1 && (uri.getPort() < 1 || uri.getPort() > 65535)) {
            throw new IllegalArgumentException(property + " has an invalid port");
        }
        String path = uri.getRawPath();
        if (path != null && !path.isEmpty() && !path.equals("/")) {
            validatePath(stripTrailingSlash(path), property, true);
        }
        return uri;
    }

    private static void validatePath(String path, String property, boolean optional) {
        if (path == null || path.isBlank()) {
            if (optional) return;
            throw new IllegalArgumentException(property + " is required");
        }
        if (!PATH.matcher(path).matches()) {
            throw new IllegalArgumentException(property + " must be an absolute path without query or fragment");
        }
        for (String segment : path.substring(1).split("/")) {
            if (segment.equals(".") || segment.equals("..")) {
                throw new IllegalArgumentException(property + " no puede contener segmentos relativos");
            }
        }
    }

    private static String stripTrailingSlash(String path) {
        return path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
    }
}
