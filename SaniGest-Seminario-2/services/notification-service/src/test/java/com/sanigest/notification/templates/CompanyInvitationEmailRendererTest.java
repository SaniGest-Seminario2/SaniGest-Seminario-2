package com.sanigest.notification.templates;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.sanigest.notification.config.FrontendProperties;
import com.sanigest.notification.config.InvitationDecryptionProperties;
import com.sanigest.notification.config.NotificationTemplateProperties;
import com.sanigest.notification.entity.Notification;
import com.sanigest.notification.enums.NotificationStatus;
import com.sanigest.notification.dtos.NotificationDeliveryData;
import com.sanigest.notification.exceptions.NotificationRenderingException;
import com.sanigest.notification.dtos.RenderedEmail;
import com.sanigest.notification.enums.RenderingFailure;
import com.sanigest.notification.repository.NotificationPayloadRepository;
import com.sanigest.notification.repository.NotificationRepository;
import com.sanigest.notification.enums.DecryptionFailure;
import com.sanigest.notification.support.ConsumedInvitations;
import com.sanigest.notification.support.ConsumedInvitations.Consumed;
import com.sanigest.notification.support.InvitationEventFixtures;
import com.sanigest.notification.support.InvitationEventFixtures.Fixture;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;
import com.sanigest.notification.dtos.TemplateIdentifier;
import com.sanigest.notification.metrics.RenderingMetrics;
import com.sanigest.notification.security.ConfiguredDecryptionKeyProvider;
import com.sanigest.notification.security.DecryptedInvitationToken;
import com.sanigest.notification.security.NotificationSecretResolver;
import com.sanigest.notification.security.SecurityTestAccess;

/**
 * §34. Full flow without a database: the event goes through the real consumer (validator + handler), the token is
 * decrypted with the shared encryption and a TEST ONLY key, and the real templates are rendered. Time with
 * {@code Clock.fixed}.
 */
class CompanyInvitationEmailRendererTest {

    static final Instant NOW = Instant.parse("2026-12-14T15:00:00Z");
    static final Instant EXPIRES = Instant.parse("2026-12-16T14:30:00Z");
    static final String EMAIL = "Ana.Perez+Ventas@Example.com";
    static final String EXPECTED_EXPIRATION = "16 de diciembre de 2026 a las 10:30 a. m. (hora del Atlántico, GMT-4)";

