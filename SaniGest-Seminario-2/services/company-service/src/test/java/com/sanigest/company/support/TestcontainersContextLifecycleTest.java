package com.sanigest.company.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.BootstrapWith;
import org.springframework.util.ClassUtils;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Regression of BUG-TEST-004. A class with a static container ({@code @Container}) that starts a Spring context must
 * close it when it ends ({@code @DirtiesContext}): Testcontainers stops the container when the class ends, and a
 * context left in the cache would be closed in the JVM's shutdown hook against already stopped services (Hibernate
 * create-drop waited 30 s for a connection and Surefire killed the fork).
 */
class TestcontainersContextLifecycleTest {

    @Test
    void everySpringTestWithAClassScopedContainerClosesItsContext() throws Exception {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Testcontainers.class));
        var candidates = scanner.findCandidateComponents("com.sanigest.company");
        assertFalse(candidates.isEmpty(), "The scan must find the test classes with Testcontainers");

        List<String> offenders = candidates.stream()
            .map(beanDefinition -> load(beanDefinition.getBeanClassName()))
            .filter(type -> AnnotatedElementUtils.hasAnnotation(type, BootstrapWith.class)) // @SpringBootTest, @DataJpaTest...
            .filter(type -> Arrays.stream(type.getDeclaredFields())
                .anyMatch(field -> Modifier.isStatic(field.getModifiers())
                    && field.isAnnotationPresent(Container.class)))
            .filter(type -> !AnnotatedElementUtils.hasAnnotation(type, DirtiesContext.class))
            .map(Class::getName)
            .sorted()
            .toList();

        assertEquals(List.of(), offenders);
    }

    private static Class<?> load(String name) {
        try {
            return ClassUtils.forName(name, TestcontainersContextLifecycleTest.class.getClassLoader());
        } catch (ClassNotFoundException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
