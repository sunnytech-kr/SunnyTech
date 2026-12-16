package com.sunnytech.batch;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

@AnalyzeClasses(
    packagesOf = BatchApplication.class,
    importOptions = ImportOption.DoNotIncludeTests.class)
class BatchArchitectureTest {
  @ArchTest
  static final ArchRule batchDoesNotDependOnApi =
      noClasses().should().dependOnClassesThat().resideInAPackage("com.sunnytech.api..");
}
