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
 * Regresión de BUG-TEST-004. Una clase con contenedor estático ({@code @Container}) que arranca un contexto de Spring
 * debe cerrarlo al terminar ({@code @DirtiesContext}): Testcontainers detiene el contenedor al acabar la clase, y un
 * contexto que quede en la caché se cerraría en el hook de salida de la JVM contra servicios ya detenidos (Hibernate
 * create-drop esperaba 30 s una conexión y Surefire mataba el fork).
 */
class TestcontainersContextLifecycleTest {

    @Test
    void everySpringTestWithAClassScopedContainerClosesItsContext() throws Exception {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Testcontainers.class));
        var candidates = scanner.findCandidateComponents("com.sanigest.company");
        assertFalse(candidates.isEmpty(), "El escaneo debe encontrar las clases de prueba con Testcontainers");

        List<String> offenders = candidates.stream()
            .map(bd -> load(bd.getBeanClassName()))
            .filter(type -> AnnotatedElementUtils.hasAnnotation(type, BootstrapWith.class)) // @SpringBootTest, @DataJpaTest...
            .filter(type -> Arrays.stream(type.getDeclaredFields())
                .anyMatch(f -> Modifier.isStatic(f.getModifiers()) && f.isAnnotationPresent(Container.class)))
            .filter(type -> !AnnotatedElementUtils.hasAnnotation(type, DirtiesContext.class))
            .map(Class::getName)
            .sorted()
            .toList();

        assertEquals(List.of(), offenders);
    }

    private static Class<?> load(String name) {
        try {
            return ClassUtils.forName(name, TestcontainersContextLifecycleTest.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }
}
