package com.sanigest.architecture;

import static org.junit.jupiter.api.Assertions.assertFalse;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/** Each service extends it with an empty class in its root package: that package is the one checked. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class ServiceArchitectureTest {

    private final String base = getClass().getPackageName();
    private JavaClasses production;

    @BeforeAll
    void importProductionClasses() {
        production = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_JARS)
            .importPackages(base);
        assertFalse(production.isEmpty(), () -> "No production classes in " + base);
    }

    @Test
    void everyClassIsInThePackageOfItsCategory() {
        ArchitectureRules.classesAreInTheirCategory(base).check(production);
    }

    @Test
    void policiesDoNotDependOnSpringPersistenceOrClients() {
        ArchitectureRules.policiesArePure(base).check(production);
    }

    @Test
    void onlyRepositoriesAccessTheDatabase() {
        ArchitectureRules.persistenceStaysInRepositories(base).check(production);
    }

    @Test
    void onlyServicesUseRepositories() {
        ArchitectureRules.repositoriesAreUsedByServices(base).check(production);
    }

    @Test
    void innerLayersDoNotUseServices() {
        ArchitectureRules.innerLayersDoNotUseServices(base).check(production);
    }

    @Test
    void serviceMessagesAreInExceptions() {
        ArchitectureRules.serviceMessagesAreInExceptions(base).check(production);
    }

    @Test
    void grpcSignaturesHaveNoEntities() {
        ArchitectureRules.grpcSignaturesHaveNoEntities(base).check(production);
    }

    @Test
    void controllersDoNotCallEachOther() {
        ArchitectureRules.controllersAreIndependent(base).check(production);
    }

    @Test
    void facadesDoNotOpenTransactions() {
        ArchitectureRules.facadesDoNotOpenTransactions(base).check(production);
    }

    @Test
    void internalContextsAreOnlyUsedThroughTheirInterface() {
        ArchitectureRules.internalContextsAreUsedThroughTheirInterface(base).forEach(rule -> rule.check(production));
    }
}
