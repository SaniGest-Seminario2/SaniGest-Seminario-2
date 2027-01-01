package com.sanigest.architecture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** {@code tidy} follows every rule and {@code untidy} breaks each one. */
class ArchitectureRulesTest {

    static final String TIDY = "com.sanigest.architecture.tidy";
    static final String UNTIDY = "com.sanigest.architecture.untidy";

    @Test
    void aTidyServicePasses() {
        var classes = new ClassFileImporter().importPackages(TIDY);

        var failures = Stream.concat(
            Stream.of(ArchitectureRules.classesAreInTheirCategory(TIDY), ArchitectureRules.policiesArePure(TIDY),
                ArchitectureRules.persistenceStaysInRepositories(TIDY),
                ArchitectureRules.repositoriesAreUsedByServices(TIDY),
                ArchitectureRules.innerLayersDoNotUseServices(TIDY), ArchitectureRules.serviceMessagesAreInExceptions(TIDY),
                ArchitectureRules.grpcSignaturesHaveNoEntities(TIDY),
                ArchitectureRules.controllersAreIndependent(TIDY), ArchitectureRules.facadesDoNotOpenTransactions(TIDY)),
            ArchitectureRules.internalContextsAreUsedThroughTheirInterface(TIDY).stream())
            .flatMap(rule -> rule.evaluate(classes).getFailureReport().getDetails().stream()).toList();

        assertEquals(List.of(), failures);
    }

    @ParameterizedTest
    @ValueSource(strings = {"AnnotatedFacade", "TemplateFacade"})
    void aClassOutsideTheFolderOfItsCategoryFails(String facade) {
        assertReported(ArchitectureRules.classesAreInTheirCategory(UNTIDY), facade);
    }

    @ParameterizedTest
    @ValueSource(strings = {"RepositoryPolicy", "ClientPolicy", "SpringPolicy", "JpaPolicy"})
    void aPolicyWithAccessToDataOrSpringFails(String policy) {
        assertReported(ArchitectureRules.policiesArePure(UNTIDY), policy);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SqlService", "JpaService"})
    void aServiceThatQueriesTheDatabaseFails(String service) {
        assertReported(ArchitectureRules.persistenceStaysInRepositories(UNTIDY), service);
    }

    @ParameterizedTest
    @ValueSource(strings = {"RepositoryGrpcService", "RepositoryConsumer"})
    void anEntryPointThatSkipsTheServiceFails(String entryPoint) {
        assertReported(ArchitectureRules.repositoriesAreUsedByServices(UNTIDY), entryPoint);
    }

    @Test
    void aMapperThatUsesAServiceFails() {
        assertReported(ArchitectureRules.innerLayersDoNotUseServices(UNTIDY), "ServiceMapper");
    }

    @Test
    void aServiceThatOffersItsMessagesFails() {
        assertReported(ArchitectureRules.serviceMessagesAreInExceptions(UNTIDY), "MessageService");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ReturnsEntity", "ReceivesEntity"})
    void anEntityInAGrpcSignatureFails(String service) {
        assertReported(ArchitectureRules.grpcSignaturesHaveNoEntities(UNTIDY), service);
    }

    @Test
    void aControllerThatCallsAnotherFails() {
        assertReported(ArchitectureRules.controllersAreIndependent(UNTIDY), "QuoteController");
    }

    @ParameterizedTest
    @ValueSource(strings = {"AnnotatedFacade", "TemplateFacade"})
    void aFacadeWithATransactionFails(String facade) {
        assertReported(ArchitectureRules.facadesDoNotOpenTransactions(UNTIDY), facade);
    }

    @ParameterizedTest
    @ValueSource(strings = {"inventory", "assets", "budget"})
    void usingTheInsideOfAContextFails(String context) {
        var details = ArchitectureRules.internalContextsAreUsedThroughTheirInterface(UNTIDY).stream()
            .flatMap(rule -> details(rule).stream()).toList();

        assertTrue(details.stream().anyMatch(detail -> detail.contains("ContextUser." + context)), details::toString);
        assertTrue(details.stream().anyMatch(detail -> detail.contains(context + ".Exposed")), details::toString);
    }

    private static void assertReported(ArchRule rule, String offender) {
        var details = details(rule);
        assertFalse(details.isEmpty());
        assertTrue(details.stream().anyMatch(detail -> detail.contains("." + offender)), details::toString);
    }

    private static List<String> details(ArchRule rule) {
        return rule.evaluate(new ClassFileImporter().importPackages(UNTIDY)).getFailureReport().getDetails();
    }
}
