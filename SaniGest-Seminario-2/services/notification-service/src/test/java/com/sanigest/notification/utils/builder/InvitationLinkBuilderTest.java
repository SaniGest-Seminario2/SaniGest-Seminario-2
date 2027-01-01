package com.sanigest.notification.utils.builder;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.notification.config.properties.FrontendProperties;
import com.sanigest.notification.enums.failure.RenderingFailure;
import com.sanigest.notification.exceptions.NotificationRenderingException;
import com.sanigest.notification.metrics.RenderingMetrics;
import com.sanigest.notification.security.DecryptedInvitationToken;
import com.sanigest.notification.security.SecurityTestAccess;
import com.sanigest.notification.support.InvitationEventFixtures;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.lang.reflect.Modifier;
import java.net.URI;
import java.util.Arrays;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** §31. Exclusively synthetic tokens and links. */
class InvitationLinkBuilderTest {

    static final UUID INVITATION = UUID.fromString("3f2b8c1e-9a4d-4e6f-8b7a-0c1d2e3f4a5b");

    SimpleMeterRegistry registry;
    InvitationLinkBuilder builder;
    String rawToken;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        builder = builder("https://app.sanigest.example", "/invitations/accept");
        rawToken = InvitationEventFixtures.newToken();
    }

    // ---------- 1-7: correct link ----------

    @Test
    void tc01To07BuildsTheExactLinkWithConfiguredBaseAndPathAndUnmodifiedToken() {
        String link = build(INVITATION, rawToken);
        assertEquals("https://app.sanigest.example/invitations/accept#invitationId=" + INVITATION + "&token=" + rawToken, link);

        URI uri = URI.create(link); // Syntactically valid URI, without pending encodings
        assertEquals("https", uri.getScheme());
        assertEquals("app.sanigest.example", uri.getHost());
        assertEquals("/invitations/accept", uri.getPath());
        assertNull(uri.getRawQuery(), "nothing in the query: the data goes in the fragment");
        assertEquals("invitationId=" + INVITATION + "&token=" + rawToken, uri.getRawFragment());
        assertEquals(uri.getRawFragment(), uri.getFragment(), "components without characters that need encoding");
    }

    @Test
    void tc02Tc03LocalFrontendAndBasePathAreRespected() {
        assertTrue(build(builder("http://localhost:3000", "/invitations/accept"), INVITATION, rawToken)
            .startsWith("http://localhost:3000/invitations/accept#invitationId="));
        assertTrue(build(builder("https://SaniGest.Example:8443/app/", "/i/accept"), INVITATION, rawToken)
            .startsWith("https://sanigest.example:8443/app/i/accept#invitationId="));
    }

    @Test
    void tc06Tc07EveryValidTokenAlphabetCharacterIsKeptVerbatim() {
        // Synthetic token with '-' and '_' (URL-safe Base64), 43 characters.
        String token = "AZaz09-_" + "x".repeat(35);
        assertTrue(build(INVITATION, token).endsWith("&token=" + token));
    }

    @Test
    void theTokenIsNotClosedOrAlteredByTheBuilder() {
        try (DecryptedInvitationToken token = SecurityTestAccess.token(rawToken)) {
            try (var link = builder.build(INVITATION, token)) {
                assertFalse(token.closed());
                assertEquals(rawToken, token.withToken(characters -> new StringBuilder().append(characters)
                    .toString()));
                assertTrue(link.revealForRendering().endsWith(rawToken));
            }
        }
    }

    // ---------- 8-10: invalid inputs ----------

    @Test
    void tc08NullOrClosedTokenIsRejected() {
        assertLinkFailure(() -> builder.build(INVITATION, null));
        DecryptedInvitationToken closed = SecurityTestAccess.token(rawToken);
        closed.close();
        assertLinkFailure(() -> builder.build(INVITATION, closed));
    }

    @ParameterizedTest
    @ValueSource(strings = {"short", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", // 44
        "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA+/", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA#x",
        "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA&b", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA%2"})
    void tc09MalformedTokenIsRejectedAndCannotInjectUrlSyntax(String token) {
        try (var decryptedInvitationToken = SecurityTestAccess.token(token)) {
            assertLinkFailure(() -> builder.build(INVITATION, decryptedInvitationToken));
        }
    }

    @Test
    void tc10NullOrNilInvitationIdIsRejected() {
        try (var token = SecurityTestAccess.token(rawToken)) {
            assertLinkFailure(() -> builder.build(null, token));
            assertLinkFailure(() -> builder.build(new UUID(0, 0), token));
        }
        assertEquals(2.0, registry.get("sanigest.notification.link.build.failure").counter().count());
    }

    // ---------- 11-15: configuration of the public URL ----------

    @ParameterizedTest
    @ValueSource(strings = {"app.sanigest.example", "/invitations", "//app.sanigest.example", "sanigest"})
    void tc11RelativeUrlsAreRejected(String base) {
        assertInvalidFrontend(base);
    }

    @ParameterizedTest
    @ValueSource(strings = {"javascript:alert(1)", "data:text/html,hola", "file:///etc/passwd", "ftp://app.sanigest.example",
        "ws://app.sanigest.example", "mailto:a@example.com"})
    void tc12DisallowedSchemesAreRejected(String base) {
        assertInvalidFrontend(base);
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://user:pass@app.sanigest.example", "https://user@app.sanigest.example",
        "https://app.sanigest.example?x=1", "https://app.sanigest.example#frag", "https://app.sanigest.example/a/../b",
        "https://app.sanigest.example/a b", " https://app.sanigest.example", "https://app.sanigest.example/%2e%2e"})
    void tc13CredentialsQueriesFragmentsAndOddPathsAreRejected(String base) {
        assertInvalidFrontend(base);
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://notification-service:8085", "https://gateway-service", "https://host.docker.internal",
        "https://sanigest-gateway.internal", "https://[2001:db8::1]"})
    void tc14InternalOrUnsupportedHostsAreRejected(String base) {
        assertInvalidFrontend(base);
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://app.sanigest.example", "http://10.0.0.5:3000", "http://sanigest.example"})
    void tc15HttpIsOnlyAllowedForLoopback(String base) {
        assertInvalidFrontend(base);
    }

    @Test
    void tc15HttpLoopbackIsAllowedForLocalDevelopment() {
        for (String base : new String[] {"http://localhost:3000", "http://127.0.0.1:3000", "http://[::1]:3000"}) {
            var frontend = new FrontendProperties(base, "/invitations/accept");
            assertTrue(frontend.local(), base);
        }
        assertFalse(new FrontendProperties("https://app.sanigest.example", "/invitations/accept").local());
    }

    @ParameterizedTest
    @ValueSource(strings = {"invitations/accept", "/invitations/../admin", "/invitations?x=1", "/invitations#x",
        "/invitations//accept", "https://evil.example/accept", "/a b", ""})
    void acceptPathMustBeAControlledAbsolutePath(String path) {
        var exception = assertThrows(IllegalArgumentException.class,
            () -> new FrontendProperties("https://app.sanigest.example", path));
        assertTrue(exception.getMessage().startsWith("notification.frontend.invitation-accept-path"));
        assertFalse(exception.getMessage().contains(path.isEmpty() ? "§" : path),
            "the message does not repeat the value");
    }

    @Test
    void tc14TheBuilderApiHasNoWayToReceiveAHost() {
        // The only variable input is (UUID, token). The host comes exclusively from the configuration.
        var publicMethods = Arrays.stream(InvitationLinkBuilder.class.getDeclaredMethods())
            .filter(method -> Modifier.isPublic(method.getModifiers())).toList();
        assertEquals(1, publicMethods.size());
        assertArrayEquals(new Class<?>[] {UUID.class, DecryptedInvitationToken.class}, publicMethods.get(0).getParameterTypes());
    }

    // ---------- 16-18: content and representation ----------

    @Test
    void tc16Tc17OnlyInvitationIdAndTokenTravelInTheLink() {
        String link = build(INVITATION, rawToken);
        String fragment = URI.create(link).getRawFragment();
        assertEquals(2, fragment.split("&").length);
        assertFalse(link.contains(InvitationEventFixtures.sha256Hex(rawToken)), "no tokenHash");
        for (String forbidden : new String[] {"email", "role", "jwt", "hash", "key", "invitedBy", "utm_", "@"}) {
            assertFalse(link.toLowerCase().contains(forbidden.toLowerCase()), forbidden);
        }
    }

    @Test
    void tc18TheLinkNeverAppearsInToStringAndCloseWipesIt() {
        try (var token = SecurityTestAccess.token(rawToken)) {
            var link = builder.build(INVITATION, token);
            assertEquals("SensitiveInvitationLink[REDACTED]", link.toString());
            assertFalse(String.valueOf(link).contains(rawToken));
            assertFalse(("" + link).contains(INVITATION.toString()));
            link.close();
            assertTrue(link.closed());
            assertThrows(IllegalStateException.class, link::revealForRendering);
            link.close(); // idempotent
        }
        assertFalse(java.io.Serializable.class.isAssignableFrom(SensitiveInvitationLink.class));
        assertEquals(0, SensitiveInvitationLink.class.getConstructors().length, "only the builder creates it");
    }

    @Test
    void failuresCarryNoSensitiveData() {
        try (var token = SecurityTestAccess.token(rawToken.substring(1) + "+")) {
            var exception = assertThrows(NotificationRenderingException.class, () -> builder.build(INVITATION, token));
            assertFalse(exception.getMessage().contains(rawToken.substring(1)));
            assertFalse(exception.getMessage().contains(INVITATION.toString()));
            assertNull(exception.getCause());
        }
    }

    // ---------- helpers ----------

    private InvitationLinkBuilder builder(String base, String path) {
        return new InvitationLinkBuilder(new FrontendProperties(base, path), new RenderingMetrics(registry));
    }

    private String build(UUID invitationId, String token) {
        return build(builder, invitationId, token);
    }

    private static String build(InvitationLinkBuilder invitationLinkBuilder, UUID invitationId, String token) {
        try (var decryptedInvitationToken = SecurityTestAccess.token(token); var link = invitationLinkBuilder.build(invitationId, decryptedInvitationToken)) {
            return link.revealForRendering();
        }
    }

    private static void assertLinkFailure(org.junit.jupiter.api.function.Executable call) {
        var exception = assertThrows(NotificationRenderingException.class, call);
        assertEquals(RenderingFailure.INVALID_INVITATION_LINK, exception.failure());
        assertFalse(exception.retryable());
    }

    private static void assertInvalidFrontend(String base) {
        var exception = assertThrows(IllegalArgumentException.class,
            () -> new FrontendProperties(base, "/invitations/accept"), base);
        assertTrue(exception.getMessage().startsWith("notification.frontend.base-url"), exception.getMessage());
        assertFalse(exception.getMessage().contains(base.strip()), "the message does not repeat the value");
    }
}
