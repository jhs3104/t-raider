import com.traid.build.evals.EvalChecker
import com.traid.build.evals.EvalReport
import io.spring.gradle.dependencymanagement.dsl.DependencyManagementExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.plugin.getKotlinPluginVersion
import org.springframework.boot.gradle.plugin.SpringBootPlugin

// 모든 모듈이 같이 쓰는 설정. 모듈별 의존성은 각 모듈의 build.gradle.kts에 있다.
plugins {
    kotlin("jvm") version "2.3.21" apply false
    kotlin("plugin.spring") version "2.3.21" apply false
    kotlin("plugin.jpa") version "2.3.21" apply false
    id("org.springframework.boot") version "4.1.2" apply false
    id("io.spring.dependency-management") version "1.1.7" apply false
    id("org.jlleitschuh.gradle.ktlint") version "14.0.1" apply false
}

subprojects {
    apply(plugin = "java-library")
    apply(plugin = "org.jetbrains.kotlin.jvm")
    apply(plugin = "org.jlleitschuh.gradle.ktlint")
    // 버전 관리만 한다(Spring Boot BOM). 의존성을 더하지는 않는다. domain의 실행 classpath는 Kotlin 표준 라이브러리뿐이다.
    apply(plugin = "io.spring.dependency-management")

    group = "com.traid"
    version = "0.0.1-SNAPSHOT"

    repositories {
        mavenCentral()
    }

    extra["kotlin.version"] = getKotlinPluginVersion()
    configure<DependencyManagementExtension> {
        imports { mavenBom(SpringBootPlugin.BOM_COORDINATES) }
    }

    configure<JavaPluginExtension> {
        toolchain {
            languageVersion = JavaLanguageVersion.of(21)
        }
    }

    configure<KotlinJvmProjectExtension> {
        compilerOptions {
            freeCompilerArgs.addAll("-Xjsr305=strict", "-Xannotation-default-target=param-property")
        }
    }

    dependencies {
        "testImplementation"("org.jetbrains.kotlin:kotlin-test-junit5")
        "testRuntimeOnly"("org.junit.platform:junit-platform-launcher")
    }

    tasks.withType<Test> {
        useJUnitPlatform()
    }
}

// 설계가 약속한 것을 evals/cases의 케이스로 확인한다(ADR-0036). 검사기는 buildSrc에 있다.
val repoRoot: File = rootDir

val evalCheck =
    tasks.register("evalCheck") {
        group = "verification"
        description = "Checks evals/cases: format, named tests exist, static facts hold (ADR-0036)."
        doLast {
            logger.lifecycle(EvalReport.enforce(EvalChecker(repoRoot.toPath()).run()))
        }
    }

tasks.register("check") {
    group = "verification"
    description = "Runs evalCheck. Each module's check runs on its own; the checker's tests run whenever buildSrc is built."
    dependsOn(evalCheck)
}

tasks.register("evalReport") {
    group = "verification"
    description = "Writes evals/runs/<date>-report.md with every case's status (ADR-0036). Not part of check."
    doLast {
        val results = EvalChecker(repoRoot.toPath()).run()
        val date = java.time.LocalDate.now()
        val out = repoRoot.resolve("evals/runs/$date-report.md")
        out.writeText(EvalReport.markdown(results, date))
        logger.lifecycle("${EvalReport.summary(results)}; wrote ${out.relativeTo(repoRoot)}")
        EvalReport.failureMessage(results)?.let { logger.warn(it) }
    }
}
