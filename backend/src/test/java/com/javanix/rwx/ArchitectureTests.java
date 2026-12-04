package com.javanix.rwx;

import static com.tngtech.archunit.library.freeze.FreezingArchRule.freeze;

import com.javanix.portal.testkit.PortalArchitectureRules;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/**
 * Review lessons that a machine can check (see docs/REVIEW_LESSONS.md); the rest stays in prose. The rules are the
 * portal's shared ones ({@link PortalArchitectureRules}, javanix-common-testkit); this class only says which packages
 * they apply to. Modulith covers module boundaries, {@code PlatformTests.modulesAreWellFormed}. A rule that needs an
 * exception is a reason to talk about the rule, not to widen it silently. The two frozen rules hold the violations
 * that existed when they were added ({@code archunit_store}): only new ones fail, and a fixed one drops out of the store.
 */
class ArchitectureTests {

    private static final String BASE = "com.javanix.rwx";
    private static final String[] MODULES = {BASE + ".datasource", BASE + ".settings", BASE + ".identity",
            BASE + ".media", BASE + ".reminders"};

    private final JavaClasses classes = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(BASE);

    @Test
    void noNativeQueriesAndNoHandWrittenJdbc() {
        PortalArchitectureRules.noNativeQueries().check(classes);
        PortalArchitectureRules.noHandWrittenJdbc().check(classes);
    }

    @Test
    void interfaceHasMoreThanOneImplementationOrIsFrameworkProvided() {
        freeze(PortalArchitectureRules.interfacesHaveMoreThanOneImplementation(BASE)).check(classes);
    }

    @Test
    void everyModuleRootClassIsUsedByAnotherModule() {
        freeze(PortalArchitectureRules.moduleRootClassesAreUsedByAnotherModule(MODULES)).check(classes);
    }

    @Test
    void sharedCodeDoesNotDependOnFeatureModules() {
        PortalArchitectureRules.sharedCodeDoesNotDependOnFeatureModules(BASE + ".common", MODULES).check(classes);
    }

    @Test
    void timeComesFromAClock() {
        PortalArchitectureRules.timeComesFromAClock().check(classes);
    }

    @Test
    void constructorInjectionOnly() {
        PortalArchitectureRules.constructorInjectionOnly().check(classes);
    }

    @Test
    void noStandardStreams() {
        PortalArchitectureRules.noStandardStreams().check(classes);
    }
}
