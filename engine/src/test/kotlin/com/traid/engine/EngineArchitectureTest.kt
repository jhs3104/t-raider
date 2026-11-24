package com.traid.engine

import com.tngtech.archunit.core.domain.JavaClasses
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.junit.AnalyzeClasses
import com.tngtech.archunit.junit.ArchTest
import com.tngtech.archunit.lang.ArchRule
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.junit.jupiter.api.Test
import kotlin.test.assertFailsWith

/**
 * 엔진은 app과 DB 계약 뷰로만 주고받는다 (ADR-0002, 0018). 앱의 ArchitectureTest는 엔진 모듈을 보지 못하므로 엔진 쪽에서 검사한다.
 * 엔진은 trading 컨텍스트와 common, support만 쓴다. 다른 컨텍스트의 패키지(command, query, infra 어느 것이든)는 import하지 않는다.
 */
@AnalyzeClasses(packages = ["com.traid"], importOptions = [ImportOption.DoNotIncludeTests::class])
class EngineArchitectureTest {
    @ArchTest
    fun engineImportsNothingFromOtherContexts(classes: JavaClasses) {
        noOtherContexts("com.traid.engine..").check(classes)
    }

    // 규칙이 실제로 위반을 잡는지 본다: 판정 컨텍스트의 infra는 계정·뉴스·시장 컨텍스트를 쓰므로 같은 규칙이 실패해야 한다.
    @Test
    fun theRuleFailsOnAPackageThatDoesReachIntoOtherContexts() {
        val classes =
            com.tngtech.archunit.core.importer
                .ClassFileImporter()
                .withImportOption(ImportOption.DoNotIncludeTests())
                .importPackages("com.traid")
        assertFailsWith<AssertionError> {
            noOtherContexts("com.traid.judgment.infra..", OTHER_CONTEXTS - "judgment").check(classes)
        }
    }

    private fun noOtherContexts(
        thatPackage: String,
        forbidden: List<String> = OTHER_CONTEXTS,
    ): ArchRule =
        noClasses()
            .that()
            .resideInAPackage(thatPackage)
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(*forbidden.map { "com.traid.$it.." }.toTypedArray())

    private companion object {
        val OTHER_CONTEXTS = listOf("market", "news", "judgment", "insight", "evaluation", "account", "agent")
    }
}
