package com.sanigest.notification.config;

import com.sanigest.notification.config.properties.FrontendProperties;
import com.sanigest.notification.config.properties.NotificationTemplateProperties;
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
 * Email template engine (Thymeleaf 3.1, SpEL expressions).
 * <ul>
 *   <li>Two independent engines: HTML ({@link TemplateMode#HTML}, only {@code *.html}) and text
 *       ({@link TemplateMode#TEXT}, only {@code *.txt}). Neither can resolve the other's template.</li>
 *   <li>Only {@link ClassLoaderTemplateResolver} with the fixed prefix {@value NotificationTemplateCatalog#ROOT}: the
 *       templates come from the JAR, never from the file system or URLs.</li>
 *   <li>UTF-8, {@code checkExistence=true} and configurable cache ({@code notification.templates.cache-enabled}).</li>
 *   <li>The engines are <b>not</b> beans: Spring MVC does not autoconfigure them (there is no
 *   {@code spring-boot-starter-thymeleaf}),
 *       they are not registered as views and do not receive the {@code ApplicationContext}, so a template cannot
 *       reference beans ({@code @bean}). The only bean is {@link NotificationTemplateEngine}.</li>
 * </ul>
 * On startup it checks that all the catalog's templates exist.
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

    /** Isolated engine for one template mode. Public for tests and previews without a Spring context. */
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
