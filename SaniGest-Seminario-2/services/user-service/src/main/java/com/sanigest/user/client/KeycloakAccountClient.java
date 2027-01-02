package com.sanigest.user.client;

import com.nimbusds.jose.util.JSONObjectUtils;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.security.identity.ServiceClientProperties;
import com.sanigest.security.identity.ServiceTokenException;
import com.sanigest.security.identity.ServiceTokenProvider;
import com.sanigest.user.config.properties.KeycloakAccountProperties;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.time.Duration;
import java.util.Map;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Passwords in Keycloak. It checks the current one with a password grant, so that failures count for the realm's brute
 * force protection, and saves the new one with the administration API, which applies the password policy.
 * It never logs passwords, tokens or response bodies.
 */
@Component
@EnableConfigurationProperties(KeycloakAccountProperties.class)
public class KeycloakAccountClient {

    private static final Logger log = LoggerFactory.getLogger(KeycloakAccountClient.class);

    static final String WRONG_PASSWORD = "currentPassword: wrongPassword";
    static final String REJECTED_PASSWORD = "newPassword: passwordRejected";
    static final String LOCKED = "passwordLocked";

    private final KeycloakAccountProperties properties;
    private final HttpClient http;
    private final ServiceTokenProvider tokens;
    private final URI tokenUri;
    private final String adminUrl;

    public KeycloakAccountClient(KeycloakAccountProperties properties) {
        this.properties = properties;
        this.http = HttpClient.newBuilder().connectTimeout(properties.timeout())
            .followRedirects(HttpClient.Redirect.NEVER).build();
        this.tokenUri = URI.create(properties.serverUrl() + "/realms/" + properties.realm()
            + "/protocol/openid-connect/token");
        this.adminUrl = properties.serverUrl() + "/admin/realms/" + properties.realm();
        this.tokens = ServiceTokenProvider.create(new ServiceClientProperties(properties.clientId(),
            properties.clientSecret(), tokenUri, Duration.ofSeconds(60), properties.timeout()));
    }

    /** @param subject the user's id in Keycloak ({@code sub} claim of the already validated JWT) */
    public void changePassword(String subject, String currentPassword, String newPassword) {
        verify(subject, currentPassword);
        var response = callAdminApi("PUT", "/users/" + encode(subject) + "/reset-password",
            Map.of("type", "password", "value", newPassword, "temporary", false));
        if (response.statusCode() == 400) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, REJECTED_PASSWORD);
        }
        requireSuccess(response, "reset-password");
    }

    private void verify(String subject, String password) {
        var user = callAdminApi("GET", "/users/" + encode(subject), null);
        requireSuccess(user, "users");
        String username = (String) parse(user).get("username");

        var response = send(HttpRequest.newBuilder(tokenUri)
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(BodyPublishers.ofString(encodeForm(Map.of("grant_type", "password", "client_id",
                properties.clientId(),
                "client_secret", properties.clientSecret(), "username", username, "password", password)))));
        if (response.statusCode() == 200) {
            closeSession(parse(response).get("session_state"));
            return;
        }
        // Keycloak answers the same to a wrong password and to a locked account; they are told apart separately.
        if ("invalid_grant".equals(parse(response).get("error"))) {
            var attempts = callAdminApi("GET", "/attack-detection/brute-force/users/" + encode(subject), null);
            if (attempts.statusCode() == 200 && Boolean.TRUE.equals(parse(attempts).get("disabled"))) {
                throw new ServiceException(ErrorCode.RESOURCE_EXHAUSTED, LOCKED);
            }
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, WRONG_PASSWORD);
        }
        throw unavailableError("password grant", response.statusCode());
    }

    /** The check opens a session nobody will use. If it cannot be closed, it expires on its own: it does not prevent the change. */
    private void closeSession(Object sessionId) {
        if (!(sessionId instanceof String id)) {
            return;
        }
        int status = callAdminApi("DELETE", "/sessions/" + encode(id), null).statusCode();
        if (status / 100 != 2 && status != 404) {
            log.warn("Could not close the verification session: status={}", status);
        }
    }

    private HttpResponse<String> callAdminApi(String method, String path, Map<String, Object> body) {
        String token;
        try {
            token = tokens.getToken();
        } catch (ServiceTokenException exception) {
            throw new ServiceException(ErrorCode.UNAVAILABLE, "Identity service not available");
        }
        return send(HttpRequest.newBuilder(URI.create(adminUrl + path))
            .header("Authorization", "Bearer " + token)
            .header("Content-Type", "application/json")
            .method(method, body == null ? BodyPublishers.noBody()
                : BodyPublishers.ofString(JSONObjectUtils.toJSONString(body))));
    }

    private HttpResponse<String> send(HttpRequest.Builder request) {
        try {
            return http.send(request.timeout(properties.timeout()).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException exception) {
            log.warn("Keycloak did not respond: type={}", exception.getClass().getSimpleName());
            throw new ServiceException(ErrorCode.UNAVAILABLE, "Identity service not available");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ServiceException(ErrorCode.UNAVAILABLE, "Identity service not available");
        }
    }

    private static void requireSuccess(HttpResponse<String> response, String operation) {
        if (response.statusCode() / 100 != 2) {
            throw unavailableError(operation, response.statusCode());
        }
    }

    private static ServiceException unavailableError(String operation, int status) {
        log.warn("Keycloak rejected the operation: operation={}, status={}", operation, status);
        return new ServiceException(ErrorCode.UNAVAILABLE, "Identity service not available");
    }

    private static Map<String, Object> parse(HttpResponse<String> response) {
        try {
            return JSONObjectUtils.parse(response.body());
        } catch (ParseException exception) {
            throw unavailableError("invalid response", response.statusCode());
        }
    }

    private static String encodeForm(Map<String, String> fields) {
        return fields.entrySet().stream().map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue()))
            .collect(Collectors.joining("&"));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
