package com.sanigest.user.keycloak;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.nimbusds.jose.util.JSONObjectUtils;
import com.sanigest.security.jwt.AccessTokenValidator;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.testcontainers.containers.BindMode;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Real life cycle of authentication against Keycloak 26 with the repository's realm (item 16).
 *
 * <p>Without Direct Access Grants. Each user enters through Authorization Code + PKCE S256 with the public client
 * {@code sanigest-local}: the test does the same as a browser (login form, cookies, redirect with {@code code}) and
 * exchanges the code. The administration API (client {@code admin-cli} of the {@code master} realm) only prepares the
 * test users in this ephemeral instance; the {@code sanigest} realm is not modified. The emails (recovery and
 * verification) are captured by Mailpit, with dummy addresses.
 */
@Testcontainers
class KeycloakAuthLifecycleIntegrationTest {

    static final String REALM = "sanigest";
    static final String CLIENT = "sanigest-local";
    static final String REDIRECT = "http://localhost:3000/";
    static final String ADMIN = "tc-admin";
    /** It only exists in this ephemeral container. */
    static final String ADMIN_PASSWORD = UUID.randomUUID().toString();
    static final Path INFRA = Path.of("..", "..", "infrastructure", "keycloak").toAbsolutePath().normalize();
    static final SecureRandom RANDOM = new SecureRandom();
    static final Network NETWORK = Network.newNetwork();

    @Container
    static final GenericContainer<?> MAILPIT = new GenericContainer<>("axllent/mailpit:v1.35.1")
        .withNetwork(NETWORK).withNetworkAliases("mailpit")
        .withExposedPorts(8025)
        .waitingFor(Wait.forHttp("/api/v1/info").forPort(8025).forStatusCode(200));

    @Container
    static final GenericContainer<?> KEYCLOAK = new GenericContainer<>("quay.io/keycloak/keycloak:26.8.2")
        .withNetwork(NETWORK)
        .withCommand("start-dev", "--import-realm")
        .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", ADMIN)
        .withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", ADMIN_PASSWORD)
        .withEnv("KC_HEALTH_ENABLED", "true")
        .withFileSystemBind(INFRA.resolve("realm-sanigest.json").toString(),
            "/opt/keycloak/data/import/sanigest-realm.json", BindMode.READ_ONLY)
        .withFileSystemBind(INFRA.resolve("themes/sanigest").toString(), "/opt/keycloak/themes/sanigest",
            BindMode.READ_ONLY)
        .withExposedPorts(8080, 9000)
        .waitingFor(Wait.forHttp("/health/ready").forPort(9000).forStatusCode(200)
            .withStartupTimeout(Duration.ofMinutes(3)));

    static String base;
    static String issuer;

    @BeforeAll
    static void urls() {
        base = "http://" + KEYCLOAK.getHost() + ":" + KEYCLOAK.getMappedPort(8080);
        issuer = base + "/realms/" + REALM;
    }

    // ---- Scenarios ---------------------------------------------------------------------------------------------

    @Test
    void realmClientsDoNotAllowDirectAccessGrants() throws Exception {
        var response = post(issuer + "/protocol/openid-connect/token", Map.of("grant_type", "password",
            "client_id", CLIENT, "username", "nadie@example.com", "password", "x".repeat(12)));
        assertEquals("unauthorized_client", json(response.body()).get("error"),
            "The password grant is disabled in the frontend client");
    }

    @Test
    void codeFlowIssuesAccessTokensThatTheServicesAccept() throws Exception {
        var user = TestUser.create();
        Tokens tokens = new Browser().login(user.email, user.password);

        Map<String, Object> claims = claims(tokens.access());
        assertEquals(issuer, claims.get("iss"));
        assertEquals("Bearer", claims.get("typ"));
        assertTrue(String.valueOf(claims.get("aud")).contains("sanigest-api"));
        assertEquals(900L, ((Number) claims.get("exp")).longValue() - ((Number) claims.get("iat")).longValue(),
            "15-minute access token");
        decoder(Clock.systemUTC()).decode(tokens.access());
    }

    @Test
    void anExpiredAccessTokenIsRejectedByTheServiceValidator() throws Exception {
        var user = TestUser.create();
        Tokens tokens = new Browser().login(user.email, user.password);
        Instant expiresAt = Instant.ofEpochSecond(((Number) claims(tokens.access()).get("exp")).longValue());

        // Beyond the exp + 60 s of tolerance of Spring's validator.
        var afterExpiry = Clock.fixed(expiresAt.plus(Duration.ofSeconds(61)), ZoneOffset.UTC);
        assertThrows(JwtException.class, () -> decoder(afterExpiry).decode(tokens.access()));
    }

