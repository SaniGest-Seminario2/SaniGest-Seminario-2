package com.sanigest.notification.templates;

import static com.sanigest.notification.templates.TemplateTestSupport.COMPANY_INVITATION_V1;
import static com.sanigest.notification.templates.TemplateTestSupport.DEMO_LINK;
import static com.sanigest.notification.templates.TemplateTestSupport.ES_DO;
import static com.sanigest.notification.templates.TemplateTestSupport.variables;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.notification.enums.NotificationType;
import com.sanigest.notification.exceptions.NotificationRenderingException;
import com.sanigest.notification.enums.RenderingFailure;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.sanigest.notification.dtos.TemplateIdentifier;

/** §32. Real templates from the classpath; without external services or waits. */
class NotificationTemplateEngineTest {

    SimpleMeterRegistry registry;
    NotificationTemplateCatalog catalog;
    NotificationTemplateEngine engine;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        catalog = new NotificationTemplateCatalog();
        engine = TemplateTestSupport.engine(catalog, registry);
    }

    // ---------- 1-2: HTML and text ----------

    @Test
    void tc01RendersTheHtmlTemplate() {
        String html = engine.renderHtml(COMPANY_INVITATION_V1, variables("Comercial del Caribe SRL"));
        assertTrue(html.startsWith("<!DOCTYPE html>"));
        assertTrue(html.contains("Has sido invitado a una empresa en SaniGest"));
        assertTrue(html.contains("<strong style=\"color:#14254D;\">Comercial del Caribe SRL</strong>"));
        assertTrue(html.contains(">Contador</span>"));
        assertTrue(html.contains(">Aceptar invitación</a>"));
        assertTrue(html.contains("href=\"" + DEMO_LINK.replace("&", "&amp;") + "\""));
        assertTrue(html.contains("demo@example.com"));
        assertFalse(java.util.regex.Pattern.compile("\\sth:[a-z]+=|xmlns:th").matcher(html).find(),
            "sin atributos de Thymeleaf en la salida");
        assertFalse(html.contains("company-invitation v1"), "los comentarios internos no llegan al correo");
        assertFalse(html.contains("/invitations/accept\""), "el enlace de ejemplo de la plantilla se sustituye");
        assertFalse(html.contains("<script") || html.contains("<img") || html.contains("<form") || html.contains("<iframe"),
            "sin scripts, imágenes, formularios ni iframes");
    }

    @Test
    void tc02RendersTheTextTemplateWithoutHtml() {
        String text = engine.renderText(COMPANY_INVITATION_V1, variables("Comercial del Caribe SRL"));
        assertTrue(text.startsWith("SaniGest\n"), "sin comentario de cabecera");
        assertTrue(text.contains("Comercial del Caribe SRL en SaniGest."));
        assertTrue(text.contains("Rol asignado: Contador"));
        assertTrue(text.contains("\n" + DEMO_LINK + "\n"), "enlace literal, en su propia línea");
        assertTrue(text.contains("16 de diciembre de 2026"));
        assertFalse(text.contains("<"), "sin etiquetas");
        assertFalse(text.contains("&amp;"), "sin escapado HTML en texto plano");
    }

    // ---------- 3-5: version and language ----------

    @Test
    void tc03Tc04SelectsVersionAndLanguageFromTheCatalog() {
        var resolved = catalog.resolve(COMPANY_INVITATION_V1);
        assertEquals("company-invitation/v1/es/email.html", resolved.htmlResource());
        assertEquals("company-invitation/v1/es/email.txt", resolved.textResource());
        assertEquals(NotificationTemplateCatalog.COMPANY_INVITATION_VARIABLES, resolved.variables());
    }

    @Test
    void tc05LanguageFallbackIsDocumentedAndVersionIsNeverSubstituted() {
        var esDo = catalog.identify(NotificationType.COMPANY_INVITATION, "company-invitation", 1, ES_DO);
        assertEquals(ES_DO, esDo.locale(), "es-DO → plantillas es, fechas es-DO");
        assertEquals("es", esDo.language());
        var french = catalog.identify(NotificationType.COMPANY_INVITATION, "company-invitation", 1, Locale.FRANCE);
        assertEquals(Locale.forLanguageTag("es"), french.locale(), "fr-FR sin plantilla fr → idioma predeterminado es");
        assertEquals(1, french.version());
        assertEquals(Locale.US, catalog.identify(NotificationType.COMPANY_INVITATION, "company-invitation", 1, Locale.US).locale());
        assertEquals(Locale.US, catalog.identify(NotificationType.SUBSCRIPTION_NOTICE, "subscription-notice", 1, Locale.US).locale());
        // What a company's customer receives always goes out in Spanish.
        assertEquals("es", catalog.identify(NotificationType.INVOICE_ISSUED, "invoice-issued", 1, Locale.US).language());
        assertEquals("es", catalog.identify(NotificationType.COLLECTION_REMINDER, "collection-reminder", 1, Locale.US).language());
    }

    // ---------- 6-8: nonexistent template, version or key ----------

    @Test
    void tc06MissingTemplateResourceFailsAndNeverYieldsAnEmptyEmail() {
        var catalogV2 = TemplateTestSupport.catalogWith(Set.of(1, 2), Set.of("es"));
        var e2 = TemplateTestSupport.engine(catalogV2, registry);
        var v2 = new TemplateIdentifier("company-invitation", 2, ES_DO);
        assertFailure(RenderingFailure.TEMPLATE_NOT_FOUND, () -> e2.renderHtml(v2, variables("X")));
        assertFailure(RenderingFailure.TEMPLATE_NOT_FOUND, () -> e2.renderText(v2, variables("X")));
        assertEquals(2.0, registry.get("sanigest.notification.template.not_found").tag("templateKey", "company-invitation")
            .counter().count());
        // Startup detects the missing resource.
        var startup = assertThrows(IllegalStateException.class, () -> catalogV2.verifyResources(getClass().getClassLoader()));
        assertTrue(startup.getMessage().contains("company-invitation/v2/es/email."));
        assertDoesNotThrow(() -> catalog.verifyResources(getClass().getClassLoader()));
    }

    @Test
    void tc07UnsupportedVersionIsReported() {
        assertFailure(RenderingFailure.TEMPLATE_VERSION_NOT_SUPPORTED,
            () -> catalog.identify(NotificationType.COMPANY_INVITATION, "company-invitation", 2, ES_DO));
        assertFailure(RenderingFailure.TEMPLATE_VERSION_NOT_SUPPORTED,
            () -> engine.renderHtml(new TemplateIdentifier("company-invitation", 2, ES_DO), variables("X")));
    }

    @Test
    void tc08UnknownKeyOrKeyOfAnotherTypeIsRejected() {
        assertFailure(RenderingFailure.INVALID_TEMPLATE_IDENTIFIER,
            () -> engine.renderHtml(new TemplateIdentifier("invoice-created", 1, ES_DO), variables("X")));
        assertFailure(RenderingFailure.INVALID_TEMPLATE_IDENTIFIER,
            () -> catalog.identify(NotificationType.COMPANY_INVITATION, "invoice-created", 1, ES_DO));
        assertFailure(RenderingFailure.INVALID_TEMPLATE_IDENTIFIER,
            () -> catalog.identify(NotificationType.COMPANY_INVITATION, null, 1, ES_DO));
        assertFailure(RenderingFailure.INVALID_TEMPLATE_IDENTIFIER,
            () -> catalog.identify(NotificationType.COMPANY_INVITATION, "company-invitation", 0, ES_DO));
        assertFailure(RenderingFailure.UNSUPPORTED_NOTIFICATION_TYPE,
            () -> catalog.identify(null, "company-invitation", 1, ES_DO));
    }

    // ---------- 9: variables ----------

    @Test
    void tc09VariablesMustBeExactlyTheDeclaredStrings() {
        Map<String, Object> missing = variables("X");
        missing.remove("invitationLink");
        assertFailure(RenderingFailure.INVALID_TEMPLATE_DATA, () -> engine.renderHtml(COMPANY_INVITATION_V1, missing));

        Map<String, Object> extra = variables("X");
        extra.put("tokenHash", "abc");
        assertFailure(RenderingFailure.INVALID_TEMPLATE_DATA, () -> engine.renderText(COMPANY_INVITATION_V1, extra));

        Map<String, Object> object = variables("X");
        object.put("companyName", new Object());
        assertFailure(RenderingFailure.INVALID_TEMPLATE_DATA, () -> engine.renderHtml(COMPANY_INVITATION_V1, object));

        Map<String, Object> blank = variables(" ");
        assertFailure(RenderingFailure.INVALID_TEMPLATE_DATA, () -> engine.renderHtml(COMPANY_INVITATION_V1, blank));

        Map<String, Object> controls = variables("Empresa\r\nBcc: x@example.com");
        assertFailure(RenderingFailure.INVALID_TEMPLATE_DATA, () -> engine.renderText(COMPANY_INVITATION_V1, controls));

        assertFailure(RenderingFailure.INVALID_TEMPLATE_DATA, () -> engine.renderHtml(COMPANY_INVITATION_V1, null));
    }

    // ---------- 10-12: Unicode, accents and escaping ----------

    @Test
    void tc10Tc11UnicodeAndAccentsArePreserved() {
        String name = "Panadería Ñandú & Cía. — 東京 😀";
        String html = engine.renderHtml(COMPANY_INVITATION_V1, variables(name));
        String text = engine.renderText(COMPANY_INVITATION_V1, variables(name));
        assertTrue(html.contains("Panadería Ñandú &amp; Cía. — 東京 😀"));
        assertTrue(text.contains(name), "texto plano literal");
        assertTrue(html.contains("Invitación") && html.contains("dirección"), "UTF-8 de la propia plantilla");
    }

    @Test
    void tc12HtmlSpecialCharactersAreEscaped() {
        String html = engine.renderHtml(COMPANY_INVITATION_V1, variables("<b>A</b> & \"B\" 'C'"));
        assertTrue(html.contains("&lt;b&gt;A&lt;/b&gt; &amp; &quot;B&quot; &#39;C&#39;"));
        assertFalse(html.contains("<b>A</b>"));
    }

    // ---------- 13-15: arbitrary paths, traversal and URLs ----------

    @ParameterizedTest
    @ValueSource(strings = {"../company-invitation", "../../application", "company-invitation/../../x", "/etc/passwd",
        "file:company-invitation", "http://evil.example/t", "classpath:templates", "company_invitation", "Company-Invitation",
        "company-invitation.html", "..", "company invitation", "C:\\templates"})
    void tc13Tc14Tc15ArbitraryPathsTraversalAndUrlsCannotBeTemplateKeys(String key) {
        assertThrows(IllegalArgumentException.class, () -> new TemplateIdentifier(key, 1, ES_DO));
        assertFailure(RenderingFailure.INVALID_TEMPLATE_IDENTIFIER,
            () -> catalog.identify(NotificationType.COMPANY_INVITATION, key, 1, ES_DO));
    }

    @Test
    void tc14TheUnderlyingResolversOnlyServeTheirOwnFormatUnderTheTemplateRoot() {
        ClassLoader cl = getClass().getClassLoader();
        var html = com.sanigest.notification.config.NotificationTemplateConfiguration.engine(
            org.thymeleaf.templatemode.TemplateMode.HTML, "*.html", false, cl);
        var ctx = new org.thymeleaf.context.Context(ES_DO);
        // Text template requested from the HTML engine, resources outside the root and the service's configuration: nothing
        // resolves.
        for (String name : new String[] {"company-invitation/v1/es/email.txt", "../application.yml",
            "../../application.yml", "../../db/notifications.sql"}) {
            assertThrows(org.thymeleaf.exceptions.TemplateInputException.class, () -> html.process(name, ctx), name);
        }
    }

    // ---------- 16-17: determinism and absence of effects ----------

    @Test
    void tc16RenderingIsDeterministic() {
        assertEquals(engine.renderHtml(COMPANY_INVITATION_V1, variables("Empresa Demo")),
            engine.renderHtml(COMPANY_INVITATION_V1, variables("Empresa Demo")));
        assertEquals(engine.renderText(COMPANY_INVITATION_V1, variables("Empresa Demo")),
            engine.renderText(COMPANY_INVITATION_V1, variables("Empresa Demo")));
    }

    @Test
    void tc17TheEngineHasNoMailRepositoryOrSecretDependencies() {
        for (var field : NotificationTemplateEngine.class.getDeclaredFields()) {
            String type = field.getType().getName();
            assertFalse(type.contains("mail") || type.contains("Repository") || type.contains("SecretResolver")
                || type.contains("LinkBuilder"), type);
        }
        assertTrue(Arrays.stream(NotificationTemplateEngine.class.getDeclaredConstructors()).allMatch(c ->
            Arrays.stream(c.getParameterTypes()).noneMatch(t -> t.getName().startsWith("org.springframework.mail"))));
    }

    private static void assertFailure(RenderingFailure expected, org.junit.jupiter.api.function.Executable call) {
        var e = assertThrows(NotificationRenderingException.class, call);
        assertEquals(expected, e.failure());
        assertNull(e.getCause());
    }
}
