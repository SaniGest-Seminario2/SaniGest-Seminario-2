package com.sanigest.notification.templates;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sanigest.notification.enums.type.NotificationType;
import com.sanigest.validation.utils.text.Languages;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Every email exists in every language of the application, and says the same in all of them. */
class EmailTemplatesTest {

    private static final Path ROOT = Path.of("src/main/resources", NotificationTemplateCatalog.ROOT);
    private static final Pattern VARIABLE = Pattern.compile("\\$\\{(\\w+)}");
    private static final Set<String> LANGUAGES = Languages.SUPPORTED.stream()
        .map(tag -> Locale.forLanguageTag(tag).getLanguage()).collect(Collectors.toCollection(TreeSet::new));

    @ParameterizedTest
    @EnumSource(NotificationType.class)
    void eachTemplateIsInEveryLanguageWithTheSameVariables(NotificationType type) throws IOException {
        var definition = new NotificationTemplateCatalog().findDefinition(type).orElseThrow();
        assertEquals(LANGUAGES, new TreeSet<>(definition.languages()));
        for (int version : definition.versions()) {
            Path folder = ROOT.resolve(definition.key()).resolve("v" + version);
            try (var languages = Files.list(folder)) {
                assertEquals(LANGUAGES, languages.map(path -> path.getFileName().toString()).collect(Collectors.toCollection(TreeSet::new)));
            }
            for (String file : new String[] {"email.html", "email.txt"}) {
                var expected = variables(folder.resolve("es").resolve(file));
                for (String language : LANGUAGES) {
                    assertEquals(expected, variables(folder.resolve(language).resolve(file)), folder + "/" + language + "/" + file);
                }
                assertTrue(expected.stream().allMatch(name -> definition.variables().contains(name) || definition.optional().contains(name)),
                    expected::toString);
            }
        }
    }

    private static Set<String> variables(Path template) throws IOException {
        return VARIABLE.matcher(Files.readString(template)).results().map(match -> match.group(1))
            .collect(Collectors.toCollection(TreeSet::new));
    }
}
