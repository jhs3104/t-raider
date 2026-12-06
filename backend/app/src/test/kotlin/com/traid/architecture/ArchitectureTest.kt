package com.traid.architecture

import com.tngtech.archunit.core.domain.JavaClasses
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.core.importer.Location
import com.tngtech.archunit.junit.AnalyzeClasses
import com.tngtech.archunit.junit.ArchTest
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses

@AnalyzeClasses(
    packages = ["com.traid"],
    importOptions = [ImportOption.DoNotIncludeTests::class, DoNotIncludeTestFixtures::class],
)
class ArchitectureTest {
    @ArchTest
    fun domainDoesNotDependOnSpringOrJpa(classes: JavaClasses) {
        noClasses()
            .that()
            .resideInAPackage("..command.domain..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("org.springframework..", "jakarta.persistence..")
            .allowEmptyShould(true)
            .check(classes)
    }

    @ArchTest
    fun contextsDoNotReachIntoOtherContextsCommand(classes: JavaClasses) {
        CONTEXTS.forEach { context ->
            val otherCommandPackages =
                CONTEXTS.filter { it != context }.map { "com.traid.$it.command.." }
            noClasses()
                .that()
                .resideInAPackage("com.traid.$context..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(*otherCommandPackages.toTypedArray())
                .allowEmptyShould(true)
                .check(classes)
        }
    }

    @ArchTest
    fun webDoesNotDependOnCommandDomain(classes: JavaClasses) {
        noClasses()
            .that()
            .resideInAnyPackage("com.traid.support.web..", "..api..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("..command.domain..")
            .allowEmptyShould(true)
            .check(classes)
    }

    @ArchTest
    fun sharedWebDoesNotUseCommand(classes: JavaClasses) {
        noClasses()
            .that()
            .resideInAPackage("com.traid.support.web..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("..command..")
            .allowEmptyShould(true)
            .check(classes)
    }

    @ArchTest
    fun contextApiDoesNotUseOtherContextApi(classes: JavaClasses) {
        CONTEXTS.forEach { context ->
            noClasses()
                .that()
                .resideInAPackage("com.traid.$context.api..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(*CONTEXTS.filter { it != context }.map { "com.traid.$it.api.." }.toTypedArray())
                .allowEmptyShould(true)
                .check(classes)
        }
    }

    @ArchTest
    fun layersPointInward(classes: JavaClasses) {
        noClasses()
            .that()
            .resideInAPackage("..command.domain..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("..command.application..", "..infra..", "..api..", "..query..")
            .allowEmptyShould(true)
            .check(classes)
        noClasses()
            .that()
            .resideInAPackage("..command.application..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("..infra..", "..api..")
            .allowEmptyShould(true)
            .check(classes)
    }

    // Spring AI(임베딩·벡터 저장소·채팅)는 infra의 어댑터만 쓴다(ADR-0023, 0030). 모듈 의존으로도 막혀 있다.
    @ArchTest
    fun onlyInfraUsesSpringAi(classes: JavaClasses) {
        noClasses()
            .that()
            .resideInAnyPackage("..command.domain..", "..command.application..", "com.traid.*.query..", "com.traid.common..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("org.springframework.ai..")
            .allowEmptyShould(true)
            .check(classes)
    }

    // 주문이 증권사로 가는 길은 OrderGateway 하나다(한도 검사와 비상 정지 확인을 거친다).
    @ArchTest
    fun onlyOrderGatewayCallsBrokerSubmit(classes: JavaClasses) {
        noClasses()
            .that()
            .doNotHaveFullyQualifiedName("com.traid.trading.command.application.OrderGateway")
            .should()
            .callMethod(
                "com.traid.trading.command.application.Broker",
                "submit",
                "com.traid.trading.command.application.BrokerOrderRequest",
            ).allowEmptyShould(true)
            .check(classes)
    }

    // 에이전트는 주문을 정하지 않는다(ADR-0005, 0021).
    @ArchTest
    fun agentDoesNotReachTradingCommandOrToss(classes: JavaClasses) {
        noClasses()
            .that()
            .resideInAPackage("com.traid.agent..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("com.traid.trading.command..", "com.traid.support.toss..")
            .allowEmptyShould(false)
            .check(classes)
    }

    // 엔진은 팀 결정을 계약 뷰 trading_team_decision_v로만 읽는다(ADR-0037). trading은 agent의 어느 패키지도 모른다.
    @ArchTest
    fun tradingDoesNotImportAgent(classes: JavaClasses) {
        noClasses()
            .that()
            .resideInAPackage("com.traid.trading..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("com.traid.agent..")
            .allowEmptyShould(false)
            .check(classes)
    }

    private companion object {
        val CONTEXTS = listOf("market", "news", "judgment", "insight", "evaluation", "account", "trading", "agent")
    }
}

class DoNotIncludeTestFixtures : ImportOption {
    override fun includes(location: Location): Boolean = !location.contains("test-fixtures.jar") && !location.contains("/testFixtures/")
}
