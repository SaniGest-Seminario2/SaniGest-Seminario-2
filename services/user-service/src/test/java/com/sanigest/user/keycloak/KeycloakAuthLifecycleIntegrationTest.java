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
 * Ciclo de vida real de la autenticación contra Keycloak 26 con el realm del repositorio (item 16).
 *
 * <p>Sin Direct Access Grants. Cada usuario entra por Authorization Code + PKCE S256 con el cliente público
 * {@code sanigest-local}: la prueba hace lo mismo que un navegador (formulario de login, cookies, redirección con
 * {@code code}) y canjea el código. La API de administración (cliente {@code admin-cli} del realm {@code master}) solo
 * prepara los usuarios de prueba en esta instancia efímera; el realm {@code sanigest} no se modifica. Los correos
 * (recuperación y verificación) los captura Mailpit, con direcciones ficticias.
 */
@Testcontainers
class KeycloakAuthLifecycleIntegrationTest {

    static final String REALM = "sanigest";
    static final String CLIENT = "sanigest-local";
    static final String REDIRECT = "http://localhost:3000/";
    static final String ADMIN = "tc-admin";
    /** Solo existe en este contenedor efímero. */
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

    // ---- Escenarios ---------------------------------------------------------------------------------------------

    @Test
    void realmClientsDoNotAllowDirectAccessGrants() throws Exception {
        var response = post(issuer + "/protocol/openid-connect/token", Map.of("grant_type", "password",
            "client_id", CLIENT, "username", "nadie@example.com", "password", "x".repeat(12)));
        assertEquals("unauthorized_client", json(response.body()).get("error"),
            "El password grant está deshabilitado en el cliente del frontend");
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
            "access token de 15 minutos");
        decoder(Clock.systemUTC()).decode(tokens.access());
    }

    @Test
    void anExpiredAccessTokenIsRejectedByTheServiceValidator() throws Exception {
        var user = TestUser.create();
        Tokens tokens = new Browser().login(user.email, user.password);
        Instant exp = Instant.ofEpochSecond(((Number) claims(tokens.access()).get("exp")).longValue());

        // Más allá del exp + 60 s de tolerancia del validador de Spring.
        var afterExpiry = Clock.fixed(exp.plus(Duration.ofSeconds(61)), ZoneOffset.UTC);
        assertThrows(JwtException.class, () -> decoder(afterExpiry).decode(tokens.access()));
    }

    @Test
    void refreshRotatesTheRefreshTokenAndAReplayedOneIsRejected() throws Exception {
        var user = TestUser.create();
        Tokens first = new Browser().login(user.email, user.password);

        Tokens second = refresh(first.refresh()).tokens();
        assertNotEquals(first.refresh(), second.refresh(), "rotación: refresh token nuevo");
        decoder(Clock.systemUTC()).decode(second.access());

        var replay = refresh(first.refresh());
        assertEquals("invalid_grant", replay.error(), "reutilizar un refresh token ya usado se rechaza");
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
        assertNull(new Browser().tryLogin(user.email, user.password), "sin código de autorización");
    }

    @Test
    void afterAPasswordChangeOnlyTheNewPasswordWorks() throws Exception {
        var user = TestUser.create();
        String newPassword = password();

        admin("PUT", "/users/" + user.id + "/reset-password",
            "{\"type\":\"password\",\"value\":\"" + newPassword + "\",\"temporary\":false}");

        assertNull(new Browser().tryLogin(user.email, user.password), "la contraseña anterior ya no sirve");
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
        assertNotNull(browser.codeFrom(done), "tras restablecer la contraseña se completa el login");

        assertNull(new Browser().tryLogin(user.email, user.password));
        assertNotNull(new Browser().login(user.email, newPassword).access());
    }

    @Test
    void anUnverifiedEmailBlocksLoginUntilItIsVerifiedAgain() throws Exception {
        var user = TestUser.create();
        // Como un cambio de correo en Keycloak: vuelve a quedar sin verificar.
        admin("PUT", "/users/" + user.id, "{\"emailVerified\":false,\"requiredActions\":[\"VERIFY_EMAIL\"]}");
        var browser = new Browser();

        var page = browser.submitLogin(user.email, user.password);
        assertNull(browser.codeFrom(page), "sin correo verificado no se emite código");

        String verifyLink = awaitEmailLink(user.email, "action-token");
        var verified = browser.followToPage(verifyLink);
        String code = browser.codeFrom(verified);
        if (code == null) {
            // Algunas versiones muestran una página intermedia con un enlace para continuar.
            code = browser.codeFrom(browser.followToPage(absolute(link(verified.body(), "login-actions"))));
        }
        assertNotNull(code, "tras verificar el correo se completa el login");
        Map<String, Object> claims = claims(browser.exchange(code).access());
        assertEquals(Boolean.TRUE, claims.get("email_verified"));
    }

    // ---- Navegador mínimo (Authorization Code + PKCE) -----------------------------------------------------------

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
            assertNotNull(code, "login correcto");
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

        /** Sigue redirecciones dentro de Keycloak; se detiene en la del cliente (que contiene el código). */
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
            assertEquals(state, query.get("state"), "state devuelto sin alterar");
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
     * Keycloak marca sus cookies de sesión de autenticación {@code Secure; SameSite=None} incluso por HTTP. Un navegador
     * (y curl) trata {@code http://localhost} como contexto seguro y las envía; {@link CookieManager} no. Aquí se
     * reproduce el comportamiento del navegador solo para el host local del contenedor de prueba.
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
                ? values.stream().map(v -> v.replaceAll("(?i);\\s*Secure", "")).toList()
                : values));
            delegate.put(uri, relaxed);
        }
    }

    // ---- Usuarios de prueba (solo en esta instancia efímera) ----------------------------------------------------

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

    // ---- Utilidades ---------------------------------------------------------------------------------------------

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
                Matcher m = Pattern.compile("https?://\\S*" + Pattern.quote(marker) + "\\S*").matcher(text);
                if (m.find()) {
                    return m.group();
                }
            }
            Thread.sleep(250);
        }
        return fail("sin correo para el destinatario de prueba");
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
                assertTrue(action.find(), "formulario sin action");
                return unescape(action.group(1));
            }
        }
        return fail("no se encontró el formulario " + formId);
    }

    static String link(String html, String containing) {
        Matcher m = Pattern.compile("href=\"([^\"]*" + Pattern.quote(containing) + "[^\"]*)\"").matcher(html);
        assertTrue(m.find(), "sin enlace " + containing);
        return unescape(m.group(1));
    }

    static String absolute(String url) {
        return url.startsWith("http") ? url : base + url;
    }

    static String unescape(String html) {
        return html.replace("&amp;", "&");
    }

    static String form(Map<String, String> fields) {
        return new LinkedHashMap<>(fields).entrySet().stream()
            .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
            .collect(Collectors.joining("&"));
    }

    static Map<String, String> query(String raw) {
        return java.util.Arrays.stream(raw.split("&")).map(p -> p.split("=", 2))
            .collect(Collectors.toMap(p -> p[0], p -> URLDecoder.decode(p.length > 1 ? p[1] : "", StandardCharsets.UTF_8),
                (a, b) -> a));
    }

    static String password() {
        return "Pw-" + randomUrlSafe(18);
    }

    static String randomUrlSafe(int bytes) {
        byte[] b = new byte[bytes];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    static {
        assertFalse(ADMIN_PASSWORD.isBlank());
    }
}
