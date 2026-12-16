package com.sunnytech.api;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.springframework.stereotype.Repository;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.RestController;

@AnalyzeClasses(
    packagesOf = ApiApplication.class,
    importOptions = ImportOption.DoNotIncludeTests.class)
class ApiArchitectureTest {
  @ArchTest
  static final ArchRule controllersLiveInControllerPackages =
      classes()
          .that()
          .areAnnotatedWith(RestController.class)
          .should()
          .resideInAPackage("..controller..");

  @ArchTest
  static final ArchRule servicesLiveInServicePackages =
      classes().that().areAnnotatedWith(Service.class).should().resideInAPackage("..service..");

  @ArchTest
  static final ArchRule repositoriesLiveInRepositoryPackages =
      classes()
          .that()
          .areAnnotatedWith(Repository.class)
          .should()
          .resideInAPackage("..repository..");

  @ArchTest
  static final ArchRule controllersDoNotBypassServices =
      noClasses()
          .that()
          .resideInAPackage("..controller..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("..repository..");

  @ArchTest
  static final ArchRule jdbcStaysInRepositories =
      noClasses()
          .that()
          .resideOutsideOfPackage("..repository..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("org.springframework.jdbc..", "java.sql..", "javax.sql..");

  @ArchTest
  static final ArchRule innerLayersDoNotDependOnWeb =
      noClasses()
          .that()
          .resideInAnyPackage("..service..", "..repository..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "..controller..",
              "org.springframework.web..",
              "org.springframework.http..",
              "jakarta.servlet..");

  @ArchTest
  static final ArchRule repositoriesDoNotDependOnServices =
      noClasses()
          .that()
          .resideInAPackage("..repository..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("..service..");

  @ArchTest
  static final ArchRule domainPackagesHaveNoCycles =
      slices().matching("com.sunnytech.api.(*)..").should().beFreeOfCycles();

  @ArchTest
  static final ArchRule apiDoesNotDependOnBatch =
      noClasses().should().dependOnClassesThat().resideInAPackage("com.sunnytech.batch..");
}
