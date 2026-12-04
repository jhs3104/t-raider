package com.traid.build.evals

import org.gradle.api.GradleException
import java.time.LocalDate

/** evalCheck의 실패 문구와 evalReport의 evals/runs/(날짜)-report.md 내용(ADR-0036). */
object EvalReport {
    /** 기계가 볼 수 있는 실패가 없으면 null. 케이스가 하나도 없어도 실패다. */
    fun failureMessage(results: List<CaseResult>): String? {
        if (results.isEmpty()) return "evalCheck: no cases under ${EvalChecker.CASES_DIR}/"
        val failed = results.filter { it.failures.isNotEmpty() }
        if (failed.isEmpty()) return null
        return buildString {
            appendLine("evalCheck: ${failed.size} of ${results.size} cases failed (ADR-0036)")
            for (r in failed) {
                appendLine("  ${r.id} (${r.file})")
                for (f in r.failures) appendLine("    - $f")
            }
        }.trimEnd()
    }

    /** evalCheck가 빌드를 멈추는 곳. 실패가 있으면 GradleException, 없으면 요약 한 줄. */
    fun enforce(results: List<CaseResult>): String {
        failureMessage(results)?.let { throw GradleException(it) }
        return summary(results)
    }

    fun summary(results: List<CaseResult>): String {
        val design = results.count { it.status == "design: reviewer" }
        val pending = results.count { it.isPending }
        return "evalCheck: ${results.size} cases, ${results.count { it.status == "pass" }} pass, " +
            "$design design cases left to design-conformance-reviewer, $pending pending"
    }

    private val CaseResult.isPending: Boolean get() = failures.isEmpty() && kind == "design" && pending != null

    fun markdown(
        results: List<CaseResult>,
        date: LocalDate,
    ): String =
        buildString {
            appendLine("# evals 실행 요약 $date")
            appendLine()
            appendLine("`./gradlew evalReport`가 썼다(ADR-0036). `design` 케이스는 기계가 형식만 보고, `pending`이 아닌 것의 통과·실패는 `design-conformance-reviewer`의 보고를 아래 \"검토자 결과\"에 적는다.")
            appendLine()
            appendLine("## ADR별")
            appendLine()
            appendLine("| ADR | 케이스 | test | static | design | pass | fail | design: reviewer | pending |")
            appendLine("|---|---|---|---|---|---|---|---|---|")
            for ((adr, rs) in results.groupBy { it.adr }.toSortedMap()) {
                val cells =
                    listOf(
                        rs.size,
                        rs.count { it.kind == "test" },
                        rs.count { it.kind == "static" },
                        rs.count { it.kind == "design" },
                        rs.count { it.status == "pass" },
                        rs.count { it.status == "fail" },
                        rs.count { it.status == "design: reviewer" },
                        rs.count { it.isPending },
                    )
                appendLine("| $adr | ${cells.joinToString(" | ")} |")
            }
            appendLine()
            appendLine("## 케이스")
            appendLine()
            appendLine("| id | kind | claim | 상태 |")
            appendLine("|---|---|---|---|")
            for (r in results.sortedBy { it.id }) {
                appendLine("| ${cell(r.id)} | ${cell(r.kind)} | ${cell(r.claim)} | ${r.status} |")
            }
            val pending = results.filter { it.isPending }.sortedBy { it.id }
            if (pending.isNotEmpty()) {
                appendLine()
                appendLine("## 남은 단계(pending)")
                appendLine()
                appendLine("아직 만들지 않은 단계의 design 케이스다. 채점하지 않고, 그 단계를 만드는 커밋에서 `pending`을 지우고 채점한다.")
                appendLine()
                appendLine("| id | 단계 | claim |")
                appendLine("|---|---|---|")
                for (r in pending) appendLine("| ${cell(r.id)} | ${cell(r.pending!!)} | ${cell(r.claim)} |")
            }
            val failed = results.filter { it.failures.isNotEmpty() }
            if (failed.isNotEmpty()) {
                appendLine()
                appendLine("## 실패 이유")
                appendLine()
                for (r in failed) {
                    appendLine("- ${r.id} (`${r.file}`)")
                    for (f in r.failures) appendLine("  - ${cell(f)}")
                }
            }
            appendLine()
            appendLine("## 검토자 결과")
            appendLine()
            appendLine("(단계 끝의 `design-conformance-reviewer` 보고를 메인 세션이 여기에 적는다.)")
        }

    private fun cell(s: String): String = s.replace("\r", "").replace("\n", " ").replace("|", "\\|")
}
