package com.sanigest.notification.templates;

import com.sanigest.notification.config.NotificationTemplateConfiguration;
import com.sanigest.notification.config.NotificationTemplateProperties;
import com.sanigest.notification.enums.NotificationType;

import io.micrometer.core.instrument.MeterRegistry;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.thymeleaf.templatemode.TemplateMode;
import com.sanigest.notification.dtos.TemplateIdentifier;
import com.sanigest.notification.metrics.RenderingMetrics;

/** Real engine and catalog (templates from the classpath), without a Spring context. ONLY dummy data. */
final class TemplateTestSupport {

    static final Locale ES_DO = Locale.forLanguageTag("es-DO");
    static final TemplateIdentifier COMPANY_INVITATION_V1 = new TemplateIdentifier("company-invitation", 1, ES_DO);
    static final String DEMO_LINK = "https://app.example.com/invitations/accept#invitationId=00000000-0000-4000-8000-000000000001&token=DEMO";

    private TemplateTestSupport() {}

    static NotificationTemplateProperties properties() {
        return new NotificationTemplateProperties("es-DO", "America/Santo_Domingo", false);
    }

    static NotificationTemplateEngine engine(NotificationTemplateCatalog catalog, MeterRegistry registry) {
        ClassLoader cl = TemplateTestSupport.class.getClassLoader();
        return new NotificationTemplateEngine(catalog,
            NotificationTemplateConfiguration.engine(TemplateMode.HTML, "*.html", false, cl),
            NotificationTemplateConfiguration.engine(TemplateMode.TEXT, "*.txt", false, cl),
            cl, new RenderingMetrics(registry));
    }

    /** Catalog with an alternative definition for company-invitation (versions or languages without resources). */
    static NotificationTemplateCatalog catalogWith(java.util.Set<Integer> versions, java.util.Set<String> languages) {
        return new NotificationTemplateCatalog(Map.of(NotificationType.COMPANY_INVITATION,
            new NotificationTemplateCatalog.Definition(NotificationType.COMPANY_INVITATION, "company-invitation", versions,
                languages, "es", NotificationTemplateCatalog.COMPANY_INVITATION_VARIABLES, Set.of())));
    }

    static Map<String, Object> variables(String companyName) {
        var v = new HashMap<String, Object>();
        v.put("applicationName", "SaniGest");
        v.put("companyName", companyName);
        v.put("recipientEmail", "demo@example.com");
        v.put("roleDisplayName", "Contador");
        v.put("invitationLink", DEMO_LINK);
        v.put("formattedExpiration", "16 de diciembre de 2026 a las 10:30 a. m. (hora del Atlántico, GMT-4)");
        return v;
    }
}
