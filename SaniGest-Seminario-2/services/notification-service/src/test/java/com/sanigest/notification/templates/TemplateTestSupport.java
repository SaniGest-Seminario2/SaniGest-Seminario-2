package com.sanigest.notification.templates;

import com.sanigest.notification.config.NotificationTemplateConfiguration;
import com.sanigest.notification.config.properties.NotificationTemplateProperties;
import com.sanigest.notification.dtos.TemplateIdentifier;
import com.sanigest.notification.enums.type.NotificationType;
import com.sanigest.notification.metrics.RenderingMetrics;

import io.micrometer.core.instrument.MeterRegistry;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.thymeleaf.templatemode.TemplateMode;

/** Real engine and catalog (templates from the classpath), without a Spring context. ONLY dummy data. */
public final class TemplateTestSupport {

    public static final Locale ES_DO = Locale.forLanguageTag("es-DO");
    static final TemplateIdentifier COMPANY_INVITATION_V1 = new TemplateIdentifier("company-invitation", 1, ES_DO);
    static final String DEMO_LINK = "https://app.example.com/invitations/accept#invitationId=00000000-0000-4000-8000-000000000001&token=DEMO";

    private TemplateTestSupport() {}

    public static NotificationTemplateProperties properties() {
        return new NotificationTemplateProperties("es-DO", "America/Santo_Domingo", false);
    }

    public static NotificationTemplateEngine engine(NotificationTemplateCatalog catalog, MeterRegistry registry) {
        ClassLoader classLoader = TemplateTestSupport.class.getClassLoader();
        return new NotificationTemplateEngine(catalog,
            NotificationTemplateConfiguration.engine(TemplateMode.HTML, "*.html", false, classLoader),
            NotificationTemplateConfiguration.engine(TemplateMode.TEXT, "*.txt", false, classLoader),
            classLoader, new RenderingMetrics(registry));
    }

    /** Catalog with an alternative definition for company-invitation (versions or languages without resources). */
    static NotificationTemplateCatalog catalogWith(java.util.Set<Integer> versions, java.util.Set<String> languages) {
        return new NotificationTemplateCatalog(Map.of(NotificationType.COMPANY_INVITATION,
            new NotificationTemplateCatalog.Definition(NotificationType.COMPANY_INVITATION, "company-invitation", versions,
                languages, "es", NotificationTemplateCatalog.COMPANY_INVITATION_VARIABLES, Set.of())));
    }

    static Map<String, Object> variables(String companyName) {
        var values = new HashMap<String, Object>();
        values.put("applicationName", "SaniGest");
        values.put("companyName", companyName);
        values.put("recipientEmail", "demo@example.com");
        values.put("roleDisplayName", "Contador");
        values.put("invitationLink", DEMO_LINK);
        values.put("formattedExpiration", "16 de diciembre de 2026 a las 10:30 a. m. (hora del Atlántico, GMT-4)");
        return values;
    }
}
