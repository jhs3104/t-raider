package com.traid.engine

import com.tngtech.archunit.core.domain.JavaClasses
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.junit.AnalyzeClasses
import com.tngtech.archunit.junit.ArchTest
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses

/**
 * 엔진은 app과 DB 계약 뷰로만 주고받는다 (ADR-0002, 0018). 앱의 ArchitectureTest는 엔진 모듈을 보지 못하므로
 * 엔진 쪽에서 "다른 컨텍스트의 command 패키지를 import하지 않는다"를 검사한다. 엔진은 trading 컨텍스트만 쓴다.
 */
@AnalyzeClasses(packages = ["com.traid"], importOptions = [ImportOption.DoNotIncludeTests::class])
class EngineArchitectureTest {
    @ArchTest
    fun engineImportsNoOtherContextsCommandPackages(classes: JavaClasses) {
        noClasses()
            .that()
            .resideInAPackage("com.traid.engine..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(
                *listOf("market", "news", "judgment", "insight", "evaluation", "account")
                    .map { "com.traid.$it.command.." }
                    .toTypedArray(),
            ).check(classes)
    }

    // 다른 컨텍스트의 infra도 건드리지 않는다. 판정과 지표는 trading.infra.views의 DB 계약 뷰로만 읽는다.
    @ArchTest
    fun engineDoesNotReachIntoOtherContextsInfra(classes: JavaClasses) {
        noClasses()
            .that()
            .resideInAPackage("com.traid.engine..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(
                *listOf("market", "news", "judgment", "insight", "evaluation", "account")
                    .map { "com.traid.$it.infra.." }
                    .toTypedArray(),
            ).check(classes)
    }
}
