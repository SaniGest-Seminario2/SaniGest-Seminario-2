package com.sanigest.notification.templates;

import static com.sanigest.notification.templates.TemplateTestSupport.COMPANY_INVITATION_V1;
import static com.sanigest.notification.templates.TemplateTestSupport.variables;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.notification.config.FrontendProperties;
import com.sanigest.notification.enums.NotificationType;
import com.sanigest.notification.exceptions.NotificationRenderingException;
import com.sanigest.notification.dtos.RenderedEmail;
import com.sanigest.notification.enums.RenderingFailure;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.util.UUID;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import tools.jackson.databind.json.JsonMapper;
import com.sanigest.notification.dtos.CompanyInvitationTemplateData;
import com.sanigest.notification.dtos.TemplateIdentifier;
import com.sanigest.notification.policy.EmailSubjectPolicy;

/**
 * §33. Datos no confiables sintéticos. Estas pruebas no sustituyen una auditoría de seguridad completa. Las pruebas de
 * logs y excepciones del flujo completo están en {@code CompanyInvitationEmailRendererTest}.
 */
class TemplateSecurityTest {

    /** Etiquetas HTML que la plantilla genera por sí misma (su número no puede cambiar con los datos). */
    static final Pattern TAG = Pattern.compile("<(a|img|script|form|iframe|style|link|input|button|meta)\\b", Pattern.CASE_INSENSITIVE);

    NotificationTemplateEngine engine;
    String baseline;

    @BeforeEach
    void setUp() {
        engine = TemplateTestSupport.engine(new NotificationTemplateCatalog(), new SimpleMeterRegistry());
        baseline = engine.renderHtml(COMPANY_INVITATION_V1, variables("Empresa Demo"));
    }