    @Test
    void refreshRotatesTheRefreshTokenAndAReplayedOneIsRejected() throws Exception {
        var user = TestUser.create();
        Tokens first = new Browser().login(user.email, user.password);

        Tokens second = refresh(first.refresh()).tokens();
        assertNotEquals(first.refresh(), second.refresh(), "rotation: new refresh token");
        decoder(Clock.systemUTC()).decode(second.access());

        var replay = refresh(first.refresh());
        assertEquals("invalid_grant", replay.error(), "reusing an already used refresh token is rejected");
    }

    @Test
    void logoutInvalidatesTheRefreshToken() throws Exception {
        var user = TestUser.create();
        Tokens tokens = new Browser().login(user.email, user.password);

        var logout = post(issuer + "/protocol/openid-connect/logout",
            Map.of("client_id", CLIENT, "refresh_token", tokens.refresh()));
        assertEquals(204, logout.statusCode());
        assertEquals("invalid_grant", refresh(tokens.refresh()).error());
    }

    @Test
    void aDisabledAccountCanNeitherRefreshNorLogIn() throws Exception {
        var user = TestUser.create();
        Tokens tokens = new Browser().login(user.email, user.password);

        admin("PUT", "/users/" + user.id, "{\"enabled\":false}");

        assertEquals("invalid_grant", refresh(tokens.refresh()).error());
        assertNull(new Browser().tryLogin(user.email, user.password), "no authorization code");
    }

    @Test
    void afterAPasswordChangeOnlyTheNewPasswordWorks() throws Exception {
        var user = TestUser.create();
        String newPassword = password();

        admin("PUT", "/users/" + user.id + "/reset-password",
            "{\"type\":\"password\",\"value\":\"" + newPassword + "\",\"temporary\":false}");

        assertNull(new Browser().tryLogin(user.email, user.password), "the previous password no longer works");
        assertNotNull(new Browser().login(user.email, newPassword).access());
    }

    @Test
    void passwordRecoveryByEmailSetsANewPassword() throws Exception {
        var user = TestUser.create();
        String newPassword = password();
        var browser = new Browser();

        String loginPage = browser.get(browser.authorizationUrl()).body();
        String resetPage = browser.get(absolute(link(loginPage, "login-actions/reset-credentials"))).body();
        browser.submit(resetPage, "kc-reset-password-form", Map.of("username", user.email));

        String actionLink = awaitEmailLink(user.email, "action-token");
        var updatePage = browser.followToPage(actionLink);
        var done = browser.submit(updatePage.body(), "kc-passwd-update-form",
            Map.of("password-new", newPassword, "password-confirm", newPassword));
        assertNotNull(browser.codeFrom(done), "after resetting the password the login completes");

        assertNull(new Browser().tryLogin(user.email, user.password));
        assertNotNull(new Browser().login(user.email, newPassword).access());
    }

    @Test
    void anUnverifiedEmailBlocksLoginUntilItIsVerifiedAgain() throws Exception {
        var user = TestUser.create();
        // Like an email change in Keycloak: it becomes unverified again.
        admin("PUT", "/users/" + user.id, "{\"emailVerified\":false,\"requiredActions\":[\"VERIFY_EMAIL\"]}");
        var browser = new Browser();

        var page = browser.submitLogin(user.email, user.password);
        assertNull(browser.codeFrom(page), "without a verified email no code is issued");

        String verifyLink = awaitEmailLink(user.email, "action-token");
        var verified = browser.followToPage(verifyLink);
        String code = browser.codeFrom(verified);
        if (code == null) {
            // Some versions show an intermediate page with a link to continue.
            code = browser.codeFrom(browser.followToPage(absolute(link(verified.body(), "login-actions"))));
        }
        assertNotNull(code, "after verifying the email the login completes");
        Map<String, Object> claims = claims(browser.exchange(code).access());
        assertEquals(Boolean.TRUE, claims.get("email_verified"));
    }

    // ---- Minimal browser (Authorization Code + PKCE) -----------------------------------------------------------

    record Tokens(String access, String refresh) {}

    record TokenResult(Tokens tokens, String error) {}

    final class Browser {
        final HttpClient http = HttpClient.newBuilder()
            .cookieHandler(new LocalhostCookies())
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(10))
            .build();
        final String verifier = randomUrlSafe(48);
        final String state = randomUrlSafe(16);

        String authorizationUrl() throws Exception {
            String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
            return issuer + "/protocol/openid-connect/auth?" + form(Map.of("client_id", CLIENT, "response_type", "code",
                "scope", "openid", "redirect_uri", REDIRECT, "state", state, "code_challenge", challenge,
                "code_challenge_method", "S256"));
        }

        Tokens login(String email, String password) throws Exception {
            String code = tryLogin(email, password);
            assertNotNull(code, "successful login");
            return exchange(code);
        }

