package com.sanigest.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.simpleName;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.codeUnits;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static java.util.Map.entry;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.JavaType;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The rules every Java service follows. {@code base} is the service's root package ({@code com.sanigest.billing}).
 * A rule about a package the service does not have passes.
 */
public final class ArchitectureRules {

    /** Contexts that live inside another service and may become a service of their own. */
    static final List<String> INTERNAL_CONTEXTS = List.of("inventory", "assets", "budget");

    /**
     * Where a class goes according to what its name says it is. The longest ending decides: {@code GrpcService} over
     * {@code Service}.
     */
    static final Map<String, List<String>> CATEGORIES = Map.ofEntries(
        entry("GrpcService", List.of("grpc")),
        entry("GrpcMapper", List.of("mappers")),
        entry("RestMapper", List.of("mappers")),
        entry("Controller", List.of("controllers")),
        entry("Service", List.of("service", "security")),
        entry("Facade", List.of("utils.facade")),
        entry("Specifications", List.of("utils.specification")),
        entry("Calculator", List.of("utils.calculator")),
        entry("Policy", List.of("policy")),
        entry("Repository", List.of("repository")),
        entry("NumberSequence", List.of("repository.sequence")),
        entry("Query", List.of("dtos.query", "repository.query")),
        entry("Command", List.of("dtos.command")),
        entry("Page", List.of("dtos.page")),
        entry("Permission", List.of("enums.permission")),
        entry("Sort", List.of("enums.sort")),
        entry("Scheduler", List.of("scheduler")),
        entry("Outbox", List.of("messaging.outbox")),
        entry("Consumer", List.of("messaging.consumer")),
        entry("Metrics", List.of("metrics")),
        entry("Properties", List.of("config.properties")),
        entry("Errors", List.of("exceptions")),
        entry("Exception", List.of("exceptions")));

    /** They take part in a use case, like the services: they read what they need to coordinate it. */
    private static final List<String> USE_CASES = List.of("utils.facade", "messaging.outbox", "messaging.handler");

    private ArchitectureRules() {}

    /** A package says what its classes are: whoever looks for a facade or a command knows where it is. */
    public static ArchRule classesAreInTheirCategory(String base) {
        return classes().that().resideInAPackage(base + "..").and().areTopLevelClasses()
            .should(new ArchCondition<JavaClass>("be in the package of their category") {
                @Override
                public void check(JavaClass type, ConditionEvents events) {
                    CATEGORIES.entrySet().stream().filter(category -> type.getSimpleName().endsWith(category.getKey()))
                        .max(Comparator.comparingInt(category -> category.getKey().length()))
                        .filter(category -> category.getValue().stream()
                            .noneMatch(folder -> resideInAPackage(base + ".." + folder + "..").test(type)))
                        .ifPresent(category -> events.add(SimpleConditionEvent.violated(type,
                            type.getName() + " ends in " + category.getKey() + " and is not in " + category.getValue())));
                }
            })
            .because("each package holds one kind of class")
            .allowEmptyShould(true);
    }

    /** Bean Validation is allowed: it is neither Spring nor persistence. */
    public static ArchRule policiesArePure(String base) {
        return noClasses().that().resideInAnyPackage(packages(base, "policy", "utils.calculator", "utils.matcher"))
            .should().dependOnClassesThat(resideInAnyPackage("org.springframework..", "jakarta.persistence..", "java.sql..",
                    "javax.sql..", "io.grpc..", "com.sanigest.grpc..",
                    "com.sanigest.authorization..", base + "..repository..", base + "..client..")
                .or(resideInAPackage("org.hibernate..").and(resideOutsideOfPackage("org.hibernate.validator.."))))
            .because("a policy only decides and a calculator only calculates: the service loads the data and passes it in, "
                + "and a class in 'config' registers the policy if it has to be a bean")
            .allowEmptyShould(true);
    }

    /**
     * SQL, JPA and criteria queries. A specification is a criteria query without running it. {@code entity} is mapped with
     * JPA and {@code config} wires it. Not included: {@code org.springframework.dao}, the exceptions a service translates, and the paging of {@code org.springframework.data.domain}.
     */
    public static ArchRule persistenceStaysInRepositories(String base) {
        return noClasses().that().resideInAPackage(base + "..")
            .and().resideOutsideOfPackages(base + "..repository..", base + "..utils.specification..", base + "..entity..",
                base + "..config..")
            .should().dependOnClassesThat().resideInAnyPackage("java.sql..", "javax.sql..", "org.springframework.jdbc..",
                "org.springframework.orm..", "org.springframework.data.jpa..", "jakarta.persistence..")
            .because("only 'repository' knows how the data is stored: a service asks it for what it needs")
            .allowEmptyShould(true);
    }

    /** What comes in (gRPC, HTTP, Kafka), what goes out ({@code client}) and what only transforms or carries data. */
    public static ArchRule repositoriesAreUsedByServices(String base) {
        return noClasses().that().resideInAnyPackage(packages(base, "grpc", "controllers", "messaging", "client", "mappers", "utils",
                "dtos", "enums", "entity"))
            .and().resideOutsideOfPackages(packages(base, USE_CASES.toArray(String[]::new)))
            .should().dependOnClassesThat().resideInAPackage(base + "..repository..")
            .because("the use case belongs to a service, which opens the transaction and applies the rules")
            .allowEmptyShould(true);
    }

