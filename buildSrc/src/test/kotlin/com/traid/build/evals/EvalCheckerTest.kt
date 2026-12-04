package com.traid.build.evals

import org.gradle.api.GradleException
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EvalCheckerTest {
    @TempDir
    lateinit var root: Path

    private fun write(
        path: String,
        text: String,
    ) {
        val p = root.resolve(path)
        Files.createDirectories(p.parent)
        Files.writeString(p, text)
    }

    private fun repo() {
        write("docs/adr/0035-chart.md", "# 0035\n")
        write("docs/adr/0036-evals.md", "# 0036\n")
        write("evals/rubrics/design-conformance.md", "# rubric\n")
        write(
            "backend/infra/src/main/resources/trading-rules.yml",
            """
            version: "2026-12-04.1"
            exit:
              stopLossPct: -5
              negativeJudgmentMinProbability: null
              opinionSellMinProbability: 0.8
            breakout:
              enabled: true
              exitPolicy: LEVEL
            moodGate:
              paths: [entry.opinion]
            """.trimIndent(),
        )
        write(
            "backend/infra/src/test/kotlin/com/traid/trading/RulesTest.kt",
            "class RulesTest {\n    @Test\n    fun theShippedFileIsRead() {}\n\n    @Test\n    fun `a backticked name with spaces`() {}\n}\n",
        )
        write("backend/infra/src/main/kotlin/com/traid/support/toss/Guard.kt", "val forbidden = \"/x/orders\"\n")
        write("backend/infra/src/main/kotlin/com/traid/support/toss/Client.kt", "fun get() = 1\n")
    }

    private fun case(
        name: String,
        body: String,
        adr: String = "adr-0035",
    ) = write("evals/cases/$adr/$name.yml", body)

    private fun run() = EvalChecker(root).run()

    private fun failuresOf(id: String) = run().single { it.id == id }.failures

    @Test
    fun aWellFormedSetOfCasesPasses() {
        repo()
        case(
            "tests",
            """
            id: ADR-0035#tests
            claim: 출고 규칙을 읽는 테스트가 있다
            source: docs/adr/0035-chart.md
            kind: test
            check: [ "RulesTest.theShippedFileIsRead", "RulesTest.a backticked name with spaces" ]
            """.trimIndent(),
        )
        case(
            "rules",
            """
            id: ADR-0035#rules
            claim: 출고 규칙 값
            source: docs/adr/0035-chart.md
            kind: static
            check:
              - { type: rules, path: version, equals: "2026-12-04.1" }
              - { type: rules, path: exit.negativeJudgmentMinProbability, equals: null }
              - { type: rules, path: exit.opinionSellMinProbability, equals: 0.80 }
              - { type: rules, path: exit.stopLossPct, equals: -5 }
              - { type: rules, path: breakout.enabled, equals: true }
              - { type: rules, path: breakout.exitPolicy, equals: LEVEL }
              - { type: rules, path: moodGate.paths, equals: [entry.opinion] }
              - { type: forbidden, glob: "backend/**/src/main/**", text: "/x/orders", except: [ "backend/**/toss/Guard.kt" ] }
              - { type: exists, path: evals/rubrics }
            """.trimIndent(),
        )
        case(
            "design",
            """
            id: ADR-0035#design
            claim: 설계 판단
            source: docs/adr/0035-chart.md
            kind: design
            check: evals/rubrics/design-conformance.md
            """.trimIndent(),
        )

        val results = run()
        assertEquals(3, results.size)
        assertTrue(results.all { it.failures.isEmpty() }, results.toString())
        assertNull(EvalReport.failureMessage(results))
        assertEquals("design: reviewer", results.single { it.kind == "design" }.status)
        assertEquals("pass", results.single { it.kind == "test" }.status)
    }

    @Test
    fun aMissingTestMethodOrClassFails() {
        repo()
        case(
            "tests",
            """
            id: ADR-0035#tests
            claim: c
            source: docs/adr/0035-chart.md
            kind: test
            check: [ "RulesTest.renamedAway", "GoneTest.theShippedFileIsRead", "noDot" ]
            """.trimIndent(),
        )
        val failures = failuresOf("ADR-0035#tests")
        assertEquals(3, failures.size, failures.toString())
        assertTrue(failures[0].contains("RulesTest.renamedAway"), failures[0])
        assertTrue(failures[1].contains("GoneTest"), failures[1])
        assertTrue(failures[2].contains("noDot"), failures[2])
    }

    @Test
    fun aWrongOrMissingRulesValueFails() {
        repo()
        case(
            "rules",
            """
            id: ADR-0035#rules
            claim: c
            source: docs/adr/0035-chart.md
            kind: static
            check:
              - { type: rules, path: exit.negativeJudgmentMinProbability, equals: 0.8 }
              - { type: rules, path: exit.opinionSellMinProbability, equals: null }
              - { type: rules, path: breakout.enabled, equals: "true" }
              - { type: rules, path: exit.noSuchKey, equals: null }
              - { type: rules, path: exit.stopLossPct }
            """.trimIndent(),
        )
        val failures = failuresOf("ADR-0035#rules")
        assertEquals(5, failures.size, failures.toString())
        assertTrue(failures[0].contains("exit.negativeJudgmentMinProbability") && failures[0].contains("null"), failures[0])
        assertTrue(failures[1].contains("0.8"), failures[1])
        assertTrue(failures[3].contains("exit.noSuchKey"), failures[3])
        assertTrue(failures[4].contains("equals"), failures[4])
    }

    @Test
    fun forbiddenTextFailsOutsideTheExceptedFilesAndAnEmptyGlobFails() {
        repo()
        write("backend/app/src/main/kotlin/Leak.kt", "call(\"/x/orders\")\n")
        case(
            "forbidden",
            """
            id: ADR-0035#forbidden
            claim: c
            source: docs/adr/0035-chart.md
            kind: static
            check:
              - { type: forbidden, glob: "backend/**/src/main/**", text: "/x/orders", except: [ "backend/**/toss/Guard.kt" ] }
              - { type: forbidden, glob: "backend/*/src/nothing/**", text: "x" }
              - { type: exists, path: evals/nowhere }
            """.trimIndent(),
        )
        val failures = failuresOf("ADR-0035#forbidden")
        assertEquals(3, failures.size, failures.toString())
        assertTrue(failures[0].contains("backend/app/src/main/kotlin/Leak.kt"), failures[0])
        assertTrue(!failures[0].contains("Guard.kt"), failures[0])
        assertTrue(failures[1].contains("no files"), failures[1])
        assertTrue(failures[2].contains("evals/nowhere"), failures[2])
    }

    @Test
    fun onlyGradleOutputBuildFoldersAreSkipped() {
        repo()
        write("buildSrc/build.gradle.kts", "")
        write("buildSrc/src/test/kotlin/com/traid/build/evals/OwnTest.kt", "class OwnTest {\n    fun inABuildPackage() {}\n}\n")
        write("backend/infra/build.gradle.kts", "")
        write("backend/infra/build/src/main/kotlin/Generated.kt", "val p = \"/x/orders\"\n")
        case(
            "own",
            """
            id: ADR-0035#own
            claim: c
            source: docs/adr/0035-chart.md
            kind: test
            check: [ "OwnTest.inABuildPackage" ]
            """.trimIndent(),
        )
        case(
            "stale",
            """
            id: ADR-0035#stale
            claim: c
            source: docs/adr/0035-chart.md
            kind: static
            check:
              - { type: forbidden, glob: "backend/**/src/main/**", text: "/x/orders", except: [ "backend/**/toss/Guard.kt" ] }
            """.trimIndent(),
        )
        assertEquals(emptyList(), failuresOf("ADR-0035#own"))
        assertEquals(emptyList(), failuresOf("ADR-0035#stale"))
    }

    @Test
    fun aBadIdMissingFieldsUnknownKindAndMissingSourceFail() {
        repo()
        case("bad-id", "id: adr-35#X\nclaim: c\nsource: docs/adr/0035-chart.md\nkind: test\ncheck: [ \"RulesTest.theShippedFileIsRead\" ]\n")
        case("no-claim", "id: ADR-0035#no-claim\nsource: docs/adr/0035-chart.md\nkind: test\ncheck: [ \"RulesTest.theShippedFileIsRead\" ]\n")
        case("odd-kind", "id: ADR-0035#odd-kind\nclaim: c\nsource: docs/adr/0035-chart.md\nkind: manual\ncheck: x\n")
        case("no-source", "id: ADR-0035#no-source\nclaim: c\nsource: docs/adr/9999-none.md\nkind: design\ncheck: evals/rubrics/design-conformance.md\n")
        case("typo", "id: ADR-0035#typo\nclaim: c\nsource: docs/adr/0035-chart.md\nkind: design\ncheck: evals/rubrics/design-conformance.md\nrubirc: x\n")
        case("broken", "id: [unclosed\n")

        val results = run()
        assertTrue(results.single { it.file.endsWith("bad-id.yml") }.failures.any { "id" in it && "ADR-" in it })
        assertTrue(failuresOf("ADR-0035#no-claim").any { "claim" in it })
        assertTrue(failuresOf("ADR-0035#odd-kind").any { "manual" in it })
        assertTrue(failuresOf("ADR-0035#no-source").any { "docs/adr/9999-none.md" in it })
        assertTrue(failuresOf("ADR-0035#typo").any { "rubirc" in it })
        assertTrue(results.single { it.file.endsWith("broken.yml") }.failures.isNotEmpty())
    }

    @Test
    fun aDuplicateIdFailsInBothFiles() {
        repo()
        val body = "id: ADR-0035#same\nclaim: c\nsource: docs/adr/0035-chart.md\nkind: design\ncheck: evals/rubrics/design-conformance.md\n"
        case("one", body)
        case("two", body)
        val results = run().filter { it.id == "ADR-0035#same" }
        assertEquals(2, results.size)
        assertTrue(results.all { r -> r.failures.any { "duplicate" in it } }, results.toString())
    }

    @Test
    fun aCaseMustSitInItsAdrFolderAndPointAtItsOwnAdr() {
        repo()
        case("moved", "id: ADR-0036#moved\nclaim: c\nsource: docs/adr/0036-evals.md\nkind: design\ncheck: evals/rubrics/design-conformance.md\n")
        case(
            "other",
            "id: ADR-0035#other\nclaim: c\nsource: docs/adr/0036-evals.md\nkind: design\ncheck: evals/rubrics/design-conformance.md\n",
        )
        assertTrue(failuresOf("ADR-0036#moved").any { "adr-0036" in it })
        assertTrue(failuresOf("ADR-0035#other").any { "0036-evals.md" in it })
    }

    @Test
    fun aDesignCaseNeedsAnExistingRubricUnderTheRubricsFolder() {
        repo()
        write("docs/rubric.md", "x")
        case("missing", "id: ADR-0035#missing\nclaim: c\nsource: docs/adr/0035-chart.md\nkind: design\ncheck: evals/rubrics/nope.md\n")
        case("outside", "id: ADR-0035#outside\nclaim: c\nsource: docs/adr/0035-chart.md\nkind: design\ncheck: docs/rubric.md\n")
        assertTrue(failuresOf("ADR-0035#missing").any { "evals/rubrics/nope.md" in it })
        assertTrue(failuresOf("ADR-0035#outside").any { "evals/rubrics/" in it })
    }

    @Test
    fun everyFailureIsListedInOneMessageWithItsCaseId() {
        repo()
        case("a", "id: ADR-0035#a\nclaim: c\nsource: docs/adr/0035-chart.md\nkind: test\ncheck: [ \"RulesTest.gone\" ]\n")
        case(
            "b",
            "id: ADR-0035#b\nclaim: c\nsource: docs/adr/0035-chart.md\nkind: static\n" +
                "check:\n  - { type: rules, path: version, equals: \"old\" }\n",
        )
        val message = assertNotNull(EvalReport.failureMessage(run()))
        assertTrue("ADR-0035#a" in message && "RulesTest.gone" in message, message)
        assertTrue("ADR-0035#b" in message && "version" in message, message)
        assertTrue("2 of 2" in message, message)
    }

    @Test
    fun noCasesIsAFailure() {
        repo()
        assertNotNull(EvalReport.failureMessage(run()))
        assertFailsWith<GradleException> { EvalReport.enforce(run()) }
    }

    @Test
    fun anyFailureStopsTheBuildWithTheFullMessage() {
        repo()
        case("a", "id: ADR-0035#a\nclaim: c\nsource: docs/adr/0035-chart.md\nkind: test\ncheck: [ \"RulesTest.gone\" ]\n")
        case("b", "id: ADR-0035#b\nclaim: c\nsource: docs/adr/0035-chart.md\nkind: design\ncheck: evals/rubrics/design-conformance.md\n")
        val e = assertFailsWith<GradleException> { EvalReport.enforce(run()) }
        assertEquals(EvalReport.failureMessage(run()), e.message)
        assertTrue("ADR-0035#a" in e.message!! && "RulesTest.gone" in e.message!!, e.message)

        Files.delete(root.resolve("evals/cases/adr-0035/a.yml"))
        assertEquals(EvalReport.summary(run()), EvalReport.enforce(run()))
    }

    @Test
    fun pendingIsOnlyForDesignCasesAndIsCountedApartFromReviewerCases() {
        repo()
        val design = "claim: c\nsource: docs/adr/0035-chart.md\nkind: design\ncheck: evals/rubrics/design-conformance.md\n"
        case("later", "id: ADR-0035#later\n${design}pending: 3단계\n")
        case("now", "id: ADR-0035#now\n$design")
        case("empty", "id: ADR-0035#empty\n${design}pending: \"\"\n")
        case(
            "on-test",
            "id: ADR-0035#on-test\nclaim: c\nsource: docs/adr/0035-chart.md\nkind: test\n" +
                "check: [ \"RulesTest.theShippedFileIsRead\" ]\npending: 2단계\n",
        )
        val results = run()
        val later = results.single { it.id == "ADR-0035#later" }
        assertEquals(emptyList(), later.failures)
        assertEquals("3단계", later.pending)
        assertEquals("pending (3단계)", later.status)
        assertEquals("design: reviewer", results.single { it.id == "ADR-0035#now" }.status)
        assertTrue(failuresOf("ADR-0035#empty").any { "pending" in it })
        assertTrue(failuresOf("ADR-0035#on-test").any { "pending" in it && "design" in it })

        val passing = results.filter { it.failures.isEmpty() }
        assertTrue("1 pending" in EvalReport.summary(passing), EvalReport.summary(passing))
        assertTrue("1 design" in EvalReport.summary(passing), EvalReport.summary(passing))
        val report = EvalReport.markdown(passing, LocalDate.of(2026, 12, 4))
        assertTrue("| ADR-0035#later | design | c | pending (3단계) |" in report, report)
        assertTrue("| ADR-0035 | 2 | 0 | 0 | 2 | 0 | 0 | 1 | 1 |" in report, report)
        val section = report.substringAfter("## 남은 단계(pending)")
        assertTrue("ADR-0035#later" in section.substringBefore("## 검토자 결과"), report)
        assertTrue("ADR-0035#now" !in section.substringBefore("## 검토자 결과"), report)
    }

    @Test
    fun theReportListsEveryCaseAndCountsPerAdr() {
        repo()
        case("t", "id: ADR-0035#t\nclaim: 테스트가 있다\nsource: docs/adr/0035-chart.md\nkind: test\ncheck: [ \"RulesTest.gone\" ]\n")
        case("d", "id: ADR-0035#d\nclaim: 설계|판단\nsource: docs/adr/0035-chart.md\nkind: design\ncheck: evals/rubrics/design-conformance.md\n")
        case(
            "s",
            "id: ADR-0036#s\nclaim: 있다\nsource: docs/adr/0036-evals.md\nkind: static\ncheck:\n  - { type: exists, path: evals }\n",
            adr = "adr-0036",
        )
        val report = EvalReport.markdown(run(), LocalDate.of(2026, 12, 4))
        assertTrue("2026-12-04" in report, report)
        assertTrue("| ADR-0035#t | test | 테스트가 있다 | fail |" in report, report)
        assertTrue("| ADR-0035#d | design | 설계\\|판단 | design: reviewer |" in report, report)
        assertTrue("| ADR-0036#s | static | 있다 | pass |" in report, report)
        assertTrue("| ADR-0035 | 2 | 1 | 0 | 1 | 0 | 1 | 1 | 0 |" in report, report)
        assertTrue("| ADR-0036 | 1 | 0 | 1 | 0 | 1 | 0 | 0 | 0 |" in report, report)
        assertTrue("RulesTest.gone" in report, report)
    }
}
