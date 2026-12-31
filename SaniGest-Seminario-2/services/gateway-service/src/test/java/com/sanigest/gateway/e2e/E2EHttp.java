package com.sanigest.gateway.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * HTTP utilities for the E2E harness: Keycloak admin, PKCE browser, requests to the Gateway.
 */
public final class E2EHttp {

    static final ObjectMapper JSON = new ObjectMapper();
    static final String REALM = "sanigest";
    static final String CLIENT = "sanigest-local";
    static final String REDIRECT = "http://localhost:3000/";
    static final SecureRandom RANDOM = new SecureRandom();

    private E2EHttp() {}

    // ---- Keycloak admin -------------------------------------------------------------------------

    public static String adminToken(String base, String user, String password) throws Exception {
        var resp = post(base + "/realms/master/protocol/openid-connect/token",
            Map.of("grant_type", "password", "client_id", "admin-cli",
                "username", user, "password", password));
        assertEquals(200, resp.statusCode(), "admin token: " + resp.body());
        return (String) json(resp.body()).get("access_token");
    }

    public static String createUser(String base, String adminToken,
            String email, String password, boolean emailVerified) throws Exception {
        String body = JSON.writeValueAsString(Map.of(
            "username", email, "email", email,
            "firstName", "E2E", "lastName", "User",
            "enabled", true, "emailVerified", emailVerified,
            "credentials", List.of(Map.of("type", "password", "value", password, "temporary", false))));
        var resp = adminRequest("POST", base, adminToken, "/users", body);
        assertEquals(201, resp.statusCode(), "createUser: " + resp.body());
        String loc = resp.headers().firstValue("Location").orElseThrow();
        return loc.substring(loc.lastIndexOf('/') + 1);
    }

    public static void updateUser(String base, String adminToken, String userId, Map<String, Object> attrs) throws Exception {
        var resp = adminRequest("PUT", base, adminToken, "/users/" + userId, JSON.writeValueAsString(attrs));
        assertTrue(resp.statusCode() / 100 == 2, "updateUser: " + resp.body());
    }

    public static void upsertServiceClient(String base, String adminToken, String clientId, String secret,
            String[] scopes, String[] audiences) throws Exception {
        // Check if exists
        var search = adminRequest("GET", base, adminToken, "/clients?clientId=" + clientId, null);
        JsonNode existing = JSON.readTree(search.body());
        String internalId = null;
        if (existing.isArray() && existing.size() > 0) {
            internalId = existing.get(0).get("id").asText();
        }

        ObjectNode client = JSON.createObjectNode();
        client.put("clientId", clientId);
        client.put("secret", secret);
        client.put("enabled", true);
        client.put("publicClient", false);
        client.put("standardFlowEnabled", false);
        client.put("directAccessGrantsEnabled", false);
        client.put("serviceAccountsEnabled", true);
        client.put("fullScopeAllowed", false);
        client.put("protocol", "openid-connect");

        if (internalId == null) {
            var resp = adminRequest("POST", base, adminToken, "/clients", JSON.writeValueAsString(client));
            assertEquals(201, resp.statusCode(), "createClient " + clientId + ": " + resp.body());
            String loc = resp.headers().firstValue("Location").orElseThrow();
            internalId = loc.substring(loc.lastIndexOf('/') + 1);
        } else {
            adminRequest("PUT", base, adminToken, "/clients/" + internalId, JSON.writeValueAsString(client));
        }

        // Add audience mappers for each target audience
        for (String aud : audiences) {
            ObjectNode mapper = JSON.createObjectNode();
            mapper.put("name", "aud-" + aud);
            mapper.put("protocol", "openid-connect");
            mapper.put("protocolMapper", "oidc-audience-mapper");
            mapper.put("consentRequired", false);
            ObjectNode config = JSON.createObjectNode();
            config.put("included.client.audience", aud);
            config.put("id.token.claim", "false");
            config.put("access.token.claim", "true");
            mapper.set("config", config);
            adminRequest("POST", base, adminToken, "/clients/" + internalId + "/protocol-mappers/models",
                JSON.writeValueAsString(mapper));
        }
    }