    /** The errors and the data that both sides share go in {@code exceptions} and {@code dtos}. */
    public static ArchRule innerLayersDoNotUseServices(String base) {
        return noClasses().that().resideInAnyPackage(packages(base, "mappers", "repository", "policy", "entity", "dtos", "enums",
                "exceptions", "utils"))
            .and().resideOutsideOfPackage(base + "..utils.facade..")
            .should().dependOnClassesThat().resideInAnyPackage(base + "..service..")
            .because("a service uses these layers, not the other way around")
            .allowEmptyShould(true);
    }

    /**
     * The compiler copies the value of a constant, so {@link #innerLayersDoNotUseServices} does not see who uses it: none
     * is offered.
     */
    public static ArchRule serviceMessagesAreInExceptions(String base) {
        return noFields().that().areDeclaredInClassesThat()
            .resideInAnyPackage(packages(base, "service", "utils.facade", "worker", "scheduler"))
            .and().haveRawType(String.class).and().areStatic()
            .should().bePublic()
            .because("a text that another layer needs goes in 'exceptions' if it is an error, or in 'enums'")
            .allowEmptyShould(true);
    }

    /** Private methods too: the conversion belongs to 'mappers'. */
    public static ArchRule grpcSignaturesHaveNoEntities(String base) {
        return codeUnits().that().areDeclaredInClassesThat().resideInAPackage(base + "..grpc..")
            .should(notMentionClassesIn(base + "..entity.."))
            .because("the gRPC layer talks in contract messages: a class in 'mappers' converts the entity")
            .allowEmptyShould(true);
    }

    /** A constant of another controller is not detected: the compiler copies its value. */
    public static ArchRule controllersAreIndependent(String base) {
        return classes().that().resideInAPackage(base + "..controllers..")
            .should(notDependOnAnotherController(base + "..controllers.."))
            .because("what two controllers share goes in 'mappers' or 'utils'")
            .allowEmptyShould(true);
    }

    /** Checking that none is open, with {@code TransactionSynchronizationManager}, is allowed. */
    public static ArchRule facadesDoNotOpenTransactions(String base) {
        return noClasses().that().resideInAPackage(base + "..").and().haveSimpleNameEndingWith("Facade")
            .should().dependOnClassesThat(resideInAnyPackage("org.springframework.transaction..", "jakarta.transaction..")
                .and(not(simpleName("TransactionSynchronizationManager"))))
            .because("a facade calls other services over the network, and a transaction would hold a database connection "
                + "meanwhile: the service it delegates to opens it")
            .allowEmptyShould(true);
    }

    /** From outside, only what is directly in the context's package can be used, and that is only its API. */
    public static List<ArchRule> internalContextsAreUsedThroughTheirInterface(String base) {
        return INTERNAL_CONTEXTS.stream().map(context -> base + "." + context).flatMap(context -> Stream.<ArchRule>of(
            noClasses().that().resideInAPackage(base + "..").and().resideOutsideOfPackage(context + "..")
                .should().dependOnClassesThat().resideInAPackage(context + ".*..")
                .because("the rest of the service only uses the interfaces of " + context
                    + ", so that it can become its own service")
                .allowEmptyShould(true),
            classes().that().resideInAPackage(context).and().arePublic()
                .should().beInterfaces().orShould().beRecords().orShould().beEnums()
                .orShould().beAssignableTo(Throwable.class)
                .because(context + " is the context's API: the implementation goes in its subpackages")
                .allowEmptyShould(true))).toList();
    }

    private static String[] packages(String base, String... folders) {
        return Stream.of(folders).map(folder -> base + ".." + folder + "..").toArray(String[]::new);
    }

    private static ArchCondition<JavaCodeUnit> notMentionClassesIn(String forbidden) {
        var isForbidden = resideInAPackage(forbidden);
        return new ArchCondition<>("not have classes of '" + forbidden + "' in their signature") {
            @Override
            public void check(JavaCodeUnit unit, ConditionEvents events) {
                if (unit.getModifiers().contains(JavaModifier.SYNTHETIC)) return;
                Stream.concat(Stream.of(unit.getReturnType()), unit.getParameterTypes().stream())
                    .map(JavaType::getAllInvolvedRawTypes).flatMap(Set::stream).distinct().filter(isForbidden)
                    .forEach(type -> events.add(SimpleConditionEvent.violated(unit,
                        unit.getDescription() + " has " + type.getName() + " in its signature in " + unit.getSourceCodeLocation())));
            }
        };
    }

    private static ArchCondition<JavaClass> notDependOnAnotherController(String controllers) {
        var isController = resideInAPackage(controllers);
        return new ArchCondition<>("not depend on another controller") {
            @Override
            public void check(JavaClass controller, ConditionEvents events) {
                controller.getDirectDependenciesFromSelf().stream()
                    .filter(dependency -> isController.test(dependency.getTargetClass()))
                    .filter(dependency -> !topLevel(dependency.getTargetClass()).equals(topLevel(controller)))
                    .forEach(dependency -> events.add(SimpleConditionEvent.violated(controller,
                        dependency.getDescription())));
            }
        };
    }

    private static JavaClass topLevel(JavaClass type) {
        return type.getEnclosingClass().map(ArchitectureRules::topLevel).orElse(type);
    }
}
