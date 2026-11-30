package com.traid.architecture

import com.tngtech.archunit.core.domain.JavaClasses
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.core.importer.Location
import com.tngtech.archunit.junit.AnalyzeClasses
import com.tngtech.archunit.junit.ArchTest
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses

// 다른 모듈(domain, application, infra)의 클래스도 classpath의 jar에서 읽는다. 테스트와 testFixtures는 뺀다.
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

    // common·support는 컨텍스트가 아니라서 이 규칙의 대상에서 빠진다.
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

    // 여러 영역을 모으는 웹 공통 코드는 조회(query)만 읽는다. 상태를 바꾸는 유스케이스는 각 영역의 api가 부른다.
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

    // 영역의 api는 다른 영역의 api를 모른다. 같이 쓰는 것은 support.web에 둔다.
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

    // 주문이 증권사로 가는 길은 하나다. OrderGateway만 Broker.submit을 부른다(한도 검사와 비상 정지 확인을 거친다).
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

    // 에이전트는 주문을 정하지 않는다 (ADR-0005, 0021). agent는 trading의 command(규칙, 주문, 한도)와 토스 클라이언트를 모른다.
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

    private companion object {
        val CONTEXTS = listOf("market", "news", "judgment", "insight", "evaluation", "account", "trading", "agent")
    }
}

class DoNotIncludeTestFixtures : ImportOption {
    override fun includes(location: Location): Boolean = !location.contains("test-fixtures.jar") && !location.contains("/testFixtures/")
}
