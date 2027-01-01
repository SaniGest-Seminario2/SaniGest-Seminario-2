package com.sanigest.notification.utils.builder;

import com.sanigest.contract.company.event.InvitationTokenFormat;
import com.sanigest.notification.config.properties.FrontendProperties;
import com.sanigest.notification.enums.failure.RenderingFailure;
import com.sanigest.notification.exceptions.NotificationRenderingException;
import com.sanigest.notification.metrics.RenderingMetrics;
import com.sanigest.notification.security.DecryptedInvitationToken;

import java.net.URI;
import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponents;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Builds an invitation's acceptance link. Single responsibility: composing the URL; it does not decrypt, render, send
 * or log anything.
 * <p>
 * <b>Format</b> (v1):
 * <pre>{@code <base-url><invitation-accept-path>#invitationId=<UUID>&token=<TOKEN>}</pre> e.g.
 * {@code https://app.sanigest.example/invitations/accept#invitationId=…&token=…}.
 * <ul>
 *   <li>The host, the scheme and the path come <b>only</b> from {@link FrontendProperties} (validated on startup). The
 *   signature
 *       accepts no hosts or URLs: no data from the event, the payload or the company can alter them.</li>
 *   <li>The fixed part ({@code base-url + path}) is built and encoded with {@link UriComponentsBuilder} only once.
 *       The variable values have closed alphabets that only contain RFC 3986 unreserved characters
 *       ({@code invitationId}: canonical UUID {@code [0-9a-f-]}; token: URL-safe Base64 {@code [A-Za-z0-9_-]}, 43
 *       characters), so they are validated character by character and copied without transformation: the token arrives
 *       <b>exactly</b> the same and there is no need to create an intermediate {@link String} with it.</li>
 *   <li>The data goes in the <b>fragment</b> ({@code #…}), which the browser does not send to the server in the HTTP
 *   request:
 *       it does not appear in access logs, reverse proxies or in {@code Referer}. It does not protect against browser
 *       extensions
 *       or scripts, history, email providers that rewrite or inspect links, or manual copies.</li>
 *   <li>Only {@code invitationId} and the token. Never email, role, JWT, {@code tokenHash}, keys, inviter or fiscal
 *       or administrative data. Without analytics or tracking parameters.</li>
 *   <li>Opening the link (GET) accepts nothing: the frontend must ask for an explicit action and send the token through
 *   an
 *       authenticated POST (see {@code docs/notification-email-rendering.md}).</li>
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
        // Double check: the fixed part must be exactly the validated configuration, without query or fragment.
        URI uri = URI.create(acceptUrl);
        if (!acceptUrl.equals(frontend.invitationAcceptUrl()) || uri.getRawQuery() != null || uri.getRawFragment() != null
            || uri.getRawUserInfo() != null) {
            throw new IllegalStateException("notification.frontend does not produce a valid acceptance URL");
        }
        this.prefix = (acceptUrl + "#" + INVITATION_ID_PARAM + "=").toCharArray();
    }

    /**
     * @param invitationId the invitation's id (not null, not the nil UUID)
     * @param token        decrypted token, open; it is neither modified nor closed here
     * @return the link, which the caller must close as soon as it has passed it to the template
     * @throws NotificationRenderingException {@link RenderingFailure#INVALID_INVITATION_LINK}, without data in the
     * message
     */
    public SensitiveInvitationLink build(UUID invitationId, DecryptedInvitationToken token) {
        if (invitationId == null || (invitationId.getMostSignificantBits() == 0 && invitationId.getLeastSignificantBits() == 0)) {
            throw renderingFailure();
        }
        if (token == null || token.closed()) {
            throw renderingFailure();
        }
        String id = invitationId.toString();
        String separator = "&" + TOKEN_PARAM + "=";
        int tokenLength = token.length();
        if (tokenLength != InvitationTokenFormat.TOKEN_LENGTH) {
            throw renderingFailure();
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
                char character = chars.charAt(i);
                if (!base64Url(character)) {
                    return false;
                }
                link[tokenStart + i] = character;
            }
            return true;
        });
        if (!valid) {
            java.util.Arrays.fill(link, '\0');
            throw renderingFailure();
        }
        return new SensitiveInvitationLink(link);
    }

    private NotificationRenderingException renderingFailure() {
        metrics.linkBuildFailure(RenderingFailure.INVALID_INVITATION_LINK);
        return new NotificationRenderingException(RenderingFailure.INVALID_INVITATION_LINK);
    }

    private static boolean base64Url(char character) {
        return (character >= 'A' && character <= 'Z') || (character >= 'a' && character <= 'z')
            || (character >= '0' && character <= '9') || character == '-' || character == '_';
    }
}
