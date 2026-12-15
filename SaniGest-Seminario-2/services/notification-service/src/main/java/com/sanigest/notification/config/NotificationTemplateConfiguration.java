package com.sanigest.notification.config;

import com.sanigest.notification.metrics.RenderingMetrics;
import com.sanigest.notification.templates.NotificationTemplateCatalog;
import com.sanigest.notification.templates.NotificationTemplateEngine;

import java.nio.charset.StandardCharsets;
import java.util.Set;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.thymeleaf.ITemplateEngine;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/**
 * Motor de plantillas de correo (Thymeleaf 3.1, expresiones SpEL).
 * <ul>
 *   <li>Dos motores independientes: HTML ({@link TemplateMode#HTML}, solo {@code *.html}) y texto
 *       ({@link TemplateMode#TEXT}, solo {@code *.txt}). Ninguno puede resolver la plantilla del otro.</li>
 *   <li>Solo {@link ClassLoaderTemplateResolver} con prefijo fijo {@value NotificationTemplateCatalog#ROOT}: las
 *       plantillas salen del JAR, nunca del sistema de archivos ni de URLs.</li>
 *   <li>UTF-8, {@code checkExistence=true} y caché configurable ({@code notification.templates.cache-enabled}).</li>
 *   <li>Los motores <b>no</b> son beans: no los autoconfigura Spring MVC (no hay {@code spring-boot-starter-thymeleaf}),
 *       no se registran como vistas y no reciben el {@code ApplicationContext}, de modo que una plantilla no puede
 *       referenciar beans ({@code @bean}). El único bean es {@link NotificationTemplateEngine}.</li>
 * </ul>
 * Al arrancar se comprueba que existen todas las plantillas del catálogo.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({FrontendProperties.class, NotificationTemplateProperties.class})
public class NotificationTemplateConfiguration {

    @Bean
    public NotificationTemplateCatalog notificationTemplateCatalog() {
        var catalog = new NotificationTemplateCatalog();
        catalog.verifyResources(NotificationTemplateConfiguration.class.getClassLoader());
        return catalog;
    }

    @Bean
    public NotificationTemplateEngine notificationTemplateEngine(NotificationTemplateCatalog catalog,
                                                                 NotificationTemplateProperties properties,
                                                                 RenderingMetrics metrics) {
        ClassLoader classLoader = NotificationTemplateConfiguration.class.getClassLoader();
        return new NotificationTemplateEngine(catalog,
            engine(TemplateMode.HTML, "*.html", properties.cacheEnabled(), classLoader),
            engine(TemplateMode.TEXT, "*.txt", properties.cacheEnabled(), classLoader),
            classLoader, metrics);
    }

    /** Motor aislado para un modo de plantilla. Público para pruebas y previsualizaciones sin contexto Spring. */
    public static ITemplateEngine engine(TemplateMode mode, String resolvablePattern, boolean cacheable,
                                         ClassLoader classLoader) {
        var resolver = new ClassLoaderTemplateResolver(classLoader);
        resolver.setPrefix(NotificationTemplateCatalog.ROOT);
        resolver.setTemplateMode(mode);
        resolver.setResolvablePatterns(Set.of(resolvablePattern));
        resolver.setCharacterEncoding(StandardCharsets.UTF_8.name());
        resolver.setCheckExistence(true);
        resolver.setCacheable(cacheable);
        resolver.setOrder(1);

        var engine = new SpringTemplateEngine();
        engine.setEnableSpringELCompiler(false);
        engine.setTemplateResolver(resolver);
        return engine;
    }
}