        String tryLogin(String email, String password) throws Exception {
            return codeFrom(submitLogin(email, password));
        }

        HttpResponse<String> submitLogin(String email, String password) throws Exception {
            String page = get(authorizationUrl()).body();
            return submit(page, "kc-form-login", Map.of("username", email, "password", password));
        }

        HttpResponse<String> submit(String html, String formId, Map<String, String> fields) throws Exception {
            String action = formAction(html, formId);
            var request = HttpRequest.newBuilder(URI.create(absolute(action)))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form(fields))).build();
            return followKeycloakRedirects(http.send(request, HttpResponse.BodyHandlers.ofString()));
        }

        HttpResponse<String> get(String url) throws Exception {
            return http.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<String> followToPage(String url) throws Exception {
            return followKeycloakRedirects(get(url));
        }

        /** Follows redirects within Keycloak; it stops at the client's one (which contains the code). */
        HttpResponse<String> followKeycloakRedirects(HttpResponse<String> response) throws Exception {
            for (int i = 0; i < 10 && response.statusCode() / 100 == 3; i++) {
                String location = response.headers().firstValue("Location").orElseThrow();
                if (location.startsWith(REDIRECT)) {
                    return response;
                }
                response = get(absolute(location));
            }
            return response;
        }

        String codeFrom(HttpResponse<String> response) {
            if (response.statusCode() / 100 != 3) {
                return null;
            }
            String location = response.headers().firstValue("Location").orElse("");
            if (!location.startsWith(REDIRECT)) {
                return null;
            }
            Map<String, String> query = query(URI.create(location).getRawQuery());
            assertEquals(state, query.get("state"), "state returned unaltered");
            return query.get("code");
        }

        Tokens exchange(String code) throws Exception {
            var response = post(issuer + "/protocol/openid-connect/token", Map.of("grant_type", "authorization_code",
                "client_id", CLIENT, "code", code, "redirect_uri", REDIRECT, "code_verifier", verifier));
            Map<String, Object> body = json(response.body());
            assertEquals(200, response.statusCode(), String.valueOf(body.get("error")));
            return new Tokens((String) body.get("access_token"), (String) body.get("refresh_token"));
        }
    }

    /**
     * Keycloak marks its authentication session cookies {@code Secure; SameSite=None} even over HTTP. A browser (and
     * curl) treats {@code http://localhost} as a secure context and sends them; {@link CookieManager} does not. Here the
     * browser's behavior is reproduced only for the test container's local host.
     */
    static final class LocalhostCookies extends java.net.CookieHandler {
        private final CookieManager delegate = new CookieManager(null, CookiePolicy.ACCEPT_ALL);

        @Override
        public Map<String, List<String>> get(URI uri, Map<String, List<String>> headers) throws java.io.IOException {
            return delegate.get(uri, headers);
        }

        @Override
        public void put(URI uri, Map<String, List<String>> headers) throws java.io.IOException {
            if (!"localhost".equals(uri.getHost()) && !"127.0.0.1".equals(uri.getHost())) {
                delegate.put(uri, headers);
                return;
            }
            var relaxed = new LinkedHashMap<String, List<String>>();
            headers.forEach((name, values) -> relaxed.put(name, name != null && name.equalsIgnoreCase("Set-Cookie")
                ? values.stream().map(candidate -> candidate.replaceAll("(?i);\\s*Secure", "")).toList()
                : values));
            delegate.put(uri, relaxed);
        }
    }

    // ---- Test users (only in this ephemeral instance) ----------------------------------------------------------

    record TestUser(String id, String email, String password) {
        static TestUser create() throws Exception {
            String email = "lifecycle-" + UUID.randomUUID() + "@example.com";
            String password = KeycloakAuthLifecycleIntegrationTest.password();
            var created = admin("POST", "/users", """
                {"username":"%s","email":"%s","firstName":"Prueba","lastName":"Ciclo","enabled":true,
                 "emailVerified":true,"credentials":[{"type":"password","value":"%s","temporary":false}]}
                """.formatted(email, email, password));
            assertEquals(201, created.statusCode(), created.body());
            String location = created.headers().firstValue("Location").orElseThrow();
            return new TestUser(location.substring(location.lastIndexOf('/') + 1), email, password);
        }
    }

    static HttpResponse<String> admin(String method, String path, String body) throws Exception {
        var token = post(base + "/realms/master/protocol/openid-connect/token", Map.of("grant_type", "password",
            "client_id", "admin-cli", "username", ADMIN, "password", ADMIN_PASSWORD));
        String accessToken = (String) json(token.body()).get("access_token");
        var request = HttpRequest.newBuilder(URI.create(base + "/admin/realms/" + REALM + path))
            .header("Authorization", "Bearer " + accessToken)
            .header("Content-Type", "application/json")
            .method(method, HttpRequest.BodyPublishers.ofString(body)).build();
        var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertTrue(response.statusCode() / 100 == 2, method + " " + path + " -> " + response.statusCode());
        return response;
    }

    // ---- Utilities ---------------------------------------------------------------------------------------------

    static TokenResult refresh(String refreshToken) throws Exception {
        var response = post(issuer + "/protocol/openid-connect/token",
            Map.of("grant_type", "refresh_token", "client_id", CLIENT, "refresh_token", refreshToken));
        Map<String, Object> body = json(response.body());
        if (response.statusCode() != 200) {
            return new TokenResult(null, (String) body.get("error"));
        }
        return new TokenResult(new Tokens((String) body.get("access_token"), (String) body.get("refresh_token")), null);
    }

    static NimbusJwtDecoder decoder(Clock clock) {
        var decoder = NimbusJwtDecoder.withJwkSetUri(issuer + "/protocol/openid-connect/certs").build();
        var timestamps = new JwtTimestampValidator();
        timestamps.setClock(clock);
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(timestamps, new JwtIssuerValidator(issuer),
            new AccessTokenValidator("sanigest-api")));
        return decoder;
    }

    static String awaitEmailLink(String recipient, String marker) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        var http = HttpClient.newHttpClient();
        String mailpit = "http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025);
        while (System.nanoTime() < deadline) {
            var search = http.send(HttpRequest.newBuilder(URI.create(mailpit + "/api/v1/search?query="
                + URLEncoder.encode("to:" + recipient, StandardCharsets.UTF_8))).GET().build(),
                HttpResponse.BodyHandlers.ofString());
            List<?> messages = (List<?>) json(search.body()).get("messages");
            if (messages != null && !messages.isEmpty()) {
                String id = (String) ((Map<?, ?>) messages.getFirst()).get("ID");
                var message = http.send(HttpRequest.newBuilder(URI.create(mailpit + "/api/v1/message/" + id)).GET()
                    .build(), HttpResponse.BodyHandlers.ofString());
                String text = (String) json(message.body()).get("Text");
                Matcher matcher = Pattern.compile("https?://\\S*" + Pattern.quote(marker) + "\\S*").matcher(text);
                if (matcher.find()) {
                    return matcher.group();
                }
            }
            Thread.sleep(250);
        }
        return fail("no email for the test recipient");
    }

    static HttpResponse<String> post(String url, Map<String, String> fields) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(url))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(form(fields))).build(), HttpResponse.BodyHandlers.ofString());
    }

    static Map<String, Object> json(String body) throws Exception {
        return JSONObjectUtils.parse(body);
    }

    static Map<String, Object> claims(String jwt) throws Exception {
        return json(new String(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]), StandardCharsets.UTF_8));
    }

    static String formAction(String html, String formId) {
        Matcher forms = Pattern.compile("<form[^>]*>", Pattern.CASE_INSENSITIVE).matcher(html);
        while (forms.find()) {
            String tag = forms.group();
            if (tag.contains("id=\"" + formId + "\"")) {
                Matcher action = Pattern.compile("action=\"([^\"]+)\"").matcher(tag);
                assertTrue(action.find(), "form without action");
                return unescape(action.group(1));
            }
        }
        return fail("the form was not found " + formId);
    }

    static String link(String html, String containing) {
        Matcher matcher = Pattern.compile("href=\"([^\"]*" + Pattern.quote(containing) + "[^\"]*)\"").matcher(html);
        assertTrue(matcher.find(), "no link " + containing);
        return unescape(matcher.group(1));
    }

    static String absolute(String url) {
        return url.startsWith("http") ? url : base + url;
    }

    static String unescape(String html) {
        return html.replace("&amp;", "&");
    }

    static String form(Map<String, String> fields) {
        return new LinkedHashMap<>(fields).entrySet().stream()
            .map(entry -> URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8) + "="
                + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8))
            .collect(Collectors.joining("&"));
    }

    static Map<String, String> query(String raw) {
        return java.util.Arrays.stream(raw.split("&")).map(part -> part.split("=", 2))
            .collect(Collectors.toMap(parameter -> parameter[0],
                parameter -> URLDecoder.decode(parameter.length > 1 ? parameter[1] : "", StandardCharsets.UTF_8),
                (left, right) -> left));
    }

    static String password() {
        return "Pw-" + randomUrlSafe(18);
    }

    static String randomUrlSafe(int bytes) {
        byte[] randomBytes = new byte[bytes];
        RANDOM.nextBytes(randomBytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
    }

    static {
        assertFalse(ADMIN_PASSWORD.isBlank());
    }
}