    @Test
    void tc01ScriptInCompanyNameIsRenderedAsText() {
        String html = engine.renderHtml(COMPANY_INVITATION_V1, variables("<script>alert('test')</script>"));
        assertFalse(html.toLowerCase().contains("<script"));
        assertTrue(html.contains("&lt;script&gt;alert(&#39;test&#39;)&lt;/script&gt;"));
        assertSameStructure(html);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "<img src=\"https://tracker.example/p.gif\" onerror=\"alert(1)\">",
        "<a href=\"https://evil.example\">Aceptar aquí</a>",
        "<form action=\"https://evil.example\"><input name=\"password\"></form>",
        "<iframe src=\"https://evil.example\"></iframe>",
        "<style>body{display:none}</style>",
        "<meta http-equiv=\"refresh\" content=\"0;url=https://evil.example\">",
        "</td></tr></table><h1>Falso</h1>",
        "<!-- comentario --> <![CDATA[x]]>"})
    void tc02InjectedElementsAreEscaped(String name) {
        String html = engine.renderHtml(COMPANY_INVITATION_V1, variables(name));
        assertSameStructure(html);
        assertFalse(html.contains(name), "nunca literal");
        assertFalse(html.contains("evil.example\""), "sin atributos inyectados");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\" onmouseover=\"alert(1)", "' onclick='alert(1)", "\" style=\"position:fixed;top:0",
        "\"><a href=\"javascript:alert(1)\">x</a>", "javascript:alert(1)"})
    void tc03AttributeBreakingValuesDoNotAlterTheDocument(String name) {
        String html = engine.renderHtml(COMPANY_INVITATION_V1, variables(name));
        assertSameStructure(html);
        assertFalse(html.contains("onmouseover=\"") || html.contains("onclick='") || html.contains("href=\"javascript"));
        // Los únicos href son los dos del enlace de invitación (botón y alternativa).
        assertEquals(2, html.split("href=\"", -1).length - 1);
    }

    @Test
    void tc03TheInvitationLinkIsAttributeEscapedToo() {
        var v = variables("Empresa Demo");
        v.put("invitationLink", "https://app.example.com/invitations/accept#a=1&b=\"><script>x</script>");
        String html = engine.renderHtml(COMPANY_INVITATION_V1, v);
        assertSameStructure(html);
        assertTrue(html.contains("href=\"https://app.example.com/invitations/accept#a=1&amp;b=&quot;&gt;&lt;script&gt;x&lt;/script&gt;\""));
    }

    @ParameterizedTest
    @ValueSource(strings = {"javascript:alert(1)", "data:text/html;base64,PHNjcmlwdD4=", "JAVASCRIPT://app.sanigest.example",
        "vbscript:msgbox(1)", "file:///C:/Windows/win.ini"})
    void tc04UnsafeSchemesCannotBecomeTheFrontendUrl(String base) {
        assertThrows(IllegalArgumentException.class, () -> new FrontendProperties(base, "/invitations/accept"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"../../../../application", "..%2F..%2Fapplication", "file:/etc/passwd", "http://evil.example/x"})
    void tc05PathTraversalIsRejected(String key) {
        assertThrows(IllegalArgumentException.class, () -> new TemplateIdentifier(key, 1, TemplateTestSupport.ES_DO));
        var e = assertThrows(NotificationRenderingException.class, () -> new NotificationTemplateCatalog()
            .identify(NotificationType.COMPANY_INVITATION, key, 1, TemplateTestSupport.ES_DO));
        assertEquals(RenderingFailure.INVALID_TEMPLATE_IDENTIFIER, e.failure());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Empresa\r\nBcc: victima@example.com", "Empresa\nX-Header: 1", "Empresa\rX", "Empresa\u0000",
        "Empresa\u0085X", "Empresa\u2028X", "Empresa\u2029X", "Empresa\u202Egnp.exe", "Empresa\tX", "Empresa\u2066X"})
    void tc06HeaderInjectionInTheSubjectIsRejected(String companyName) {
        var e = assertThrows(NotificationRenderingException.class,
            () -> EmailSubjectPolicy.requireSafe("Has sido invitado a " + companyName + " en SaniGest"));
        assertEquals(RenderingFailure.INVALID_EMAIL_SUBJECT, e.failure());
        assertFalse(e.getMessage().contains("Empresa"), "el mensaje no repite el asunto");
        assertFalse(EmailSubjectPolicy.isSafeFragment(companyName));
    }

    @Test
    void tc06SubjectPolicyAcceptsLegitimateNamesAndLimitsLength() {
        assertEquals("Has sido invitado a Panadería Ñandú & Cía. en SaniGest",
            EmailSubjectPolicy.requireSafe("Has sido invitado a Panadería Ñandú & Cía. en SaniGest"));
        assertEquals(EmailSubjectPolicy.MAX_LENGTH, EmailSubjectPolicy.requireSafe("x".repeat(EmailSubjectPolicy.MAX_LENGTH)).length());
        assertThrows(NotificationRenderingException.class, () -> EmailSubjectPolicy.requireSafe("x".repeat(EmailSubjectPolicy.MAX_LENGTH + 1)));
        assertThrows(NotificationRenderingException.class, () -> EmailSubjectPolicy.requireSafe(" "));
        assertThrows(NotificationRenderingException.class, () -> EmailSubjectPolicy.requireSafe(null));
    }

    @Test
    void tc07RenderedEmailAndTemplateDataNeverExposeTheirContent() {
        String secretLink = TemplateTestSupport.DEMO_LINK;
        var email = new RenderedEmail(UUID.randomUUID(), COMPANY_INVITATION_V1, "demo@example.com", "Asunto secreto",
            "<p>" + secretLink + "</p>", secretLink);
        String s = email.toString();
        assertFalse(s.contains(secretLink) || s.contains("demo@example.com") || s.contains("Asunto") || s.contains("<p>"));
        assertTrue(s.contains("REDACTED"));
        assertFalse(java.io.Serializable.class.isAssignableFrom(RenderedEmail.class));
        assertFalse(RenderedEmail.class.isAnnotationPresent(jakarta.persistence.Entity.class));
        // Un serializador JSON no encuentra propiedades (sin getters JavaBean).
        assertNoContentInJson(email, secretLink);

        var data = new CompanyInvitationTemplateData("SaniGest", "Empresa", "demo@example.com", "ACCOUNTANT", "Contador",
            secretLink, java.time.Instant.parse("2026-12-16T14:30:00Z"), "16 de diciembre");
        assertFalse(data.toString().contains(secretLink) || data.toString().contains("demo@example.com"));
        assertFalse(data.getClass().isRecord(), "un record imprimiría el enlace en toString");
        assertNoContentInJson(data, secretLink);
    }

    private static void assertNoContentInJson(Object value, String secret) {
        String json;
        try {
            json = JsonMapper.builder().build().writeValueAsString(value);
        } catch (RuntimeException e) {
            json = String.valueOf(e.getMessage());
        }
        assertFalse(json.contains(secret) || json.contains("demo@example.com"), json);
    }

    private void assertSameStructure(String html) {
        assertEquals(TAG.matcher(baseline).results().count(), TAG.matcher(html).results().count(),
            "el número de elementos HTML no depende de los datos");
    }
}
