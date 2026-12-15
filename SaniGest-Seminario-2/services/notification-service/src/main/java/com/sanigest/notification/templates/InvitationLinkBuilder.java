package com.sanigest.notification.templates;

import com.sanigest.contract.company.event.InvitationTokenFormat;
import com.sanigest.notification.config.FrontendProperties;
import com.sanigest.notification.exceptions.NotificationRenderingException;
import com.sanigest.notification.enums.RenderingFailure;

import java.net.URI;
import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponents;
import org.springframework.web.util.UriComponentsBuilder;
import com.sanigest.notification.metrics.RenderingMetrics;
import com.sanigest.notification.security.DecryptedInvitationToken;

/**
 * Construye el enlace de aceptación de una invitación. Única responsabilidad: componer la URL; no descifra, no
 * renderiza, no envía y no registra nada.
 * <p>
 * <b>Formato</b> (v1):
 * <pre>{@code <base-url><invitation-accept-path>#invitationId=<UUID>&token=<TOKEN>}</pre>
 * p. ej. {@code https://app.sanigest.example/invitations/accept#invitationId=…&token=…}.
 * <ul>
 *   <li>El host, el esquema y la ruta salen <b>solo</b> de {@link FrontendProperties} (validada al arrancar). La firma
 *       no acepta hosts ni URLs: ningún dato del evento, del payload o de la empresa puede alterarlos.</li>
 *   <li>La parte fija ({@code base-url + path}) se construye y codifica con {@link UriComponentsBuilder} una sola vez.
 *       Los valores variables tienen alfabetos cerrados que solo contienen caracteres no reservados de RFC 3986
 *       ({@code invitationId}: UUID canónico {@code [0-9a-f-]}; token: Base64 URL-safe {@code [A-Za-z0-9_-]}, 43
 *       caracteres), así que se validan carácter a carácter y se copian sin transformación: el token llega
 *       <b>exactamente</b> igual y no hace falta crear un {@link String} intermedio con él.</li>
 *   <li>Los datos van en el <b>fragmento</b> ({@code #…}), que el navegador no envía al servidor en la petición HTTP:
 *       no aparecen en access logs, proxies inversos ni en {@code Referer}. No protege frente a extensiones o scripts
 *       del navegador, historial, proveedores de correo que reescriben o inspeccionan enlaces, ni copias manuales.</li>
 *   <li>Solo {@code invitationId} y el token. Nunca correo, rol, JWT, {@code tokenHash}, claves, invitador ni datos
 *       fiscales o administrativos. Sin parámetros de analítica ni seguimiento.</li>
 *   <li>Abrir el enlace (GET) no acepta nada: el frontend deberá pedir una acción explícita y enviar el token por POST
 *       autenticado (ver {@code docs/notification-email-rendering.md}).</li>
 * </ul>
 */
@Component
public class InvitationLinkBuilder {

    static final String INVITATION_ID_PARAM = "invitationId";
    static final String TOKEN_PARAM = "token";

    private final char[] prefix;
    private final RenderingMetrics metrics;

    public InvitationLinkBuilder(FrontendProperties frontend, RenderingMetrics metrics) {
        Objects.requireNonNull(frontend, "frontend");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
        UriComponents accept = UriComponentsBuilder.fromUriString(frontend.baseUrl())
            .path(frontend.invitationAcceptPath())
            .build()
            .encode();
        String acceptUrl = accept.toUriString();
        // Doble comprobación: la parte fija debe ser exactamente la configuración validada, sin consulta ni fragmento.
        URI uri = URI.create(acceptUrl);
        if (!acceptUrl.equals(frontend.invitationAcceptUrl()) || uri.getRawQuery() != null || uri.getRawFragment() != null
            || uri.getRawUserInfo() != null) {
            throw new IllegalStateException("notification.frontend no produce una URL de aceptación válida");
        }
        this.prefix = (acceptUrl + "#" + INVITATION_ID_PARAM + "=").toCharArray();
    }

    /**
     * @param invitationId id de la invitación (no nulo, no el UUID nulo)
     * @param token        token descifrado, abierto; no se modifica ni se cierra aquí
     * @return el enlace, que el llamador debe cerrar en cuanto lo haya pasado a la plantilla
     * @throws NotificationRenderingException {@link RenderingFailure#INVALID_INVITATION_LINK}, sin datos en el mensaje
     */
    public SensitiveInvitationLink build(UUID invitationId, DecryptedInvitationToken token) {
        if (invitationId == null || (invitationId.getMostSignificantBits() == 0 && invitationId.getLeastSignificantBits() == 0)) {
            throw failure();
        }
        if (token == null || token.closed()) {
            throw failure();
        }
        String id = invitationId.toString();
        String separator = "&" + TOKEN_PARAM + "=";
        int tokenLength = token.length();
        if (tokenLength != InvitationTokenFormat.TOKEN_LENGTH) {
            throw failure();
        }
        char[] link = new char[prefix.length + id.length() + separator.length() + tokenLength];
        int at = 0;
        System.arraycopy(prefix, 0, link, at, prefix.length);
        at += prefix.length;
        id.getChars(0, id.length(), link, at);
        at += id.length();
        separator.getChars(0, separator.length(), link, at);
        at += separator.length();
        final int tokenStart = at;
        boolean valid = token.withToken(chars -> {
            for (int i = 0; i < chars.length(); i++) {
                char c = chars.charAt(i);
                if (!base64Url(c)) {
                    return false;
                }
                link[tokenStart + i] = c;
            }
            return true;
        });
        if (!valid) {
            java.util.Arrays.fill(link, '\0');
            throw failure();
        }
        return new SensitiveInvitationLink(link);
    }

    private NotificationRenderingException failure() {
        metrics.linkBuildFailure(RenderingFailure.INVALID_INVITATION_LINK);
        return new NotificationRenderingException(RenderingFailure.INVALID_INVITATION_LINK);
    }

    private static boolean base64Url(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '_';
    }
}