    public static void configureRealmSmtp(String base, String adminToken, String smtpHost, int smtpPort) throws Exception {
        // GET current realm to preserve existing settings, then PATCH smtpServer
        var getResp = adminRequest("GET", base, adminToken, "", null);
        @SuppressWarnings("unchecked")
        var realm = (java.util.Map<String, Object>) JSON.readValue(getResp.body(), java.util.Map.class);
        realm.put("smtpServer", Map.of(
            "host", smtpHost, "port", String.valueOf(smtpPort),
            "from", "no-reply@sanigest.local", "fromDisplayName", "SaniGest",
            "auth", "false", "ssl", "false", "starttls", "false"));
        adminRequest("PUT", base, adminToken, "", JSON.writeValueAsString(realm));
    }

    static HttpResponse<String> adminRequest(String method, String base, String token, String path, String body) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create(base + "/admin/realms/" + REALM + path))
            .header("Authorization", "Bearer " + token)
            .header("Content-Type", "application/json");
        if (body == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.method(method, HttpRequest.BodyPublishers.ofString(body));
        }
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    // ---- PKCE browser ---------------------------------------------------------------------------

    public static final class Browser {
        final String issuer;
        final HttpClient http;
        final String verifier = randomUrlSafe(48);
        final String state    = randomUrlSafe(16);

        public Browser(String issuer) {
            this.issuer = issuer;
            this.http = HttpClient.newBuilder()
                .cookieHandler(new LocalhostCookies())
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        }

        public String authorizationUrl() throws Exception {
            String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
            return issuer + "/protocol/openid-connect/auth?" + form(Map.of(
                "client_id", CLIENT, "response_type", "code",
                "scope", "openid", "redirect_uri", REDIRECT,
                "state", state, "code_challenge", challenge, "code_challenge_method", "S256"));
        }

        public Tokens login(String email, String password) throws Exception {
            var resp = submitLogin(email, password);
            String code = codeFrom(resp);
            assertNotNull(code, () -> "login failed for " + email + " status=" + resp.statusCode()
                + " page=" + pageHint(resp.body()));
            return exchange(code);
        }

        /** Extracts the title and error message of Keycloak's page, without dumping the full HTML. */
        static String pageHint(String html) {
            if (html == null) return "";
            var m = java.util.regex.Pattern.compile("(?s)<title>(.*?)</title>|id=\"input-error[^\"]*\"[^>]*>(.*?)<|class=\"[^\"]*alert[^\"]*\"[^>]*>\\s*(?:<[^>]+>\\s*)*([^<]{3,120})")
                .matcher(html);
            var sb = new StringBuilder();
            while (m.find() && sb.length() < 400) {
                for (int g = 1; g <= 3; g++) if (m.group(g) != null) sb.append(m.group(g).strip()).append(" | ");
            }
            return sb.toString();
        }

        public String tryLogin(String email, String password) throws Exception {
            return codeFrom(submitLogin(email, password));
        }

        public HttpResponse<String> submitLogin(String email, String password) throws Exception {
            String page = get(authorizationUrl()).body();
            return submit(page, "kc-form-login", Map.of("username", email, "password", password));
        }

        public HttpResponse<String> submit(String html, String formId, Map<String, String> fields) throws Exception {
            String action = formAction(html, formId);
            var req = HttpRequest.newBuilder(URI.create(absolute(action)))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form(fields))).build();
            return followKeycloakRedirects(http.send(req, HttpResponse.BodyHandlers.ofString()));
        }

        public HttpResponse<String> get(String url) throws Exception {
            return http.send(HttpRequest.newBuilder(URI.create(url)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        }

        public HttpResponse<String> followToPage(String url) throws Exception {
            return followKeycloakRedirects(get(url));
        }

        HttpResponse<String> followKeycloakRedirects(HttpResponse<String> response) throws Exception {
            for (int i = 0; i < 10 && response.statusCode() / 100 == 3; i++) {
                String loc = response.headers().firstValue("Location").orElseThrow();
                if (loc.startsWith(REDIRECT)) return response;
                response = get(absolute(loc));
            }
            return response;
        }

        public String codeFrom(HttpResponse<String> response) {
            if (response.statusCode() / 100 != 3) return null;
            String loc = response.headers().firstValue("Location").orElse("");
            if (!loc.startsWith(REDIRECT)) return null;
            Map<String, String> q = queryParams(URI.create(loc).getRawQuery());
            assertEquals(state, q.get("state"), "state mismatch");
            return q.get("code");
        }

        public Tokens exchange(String code) throws Exception {
            var resp = post(issuer + "/protocol/openid-connect/token", Map.of(
                "grant_type", "authorization_code", "client_id", CLIENT,
                "code", code, "redirect_uri", REDIRECT, "code_verifier", verifier));
            Map<String, Object> body = json(resp.body());
            assertEquals(200, resp.statusCode(), String.valueOf(body.get("error")));
            return new Tokens((String) body.get("access_token"), (String) body.get("refresh_token"));
        }

        String absolute(String url) {
            if (url.startsWith("http")) return url;
            return issuer.substring(0, issuer.indexOf("/realms")) + url;
        }
    }

    public record Tokens(String access, String refresh) {}

    // ---- Mailpit --------------------------------------------------------------------------------

    public static String awaitEmailLink(String mailpitBase, String recipient, String marker) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        var http = HttpClient.newHttpClient();
        while (System.nanoTime() < deadline) {
            var resp = http.send(HttpRequest.newBuilder(URI.create(
                mailpitBase + "/api/v1/search?query=" + URLEncoder.encode("to:" + recipient, StandardCharsets.UTF_8)))
                .GET().build(), HttpResponse.BodyHandlers.ofString());
            JsonNode msgs = JSON.readTree(resp.body()).get("messages");
            if (msgs != null && msgs.isArray() && msgs.size() > 0) {
                String id = msgs.get(0).get("ID").asText();
                var msg = http.send(HttpRequest.newBuilder(URI.create(mailpitBase + "/api/v1/message/" + id))
                    .GET().build(), HttpResponse.BodyHandlers.ofString());
                String text = JSON.readTree(msg.body()).get("Text").asText();
                Matcher m = Pattern.compile("https?://\\S*" + Pattern.quote(marker) + "\\S*").matcher(text);
                if (m.find()) return m.group();
            }
            Thread.sleep(300);
        }
        return fail("no email with marker '" + marker + "' for " + recipient);
    }

    public static List<JsonNode> messagesTo(String mailpitBase, String address) throws Exception {
        var resp = HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI.create(mailpitBase + "/api/v1/messages?limit=500")).GET().build(),
            HttpResponse.BodyHandlers.ofString());
        var result = new java.util.ArrayList<JsonNode>();
        JsonNode msgs = JSON.readTree(resp.body()).get("messages");
        if (msgs == null) return result;
        for (JsonNode m : msgs) {
            JsonNode to = m.get("To");
            if (to != null) for (JsonNode t : to) {
                if (address.equals(t.get("Address").asText())) { result.add(m); break; }
            }
        }
        return result;
    }

    /** Plain text of a message of {@link #messagesTo}. */
    public static String messageText(String mailpitBase, String messageId) throws Exception {
        var resp = HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI.create(mailpitBase + "/api/v1/message/" + messageId)).GET().build(),
            HttpResponse.BodyHandlers.ofString());
        return JSON.readTree(resp.body()).path("Text").asText();
    }

    public static void deleteAllMessages(String mailpitBase) throws Exception {
        HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI.create(mailpitBase + "/api/v1/messages"))
                .DELETE().build(), HttpResponse.BodyHandlers.discarding());
    }

    // ---- Gateway REST ---------------------------------------------------------------------------

    public static JsonNode gatewayGet(String gatewayBase, String path, String token) throws Exception {
        var resp = HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI.create(gatewayBase + path))
                .header("Authorization", "Bearer " + token).GET().build(),
            HttpResponse.BodyHandlers.ofString());
        return JSON.readTree(resp.body());
    }

    public static JsonNode gatewayPost(String gatewayBase, String path, String token, Object body) throws Exception {
        var resp = HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI.create(gatewayBase + path))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build(),
            HttpResponse.BodyHandlers.ofString());
        return JSON.readTree(resp.body());
    }

    public static JsonNode gatewayPatch(String gatewayBase, String path, String token, Object body) throws Exception {
        var resp = HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI.create(gatewayBase + path))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build(),
            HttpResponse.BodyHandlers.ofString());
        return JSON.readTree(resp.body());
    }

    public static JsonNode gatewayDelete(String gatewayBase, String path, String token) throws Exception {
        var resp = HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI.create(gatewayBase + path))
                .header("Authorization", "Bearer " + token)
                .DELETE().build(),
            HttpResponse.BodyHandlers.ofString());
        return JSON.readTree(resp.body());
    }

    // ---- Refresh token --------------------------------------------------------------------------

    public static Tokens refresh(String issuer, String refreshToken) throws Exception {
        var resp = post(issuer + "/protocol/openid-connect/token",
            Map.of("grant_type", "refresh_token", "client_id", CLIENT, "refresh_token", refreshToken));
        Map<String, Object> body = json(resp.body());
        if (resp.statusCode() != 200) return null;
        return new Tokens((String) body.get("access_token"), (String) body.get("refresh_token"));
    }

    public static String refreshError(String issuer, String refreshToken) throws Exception {
        var resp = post(issuer + "/protocol/openid-connect/token",
            Map.of("grant_type", "refresh_token", "client_id", CLIENT, "refresh_token", refreshToken));
        if (resp.statusCode() == 200) return null;
        return (String) json(resp.body()).get("error");
    }

    public static void logout(String issuer, String refreshToken) throws Exception {
        post(issuer + "/protocol/openid-connect/logout",
            Map.of("client_id", CLIENT, "refresh_token", refreshToken));
    }

    // ---- Await ----------------------------------------------------------------------------------

    @FunctionalInterface
    public interface Check { boolean ok() throws Exception; }

    public static void await(String what, Check check) throws Exception {
        await(what, check, 90);
    }

    public static void await(String what, Check check, int timeoutSeconds) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        while (!check.ok()) {
            if (System.nanoTime() > deadline) fail("timeout waiting for: " + what);
            Thread.sleep(250);
        }
    }

    // ---- Internal utilities --------------------------------------------------------------------

    static HttpResponse<String> post(String url, Map<String, String> fields) throws Exception {
        return HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form(fields))).build(),
            HttpResponse.BodyHandlers.ofString());
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> json(String body) throws Exception {
        return JSON.readValue(body, Map.class);
    }

    static String form(Map<String, String> fields) {
        return new LinkedHashMap<>(fields).entrySet().stream()
            .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
            .collect(Collectors.joining("&"));
    }

    static Map<String, String> queryParams(String raw) {
        if (raw == null || raw.isBlank()) return Map.of();
        return Arrays.stream(raw.split("&")).map(p -> p.split("=", 2))
            .collect(Collectors.toMap(p -> p[0],
                p -> URLDecoder.decode(p.length > 1 ? p[1] : "", StandardCharsets.UTF_8),
                (a, b) -> a));
    }

    static String formAction(String html, String formId) {
        Matcher forms = Pattern.compile("<form[^>]*>", Pattern.CASE_INSENSITIVE).matcher(html);
        while (forms.find()) {
            String tag = forms.group();
            if (tag.contains("id=\"" + formId + "\"")) {
                Matcher action = Pattern.compile("action=\"([^\"]+)\"").matcher(tag);
                assertTrue(action.find(), "form without action: " + formId);
                return action.group(1).replace("&amp;", "&");
            }
        }
        return fail("form not found: " + formId);
    }

    static String randomUrlSafe(int bytes) {
        byte[] b = new byte[bytes];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    /** The run's ephemeral password: the scenarios sign up and then log in with the same one. */
    private static final String RUN_PASSWORD = "Pw-" + randomUrlSafe(12);
    static String password() { return RUN_PASSWORD; }

    static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@e2e.test";
    }

    /** Accepts Secure cookies on localhost (same as KeycloakAuthLifecycleIntegrationTest). */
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
            headers.forEach((name, values) -> relaxed.put(name,
                name != null && name.equalsIgnoreCase("Set-Cookie")
                    ? values.stream().map(v -> v.replaceAll("(?i);\\s*Secure", "")).toList()
                    : values));
            delegate.put(uri, relaxed);
        }
    }
}