    SimpleMeterRegistry registry;
    Fixture fixture;
    Consumed consumed;
    NotificationRepository notifications;
    NotificationPayloadRepository payloads;
    NotificationSecretResolver resolver;
    InvitationLinkBuilder links;
    NotificationTemplateEngine templates;
    NotificationTemplateCatalog catalog;
    List<DecryptedInvitationToken> issuedTokens;
    List<SensitiveInvitationLink> issuedLinks;
    ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        fixture = InvitationEventFixtures.valid(UUID.randomUUID(), UUID.randomUUID(), 42L, EMAIL, "ACCOUNTANT",
            NOW.minusSeconds(60), EXPIRES, InvitationEventFixtures.TEST_KEY_ID, InvitationEventFixtures.TEST_KEY);
        consumed = ConsumedInvitations.consume(withCompanyName(fixture.json(), "Comercial del Caribe SRL"), NOW);
        stack(consumed, InvitationEventFixtures.TEST_KEY_ID, InvitationEventFixtures.TEST_KEY_BASE64);
        logs = new ListAppender<>();
        logs.start();
        for (var c : List.of(CompanyInvitationEmailRenderer.class, NotificationSecretResolver.class, NotificationTemplateEngine.class)) {
            var logger = (Logger) LoggerFactory.getLogger(c);
            logger.setLevel(Level.DEBUG);
            logger.addAppender(logs);
        }
    }

    @AfterEach
    void tearDown() {
        for (var c : List.of(CompanyInvitationEmailRenderer.class, NotificationSecretResolver.class, NotificationTemplateEngine.class)) {
            var logger = (Logger) LoggerFactory.getLogger(c);
            logger.detachAppender(logs);
            logger.setLevel(null);
        }
    }

    // ---------- 1-13: correct rendering ----------

    @Test
    void tc01To09RendersSubjectRecipientCompanyRoleExpirationHtmlAndText() {
        RenderedEmail email = renderer(NOW).render(data(), null);

        assertEquals(consumed.notification().getId(), email.notificationId());
        assertEquals("Has sido invitado a Comercial del Caribe SRL en SaniGest", email.subject());
        assertEquals("ana.perez+ventas@example.com", email.recipient(), "canonical Notification.recipient");
        String html = email.htmlBody();
        String text = email.textBody();
        assertTrue(html.contains("Comercial del Caribe SRL") && text.contains("Comercial del Caribe SRL"));
        assertTrue(html.contains(">Contador</span>") && text.contains("Rol asignado: Contador"));
        assertFalse(html.contains("ACCOUNTANT") || text.contains("ACCOUNTANT"), "no internal enum names");
        assertTrue(html.contains(EXPECTED_EXPIRATION) && text.contains(EXPECTED_EXPIRATION));
        assertTrue(html.contains("ana.perez+ventas@example.com") && text.contains("ana.perez+ventas@example.com"));

        String expectedLink = "http://localhost:3000/invitations/accept#invitationId=" + fixture.invitationId()
            + "&token=" + fixture.rawToken();
        assertTrue(text.contains("\n" + expectedLink + "\n"));
        assertTrue(html.contains("href=\"" + expectedLink.replace("&", "&amp;") + "\""));
        assertEquals(2, html.split("href=\"", -1).length - 1);
    }

    @Test
    void tc10Tc11TheOriginalTokenIsUsedUnmodified() {
        RenderedEmail email = renderer(NOW).render(data(), null);
        String fragment = URI.create(extractLink(email.textBody())).getRawFragment();
        String token = fragment.substring(fragment.indexOf("&token=") + "&token=".length());
        assertEquals(fixture.rawToken(), token);
        assertEquals(InvitationEventFixtures.sha256Hex(fixture.rawToken()), InvitationEventFixtures.sha256Hex(token),
            "matches the tokenHash stored by Company Service");
    }

    @Test
    void tc12Tc13UsesTheStoredTemplateVersionAndConfiguredLocale() {
        RenderedEmail email = renderer(NOW).render(data(), null);
        assertEquals(new TemplateIdentifier("company-invitation", 1, TemplateTestSupport.ES_DO), email.template());

        // Locale without its own templates: documented fallback to es, same version.
        var fr = renderer(NOW, new NotificationTemplateProperties("fr-FR", "America/Santo_Domingo", false), links, templates);
        RenderedEmail fallback = fr.render(data(), null);
        assertEquals(new TemplateIdentifier("company-invitation", 1, java.util.Locale.forLanguageTag("es")), fallback.template());
        assertTrue(fallback.textBody().contains(EXPECTED_EXPIRATION));
    }

    @Test
    void theInvitationIsWrittenInTheLanguageOfTheEvent() {
        consumed = ConsumedInvitations.consume(InvitationEventFixtures.mutate(
            withCompanyName(fixture.json(), "Comercial del Caribe SRL"),
            root -> InvitationEventFixtures.data(root).put("language", "en-US")), NOW);
        stack(consumed, InvitationEventFixtures.TEST_KEY_ID, InvitationEventFixtures.TEST_KEY_BASE64);

        RenderedEmail email = renderer(NOW).render(data(), null);

        assertEquals("You’ve been invited to Comercial del Caribe SRL on SaniGest", email.subject());
        String expiration = "December 16, 2026 at 10:30 AM (Atlantic Time, GMT-4)";
        assertTrue(email.textBody().contains(expiration), email.textBody());
        assertTrue(email.htmlBody().contains(expiration));
        assertTrue(email.textBody().contains("Assigned role: Accountant"));
        assertTrue(email.htmlBody().contains("<html lang=\"en\">"));
        assertTrue(email.textBody().contains(fixture.rawToken()), "the language is not part of the token's AAD");
        String visible = email.subject() + email.textBody() + email.htmlBody();
        for (String spanish : List.of("invitación", "empresa", "correo", "Hola", "enlace")) {
            assertFalse(visible.contains(spanish), spanish);
        }
    }

    @Test
    void theExpirationIsTheOriginalOneEvenIfDeliveryIsLate() {
        // One hour before expiring: the date shown is still expiresAt (not "48 hours from now").
        RenderedEmail email = renderer(EXPIRES.minusSeconds(3600)).render(data(), null);
        assertTrue(email.textBody().contains(EXPECTED_EXPIRATION));
        assertEquals(EXPIRES, consumed.notification().getExpiresAt());
    }

    // ---------- 14-20: eligibility (without decrypting) ----------

    @Test
    void tc14Tc15ExpiredNotificationsAreNeverDecryptedOrRendered() {
        var spy = spyResolver();
        assertFailure(RenderingFailure.NOTIFICATION_EXPIRED, () -> renderer(EXPIRES, spy).render(data(), null));
        assertFailure(RenderingFailure.NOTIFICATION_EXPIRED, () -> renderer(EXPIRES.plusSeconds(1), spy).render(data(), null));
        verifyNoInteractions(spy);
        assertTrue(renderer(EXPIRES.minusNanos(1000), spy).render(data(), null).textBody().contains(fixture.rawToken()),
            "one microsecond earlier it is still valid");
        assertEquals(NotificationStatus.PENDING, consumed.notification().getStatus(), "the renderer does not mark it EXPIRED");
    }

    @Test
    void tc16Tc17CancelledSentAndOtherTerminalStatesAreNotEligible() {
        var spy = spyResolver();
        for (NotificationStatus status : new NotificationStatus[] {NotificationStatus.CANCELLED, NotificationStatus.SENT,
            NotificationStatus.FAILED, NotificationStatus.EXPIRED}) {
            var d = data(n -> ReflectionTestUtils.setField(n, "status", status));
            assertFailure(RenderingFailure.NOTIFICATION_NOT_ELIGIBLE, () -> renderer(NOW, spy).render(d, null));
        }
        // PROCESSING requires the lease's claimId.
        UUID claim = UUID.randomUUID();
        var processing = data(n -> {
            ReflectionTestUtils.setField(n, "status", NotificationStatus.PROCESSING);
            ReflectionTestUtils.setField(n, "claimId", claim);
        });
        assertFailure(RenderingFailure.NOTIFICATION_NOT_ELIGIBLE, () -> renderer(NOW, spy).render(processing, null));
        assertFailure(RenderingFailure.NOTIFICATION_NOT_ELIGIBLE, () -> renderer(NOW, spy).render(processing, UUID.randomUUID()));
        assertFailure(RenderingFailure.NOTIFICATION_NOT_ELIGIBLE, () -> renderer(NOW, spy).render(data(), UUID.randomUUID()));
        verifyNoInteractions(spy);
    }

    @Test
    void tc18NotificationWithoutPayloadFailsBeforeDecrypting() {
        var spy = spyResolver();
        var d = NotificationDeliveryData.of(consumed.notification(), null);
        assertFailure(RenderingFailure.INVALID_TEMPLATE_DATA, () -> renderer(NOW, spy).render(d, null));
        verifyNoInteractions(spy);
    }

    @Test
    void tc19Tc20IncompatibleTypeOrChannel() {
        var spy = spyResolver();
        var base = data();
        var noType = copy(base, null, base.channel(), base.templateKey(), base.templateVersion(), base.templateData());
        var noChannel = copy(base, base.type(), null, base.templateKey(), base.templateVersion(), base.templateData());
        assertFailure(RenderingFailure.UNSUPPORTED_NOTIFICATION_TYPE, () -> renderer(NOW, spy).render(noType, null));
        assertFailure(RenderingFailure.UNSUPPORTED_NOTIFICATION_CHANNEL, () -> renderer(NOW, spy).render(noChannel, null));
        // Registry by type/channel: without a renderer → unsupported type or channel; duplicates prevent startup.
        var registry = new NotificationRendererRegistry(List.of(renderer(NOW, spy)));
        assertFailure(RenderingFailure.UNSUPPORTED_NOTIFICATION_TYPE, () -> registry.render(noType, null));
        assertFailure(RenderingFailure.UNSUPPORTED_NOTIFICATION_CHANNEL, () -> registry.render(noChannel, null));
        assertThrows(IllegalStateException.class,
            () -> new NotificationRendererRegistry(List.of(renderer(NOW, spy), renderer(NOW, spy))));
        verifyNoInteractions(spy);
    }

    @Test
    void templateKeyAndVersionMustMatchTheCatalog() {
        var spy = spyResolver();
        var base = data();
        var v2 = copy(base, base.type(), base.channel(), base.templateKey(), 2, base.templateData());
        var otherKey = copy(base, base.type(), base.channel(), "invoice-created", 1, base.templateData());
        var traversal = copy(base, base.type(), base.channel(), "../company-invitation", 1, base.templateData());
        assertFailure(RenderingFailure.TEMPLATE_VERSION_NOT_SUPPORTED, () -> renderer(NOW, spy).render(v2, null));
        assertFailure(RenderingFailure.INVALID_TEMPLATE_IDENTIFIER, () -> renderer(NOW, spy).render(otherKey, null));
        assertFailure(RenderingFailure.INVALID_TEMPLATE_IDENTIFIER, () -> renderer(NOW, spy).render(traversal, null));
        verifyNoInteractions(spy);
    }

    @Test
    void inconsistentSnapshotIsRejectedBeforeDecrypting() {
        var spy = spyResolver();
        var base = data();
        String json = base.templateData();
        for (String tampered : new String[] {
            json.replace(fixture.invitationId().toString(), UUID.randomUUID().toString()),
            json.replace("\"companyId\":42", "\"companyId\":43"),
            json.replace(EMAIL, "otra@example.com"),
            json.replace(EXPIRES.toString(), EXPIRES.plusSeconds(1).toString()),
            json.replace("Comercial del Caribe SRL", ""),
            json.replace("Comercial del Caribe SRL", "Empresa\\r\\nBcc: x@example.com"),
            json.replace("Comercial del Caribe SRL", "A".repeat(151)),
            "{\"invitationId\":1}", "no-json", "[]",
            json.substring(0, json.length() - 1) + ",\"role\":\"ADMIN\"}"}) { // duplicate key
            var d = copy(base, base.type(), base.channel(), base.templateKey(), base.templateVersion(), tampered);
            assertFailure(RenderingFailure.INVALID_TEMPLATE_DATA, () -> renderer(NOW, spy).render(d, null));
        }
        verifyNoInteractions(spy);
    }

    // ---------- 21-24: decryption, link and template failures ----------

    @Test
    void tc21DecryptionFailuresAreClassified() {
        // Key not provisioned: retryable.
        stack(consumed, "other-key", InvitationEventFixtures.base64(InvitationEventFixtures.testKey(100)));
        var e = assertFailure(RenderingFailure.INVITATION_DECRYPTION_FAILED, () -> renderer(NOW).render(data(), null));
        assertEquals(DecryptionFailure.DECRYPTION_KEY_NOT_FOUND, e.decryptionFailure());
        assertTrue(e.retryable());

        // Same keyId with another key: the GCM tag does not verify; not retryable.
        stack(consumed, InvitationEventFixtures.TEST_KEY_ID, InvitationEventFixtures.base64(InvitationEventFixtures.testKey(7)));
        e = assertFailure(RenderingFailure.INVITATION_DECRYPTION_FAILED, () -> renderer(NOW).render(data(), null));
        assertEquals(DecryptionFailure.INVALID_AUTHENTICATION_TAG, e.decryptionFailure());
        assertFalse(e.retryable());
        assertEquals(2.0, registry.get("sanigest.notification.template.render.failure")
            .tag("errorCategory", "INVITATION_DECRYPTION_FAILED").counter().count());
    }

    @Test
    void tc22LinkFailureClosesTheTokenAndRendersNothing() {
        var failingLinks = mock(InvitationLinkBuilder.class);
        var seen = new AtomicReference<DecryptedInvitationToken>();
        when(failingLinks.build(any(), any())).thenAnswer(inv -> {
            seen.set(inv.getArgument(1));
            throw new NotificationRenderingException(RenderingFailure.INVALID_INVITATION_LINK);
        });
        var spyTemplates = spy(templates);
        assertFailure(RenderingFailure.INVALID_INVITATION_LINK,
            () -> renderer(NOW, TemplateTestSupport.properties(), failingLinks, spyTemplates).render(data(), null));
        assertTrue(seen.get().closed(), "the token is closed even if the link fails");
        verifyNoInteractions(spyTemplates);
    }

    @Test
    void tc23Tc24HtmlOrTextRenderingFailuresProduceNoEmailAndCloseTheLink() {
        var htmlFails = spy(templates);
        doThrow(new NotificationRenderingException(RenderingFailure.TEMPLATE_RENDERING_FAILED))
            .when(htmlFails).renderHtml(any(), any());
        assertFailure(RenderingFailure.TEMPLATE_RENDERING_FAILED,
            () -> renderer(NOW, TemplateTestSupport.properties(), trackingLinks(), htmlFails).render(data(), null));

        var textFails = spy(templates);
        doThrow(new NotificationRenderingException(RenderingFailure.TEMPLATE_NOT_FOUND))
            .when(textFails).renderText(any(), any());
        assertFailure(RenderingFailure.TEMPLATE_NOT_FOUND,
            () -> renderer(NOW, TemplateTestSupport.properties(), trackingLinks(), textFails).render(data(), null));

        assertEquals(2, issuedLinks.size());
        assertTrue(issuedLinks.stream().allMatch(SensitiveInvitationLink::closed));
        assertEquals(NotificationStatus.PENDING, consumed.notification().getStatus());
    }

    @Test
    void tc25NonInvitableRolesAreRejected() {
        var spy = spyResolver();
        var base = data();
        for (String role : new String[] {"OWNER", "SUPERADMIN", "accountant", ""}) {
            var d = copy(base, base.type(), base.channel(), base.templateKey(), base.templateVersion(),
                base.templateData().replace("\"ACCOUNTANT\"", "\"" + role + "\""));
            assertFailure(RenderingFailure.INVALID_TEMPLATE_DATA, () -> renderer(NOW, spy).render(d, null));
        }
        verifyNoInteractions(spy);
    }

    @Test
    void everyInvitableRoleHasASpanishDisplayName() {
        assertDoesNotThrow(CompanyInvitationLocalization::requireComplete);
        var expected = java.util.Map.of("ADMIN", "Administrador", "BILLER", "Facturador", "CASHIER", "Cajero",
            "SELLER", "Vendedor de mostrador",
            "PURCHASING_MANAGER", "Encargado de compras", "ACCOUNTANT", "Contador", "VIEWER", "Usuario de solo lectura");
        expected.forEach((role, name) -> assertEquals(name, CompanyInvitationLocalization.roleDisplayName(role, "es").orElseThrow()));
        assertTrue(CompanyInvitationLocalization.roleDisplayName("OWNER", "es").isEmpty());
    }

    // ---------- 26-30: absence of effects and release of resources ----------

    @Test
    void tc26To29RenderingHasNoSideEffects() {
        var n = consumed.notification();
        renderer(NOW).render(data(), null);
        verify(notifications).findById(n.getId());
        verify(payloads).findById(n.getId());
        verifyNoMoreInteractions(notifications, payloads); // nothing is stored: neither status, nor attempts, nor the email
        assertEquals(NotificationStatus.PENDING, n.getStatus());
        assertEquals(0, n.getAttempts());
        assertNull(n.getSentAt());
        assertTrue(consumed.payload().hasProtectedData(), "the encrypted material is not touched");
        // Without dependencies on SMTP, Kafka, Company/User Service or memberships in the renderer.
        for (var field : CompanyInvitationEmailRenderer.class.getDeclaredFields()) {
            String type = field.getType().getName();
            assertFalse(type.contains("mail") || type.contains("kafka") || type.contains("grpc")
                || type.contains("Membership") || type.contains("Repository"), type);
        }
    }

    @Test
    void tc30TokenAndLinkBuffersAreReleased() {
        var tokenTracking = spyResolver();
        renderer(NOW, tokenTracking, trackingLinks()).render(data(), null);
        assertEquals(1, issuedTokens.size());
        assertTrue(issuedTokens.get(0).closed(), "token closed after building the link");
        assertEquals(1, issuedLinks.size());
        assertTrue(issuedLinks.get(0).closed(), "link closed after rendering");
    }

    @Test
    void logsMetricsAndExceptionsNeverContainSensitiveData() {
        RenderedEmail email = renderer(NOW).render(data(), null);
        assertFailure(RenderingFailure.NOTIFICATION_EXPIRED, () -> renderer(EXPIRES).render(data(), null));
        String link = extractLink(email.textBody());
        assertFalse(logs.list.isEmpty());
        for (ILoggingEvent event : logs.list) {
            String line = event.getFormattedMessage();
            for (String secret : new String[] {fixture.rawToken(), link, "ana.perez", "Comercial del Caribe", "<html", "Hola,"}) {
                assertFalse(line.contains(secret), "log with sensitive data: " + secret);
            }
            assertNull(event.getThrowableProxy(), "no traces with content");
        }
        assertFalse(email.toString().contains(fixture.rawToken()));
        registry.getMeters().forEach(m -> m.getId().getTags().forEach(tag -> {
            assertFalse(tag.getValue().contains(fixture.rawToken()) || tag.getValue().contains("@")
                || tag.getValue().contains(consumed.notification().getId().toString()));
        }));
        assertEquals(1.0, registry.get("sanigest.notification.template.render.success")
            .tags("notificationType", "COMPANY_INVITATION", "templateKey", "company-invitation", "templateVersion", "1")
            .counter().count());
    }

    @Test
    void specialCharactersInCompanyNameAreRenderedSafely() {
        String name = "Ñandú & \"Hermanos\" <Distribuciones> 'Caribe' — 東京";
        consumed = ConsumedInvitations.consume(withCompanyName(fixture.json(), name), NOW);
        stack(consumed, InvitationEventFixtures.TEST_KEY_ID, InvitationEventFixtures.TEST_KEY_BASE64);
        RenderedEmail email = renderer(NOW).render(data(), null);
        assertEquals("Has sido invitado a " + name + " en SaniGest", email.subject(), "the subject is text, not HTML");
        assertTrue(email.htmlBody().contains("Ñandú &amp; &quot;Hermanos&quot; &lt;Distribuciones&gt; &#39;Caribe&#39; — 東京"));
        assertFalse(email.htmlBody().contains("<Distribuciones>"));
        assertTrue(email.textBody().contains(name));
    }

    // ---------- helpers ----------

    private void stack(Consumed c, String keyId, String keyBase64) {
        var repos = ConsumedInvitations.repositories(c.notification(), c.payload());
        notifications = repos.notifications();
        payloads = repos.payloads();
        var keys = ConfiguredDecryptionKeyProvider.from(new InvitationDecryptionProperties(true, keyId, keyBase64, ""));
        resolver = SecurityTestAccess.resolver(notifications, payloads, ConsumedInvitations.decryption(keys, registry),
            Clock.fixed(NOW, ZoneOffset.UTC));
        links = new InvitationLinkBuilder(new FrontendProperties("http://localhost:3000", "/invitations/accept"),
            new RenderingMetrics(registry));
        catalog = new NotificationTemplateCatalog();
        templates = TemplateTestSupport.engine(catalog, registry);
        issuedTokens = new ArrayList<>();
        issuedLinks = new ArrayList<>();
    }

    private CompanyInvitationEmailRenderer renderer(Instant now) {
        return renderer(now, resolver);
    }

    private CompanyInvitationEmailRenderer renderer(Instant now, NotificationSecretResolver secrets) {
        return renderer(now, secrets, links);
    }

    private CompanyInvitationEmailRenderer renderer(Instant now, NotificationSecretResolver secrets, InvitationLinkBuilder l) {
        return new CompanyInvitationEmailRenderer(secrets, l, templates, catalog, TemplateTestSupport.properties(),
            new RenderingMetrics(registry), Clock.fixed(now, ZoneOffset.UTC));
    }

    private CompanyInvitationEmailRenderer renderer(Instant now, NotificationTemplateProperties props, InvitationLinkBuilder l,
                                                    NotificationTemplateEngine engine) {
        return new CompanyInvitationEmailRenderer(resolver, l, engine, catalog, props, new RenderingMetrics(registry),
            Clock.fixed(now, ZoneOffset.UTC));
    }

    /** Real resolver wrapped to record the tokens it hands over (and to check that it is not called). */
    private NotificationSecretResolver spyResolver() {
        var spy = spy(resolver);
        doAnswer(inv -> {
            var token = (DecryptedInvitationToken) inv.callRealMethod();
            issuedTokens.add(token);
            return token;
        }).when(spy).resolveInvitationToken(any(), any());
        return spy;
    }

    private InvitationLinkBuilder trackingLinks() {
        var spy = spy(links);
        doAnswer(inv -> {
            var link = (SensitiveInvitationLink) inv.callRealMethod();
            issuedLinks.add(link);
            return link;
        }).when(spy).build(any(), any());
        return spy;
    }

    private NotificationDeliveryData data() {
        return NotificationDeliveryData.of(consumed.notification(), consumed.payload());
    }

    private NotificationDeliveryData data(Consumer<Notification> change) {
        change.accept(consumed.notification());
        return data();
    }

    private static NotificationDeliveryData copy(NotificationDeliveryData d,
                                                 com.sanigest.notification.enums.NotificationType type,
                                                 com.sanigest.notification.enums.NotificationChannel channel,
                                                 String key, Integer version, String templateData) {
        return new NotificationDeliveryData(d.notificationId(), d.sourceEventId(), d.sourceService(), d.companyId(),
            d.referenceId(), type, channel, d.recipient(), key, version, d.status(), d.claimId(), d.expiresAt(), templateData);
    }

    private static String withCompanyName(String json, String companyName) {
        return InvitationEventFixtures.mutate(json, root -> InvitationEventFixtures.data(root).put("companyName", companyName));
    }

    static String extractLink(String text) {
        return text.lines().filter(l -> l.startsWith("http")).findFirst().orElseThrow();
    }

    private static NotificationRenderingException assertFailure(RenderingFailure expected,
                                                                 org.junit.jupiter.api.function.Executable call) {
        var e = assertThrows(NotificationRenderingException.class, call);
        assertEquals(expected, e.failure());
        assertNull(e.getCause());
        return e;
    }
}
