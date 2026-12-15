package com.sanigest.notification.config;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * URL pública del frontend de SaniGest ({@code notification.frontend.*}), a la que apuntan los enlaces de los correos.
 * Solo la fija la infraestructura (Config Server / variables de entorno): nunca un evento, un payload, un usuario ni
 * una cabecera HTTP. Se valida al arrancar; una configuración inválida impide iniciar el servicio.
 * <ul>
 *   <li>{@code base-url}: URI absoluta {@code https://host[:puerto][/ruta]}. Sin credenciales ({@code user@}), sin
 *       consulta ({@code ?}) y sin fragmento ({@code #}). {@code http} solo para {@code localhost}/loopback (desarrollo
 *       local). Se rechazan nombres de un solo segmento distintos de {@code localhost} (p. ej. {@code gateway-service},
 *       nombres internos de Docker) y {@code *.internal}: el enlace debe abrirse desde el navegador del destinatario.</li>
 *   <li>{@code invitation-accept-path}: ruta absoluta controlada (segmentos {@code [A-Za-z0-9._~-]}, sin {@code .} ni
 *       {@code ..}, sin consulta ni fragmento).</li>
 * </ul>
 * Los mensajes de error nombran la propiedad, nunca su valor.
 *
 * @param baseUrl              p. ej. {@code https://app.sanigest.example} o {@code http://localhost:3000}
 * @param invitationAcceptPath p. ej. {@code /invitations/accept}
 */
@ConfigurationProperties("notification.frontend")
public record FrontendProperties(String baseUrl, String invitationAcceptPath) {

    private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]");
    /** Etiquetas DNS (RFC 1123) separadas por puntos, o un literal IPv4. */
    private static final Pattern HOST = Pattern.compile(
        "(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)*");
    /** Segmentos de ruta sin codificar: solo caracteres no reservados de RFC 3986. */
    private static final Pattern PATH = Pattern.compile("(?:/[A-Za-z0-9._~-]+)+");

    public FrontendProperties {
        URI base = parseBase(baseUrl);
        validatePath(invitationAcceptPath, "notification.frontend.invitation-accept-path", false);
        // Forma normalizada: esquema y host en minúsculas, sin "/" final en la ruta base.
        String path = base.getRawPath() == null || base.getRawPath().equals("/") ? "" : stripTrailingSlash(base.getRawPath());
        baseUrl = base.getScheme().toLowerCase(Locale.ROOT) + "://" + base.getHost().toLowerCase(Locale.ROOT)
            + (base.getPort() == -1 ? "" : ":" + base.getPort()) + path;
    }

    /** URL de aceptación, sin fragmento: {@code baseUrl + invitationAcceptPath}. */
    public String invitationAcceptUrl() {
        return baseUrl + invitationAcceptPath;
    }

    /** {@code true} si el frontend configurado es local (loopback) y por tanto admite HTTP. */
    public boolean local() {
        return LOOPBACK_HOSTS.contains(URI.create(baseUrl).getHost());
    }

    private static URI parseBase(String value) {
        String property = "notification.frontend.base-url";
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(property + " es obligatorio");
        }
        if (!value.equals(value.strip()) || value.chars().anyMatch(c -> c <= 0x20 || c >= 0x7F)) {
            throw new IllegalArgumentException(property + " contiene espacios o caracteres no permitidos");
        }
        URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException(property + " no es una URI válida");
        }
        if (!uri.isAbsolute() || uri.isOpaque()) {
            throw new IllegalArgumentException(property + " debe ser una URI absoluta");
        }
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("https") && !scheme.equals("http")) {
            throw new IllegalArgumentException(property + " solo admite los esquemas https y http (local)");
        }
        if (uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException(property + " no puede incluir credenciales");
        }
        if (uri.getRawQuery() != null) {
            throw new IllegalArgumentException(property + " no puede incluir parámetros de consulta");
        }
        if (uri.getRawFragment() != null) {
            throw new IllegalArgumentException(property + " no puede incluir un fragmento");
        }
        String host = uri.getHost();
        if (host == null || host.isEmpty()) {
            throw new IllegalArgumentException(property + " debe incluir un host válido");
        }
        host = host.toLowerCase(Locale.ROOT);
        boolean loopback = LOOPBACK_HOSTS.contains(host);
        if (!loopback) {
            if (!HOST.matcher(host).matches() || !host.contains(".") || host.endsWith(".internal")) {
                throw new IllegalArgumentException(property + " debe usar un host público accesible desde el navegador");
            }
            if (scheme.equals("http")) {
                throw new IllegalArgumentException(property + " debe usar https fuera de localhost");
            }
        }
        if (uri.getPort() != -1 && (uri.getPort() < 1 || uri.getPort() > 65535)) {
            throw new IllegalArgumentException(property + " tiene un puerto inválido");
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
            throw new IllegalArgumentException(property + " es obligatorio");
        }
        if (!PATH.matcher(path).matches()) {
            throw new IllegalArgumentException(property + " debe ser una ruta absoluta sin consulta ni fragmento");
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
