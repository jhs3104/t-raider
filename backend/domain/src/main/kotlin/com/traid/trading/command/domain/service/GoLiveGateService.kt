package com.traid.trading.command.domain.service

import com.traid.trading.command.domain.vo.EntryPaths
import com.traid.trading.command.domain.vo.GoLiveCriterion
import com.traid.trading.command.domain.vo.JudgmentSampleFacts
import com.traid.trading.command.domain.vo.ModelCheckFacts
import com.traid.trading.command.domain.vo.OpinionSampleFacts
import com.traid.trading.command.domain.vo.PaperFacts
import java.math.BigDecimal
import java.math.RoundingMode

/** 실거래 통과 기준(ADR-0016). 사람이 확인하는 항목은 늘 채우지 못한 것으로 둔다. 기준을 낮춰서 통과시키지 않고, 바꾸려면 새 ADR을 쓴다. */
object GoLiveGateService {
    val MIN_PROBABILITY: BigDecimal = BigDecimal("0.8")
    const val TARGET_JUDGMENTS = 300
    const val TARGET_PAPER_DAYS = 28
    const val TARGET_TRADES = 30
    const val ENTRY_MEASUREMENT_PREFIX = "entry_measurement:"
    const val TEAM_BOOK_PAPER_ONLY = "team_book_paper_only"
    private const val PCT_SCALE = 3

    fun evaluate(
        modelCheck: ModelCheckFacts?,
        sample: JudgmentSampleFacts,
        paper: PaperFacts,
        /** 읽지 못했으면 null이고 0건으로 본다. */
        opinion: OpinionSampleFacts? = null,
        /** 기본값이 없다. 부르는 쪽이 규칙에서 정하고, 모르면 [EntryPaths.ALL]을 넘긴다. */
        paths: EntryPaths,
    ): List<GoLiveCriterion> {
        val out = mutableListOf<GoLiveCriterion>()

        out +=
            if (modelCheck == null) {
                GoLiveCriterion("model_check_gate", "판정 모델 확인 관문", null, null, "건", false, "아직 시작하지 않았습니다(진행 상태를 읽지 못함)")
            } else {
                val current = modelCheck.labeledKr + modelCheck.labeledUs
                GoLiveCriterion(
                    "model_check_gate",
                    "판정 모델 확인 관문",
                    BigDecimal(current),
                    BigDecimal(modelCheck.targetPerMarket * 2),
                    "건",
                    modelCheck.done,
                    "라벨 국내 ${modelCheck.labeledKr}건, 미국 ${modelCheck.labeledUs}건. 시장마다 ${modelCheck.targetPerMarket}건이 목표입니다" +
                        if (current == 0) " (아직 시작하지 않음)" else "",
                )
            }

        // 조건 2a: 판정 경로.
        val judgmentOff = if (paths.judgment) "" else " (판정 경로가 꺼져 있어 비교용입니다)"
        out +=
            GoLiveCriterion(
                "judgment_sample_size",
                "매매 가능 고확률 판정 수",
                BigDecimal(sample.scored),
                BigDecimal(TARGET_JUDGMENTS),
                "건",
                sample.scored >= TARGET_JUDGMENTS,
                "주 판정자 ${sample.modelId}의 채점된 판정 중 확률 0.8 이상, 늦은 판정·소급 아님, 매매 가능한 것. " +
                    "${sample.distinctSymbols}개 종목, ${sample.distinctDays}일에 걸쳐 있습니다(몰림에 주의)" + judgmentOff,
                required = paths.judgment,
            )
        val mean = sample.meanNetExcess5d
        out +=
            GoLiveCriterion(
                "judgment_net_excess_mean",
                "비용 뺀 5거래일 초과수익 평균",
                mean?.pct(),
                BigDecimal.ZERO,
                "%",
                mean != null && mean.signum() > 0,
                "비용 가정 왕복 국내 ${sample.costKrPct.toPlainString()}%, 미국 ${sample.costUsPct.toPlainString()}%를 뺐습니다(가정이니 수수료표로 확인). " +
                    (if (mean == null) "채점된 표본이 아직 없습니다" else "0보다 커야 합니다") + judgmentOff,
                required = paths.judgment,
            )
        val lower = sample.ci95LowerNetExcess5d
        out +=
            GoLiveCriterion(
                "judgment_net_excess_ci_lower",
                "그 평균의 95% 신뢰구간 하한",
                lower?.pct(),
                BigDecimal.ZERO,
                "%",
                lower != null && lower.signum() > 0,
                (if (lower == null) "채점된 판정이 2건 이상 있어야 계산됩니다" else "평균 - 표준오차 x 1.96. 0보다 커야 합니다") + judgmentOff,
                required = paths.judgment,
            )
        out += opinionCriteria(opinion, sample, paths)
        out += paths.measured.map(::entryMeasurement)

        val hasOrder = paper.firstOrder != null
        out +=
            GoLiveCriterion(
                "paper_days",
                "모의 운용 일수",
                if (hasOrder) BigDecimal(paper.paperDays) else null,
                BigDecimal(TARGET_PAPER_DAYS),
                "일",
                paper.paperDays >= TARGET_PAPER_DAYS,
                paper.firstOrder?.let { "첫 모의 주문 $it 부터 센 일수" } ?: "아직 모의 주문이 없습니다",
            )
        out +=
            GoLiveCriterion(
                "paper_closed_trades",
                "청산한 모의 거래 수",
                BigDecimal(paper.closedTrades),
                BigDecimal(TARGET_TRADES),
                "건",
                paper.closedTrades >= TARGET_TRADES,
                "모의 체결은 일부 체결과 대기열이 없어서 실제보다 낙관적입니다",
            )
        out +=
            GoLiveCriterion(
                "paper_net_pnl",
                "비용 뺀 모의 순손익",
                if (paper.closedTrades > 0) paper.netPnlKrw.setScale(0, RoundingMode.HALF_UP) else null,
                BigDecimal.ZERO,
                "원",
                paper.netPnlKrw.signum() > 0 && paper.pendingFxSettlements == 0,
                when {
                    paper.pendingFxSettlements > 0 ->
                        "환율을 몰라서 원화로 확정하지 못한 체결이 ${paper.pendingFxSettlements}건 있어 순손익을 확정할 수 없습니다"
                    paper.closedTrades > 0 -> "0보다 커야 합니다"
                    else -> "청산한 거래가 아직 없습니다"
                },
            )
        out +=
            GoLiveCriterion(
                "orders_without_record",
                "기록 없는 주문 수",
                if (paper.ordersTotal > 0) BigDecimal(paper.ordersWithoutRecord) else null,
                BigDecimal.ZERO,
                "건",
                paper.ordersWithoutRecord == 0 && paper.ordersTotal > 0,
                if (paper.ordersTotal > 0) {
                    "주문 ${paper.ordersTotal}건 중 규칙이나 입력 기록이 빈 주문. 한도는 주문마다 검사하고 그 상태를 함께 남깁니다"
                } else {
                    "아직 주문이 없습니다"
                },
            )

        out += manual("kill_switch_drill", "비상 정지 훈련", "화면과 엔진 로컬 명령 두 경로에서 직접 훈련하고 기록합니다. 자동으로 확인하지 않습니다")
        out += manual("broker_protective_orders", "증권사 보호 주문 유지 확인", "기계가 꺼져도 보호 주문이 토스에 남는지 아직 확인하지 못했습니다(ADR-0016 조건 5)")
        out += teamBookPaperOnly()
        out += manual("user_switch", "사용자의 실거래 전환", "사용자가 직접 켜야 합니다. 이 코드에는 실거래 모드가 없습니다")
        return out
    }

    fun allMet(criteria: List<GoLiveCriterion>): Boolean = criteria.filter { it.required }.all { it.met }

    /** 조건 2b: 의견 경로. 숫자는 2a와 같고 낮추지 않는다. 프롬프트 버전이 바뀌면 처음부터 다시 센다. */
    private fun opinionCriteria(
        o: OpinionSampleFacts?,
        costs: JudgmentSampleFacts,
        paths: EntryPaths,
    ): List<GoLiveCriterion> {
        val off = if (paths.opinion) "" else " (의견 경로가 꺼져 있어 비교용입니다)"
        val who = o?.let { "${it.modelId} ${it.promptVersion}" } ?: "의견 모델"
        val scored = o?.scored ?: 0
        val mean = o?.meanNetExcess5d
        val lower = o?.ci95LowerNetExcess5d
        return listOf(
            GoLiveCriterion(
                "opinion_sample_size",
                "채점된 고확률 매수 의견 수",
                BigDecimal(scored),
                BigDecimal(TARGET_JUDGMENTS),
                "건",
                scored >= TARGET_JUDGMENTS,
                "$who 의 채점된 buy 의견 중 확률 0.8 이상, 판단 보류·늦음 아닌 것. 프롬프트 버전이 바뀌면 처음부터 다시 셉니다. " +
                    "${o?.distinctSymbols ?: 0}개 종목, ${o?.distinctDays ?: 0}일에 걸쳐 있습니다" + off,
                required = paths.opinion,
            ),
            GoLiveCriterion(
                "opinion_net_excess_mean",
                "의견의 비용 뺀 5거래일 초과수익 평균",
                mean?.pct(),
                BigDecimal.ZERO,
                "%",
                mean != null && mean.signum() > 0,
                "비용 가정 왕복 국내 ${costs.costKrPct.toPlainString()}%, 미국 ${costs.costUsPct.toPlainString()}%를 뺐습니다. " +
                    (if (mean == null) "채점된 표본이 아직 없습니다" else "0보다 커야 합니다") + off,
                required = paths.opinion,
            ),
            GoLiveCriterion(
                "opinion_net_excess_ci_lower",
                "의견 평균의 95% 신뢰구간 하한",
                lower?.pct(),
                BigDecimal.ZERO,
                "%",
                lower != null && lower.signum() > 0,
                (if (lower == null) "채점된 의견이 2건 이상 있어야 계산됩니다" else "평균 - 표준오차 x 1.96. 0보다 커야 합니다") + off,
                required = paths.opinion,
            ),
        )
    }

    /**
     * ADR-0035 2b: 뉴스 경로 스위치와 상관없이 필수다. 측정 결과(신호 채점, 시작일을 옮기는 백테스트)와 이어지기 전에는 늘 미충족이다.
     * 이어 붙일 때도 기준은 ADR-0033·0034의 것을 그대로 쓴다.
     */
    private fun entryMeasurement(pathId: String) =
        GoLiveCriterion(
            ENTRY_MEASUREMENT_PREFIX + pathId,
            "진입 경로 측정 통과(ADR-0033·0034): $pathId",
            null,
            null,
            "측정",
            false,
            "켜진 진입 경로는 신호 채점과 시작일을 옮기는 백테스트의 기준을 넘어야 합니다. 측정 결과와 아직 이어지지 않아 늘 미충족으로 둡니다(ADR-0035)",
        )

    /**
     * ADR-0037: TEAM 장부는 모의 전용이다. 팀 결정이 켜졌든 꺼졌든 늘 미충족인 필수 항목으로 둔다.
     * 이 항목을 풀려면 새 ADR이 필요하다. 지금의 통과 기준(모의 일수, 청산 거래, 순손익)은 RULES 장부로만 잰다.
     */
    private fun teamBookPaperOnly() =
        GoLiveCriterion(
            TEAM_BOOK_PAPER_ONLY,
            "TEAM 장부는 모의 전용(ADR-0037)",
            null,
            null,
            "고정",
            false,
            "에이전트 팀이 정하는 TEAM 장부는 실거래로 옮기지 않습니다. 실거래 판단은 RULES 장부와 새 ADR로 하며, 이 항목은 늘 미충족입니다",
        )

    private fun manual(
        id: String,
        title: String,
        note: String,
    ) = GoLiveCriterion(id, title, null, null, "manual", false, note)

    private fun BigDecimal.pct(): BigDecimal = multiply(BigDecimal(100)).setScale(PCT_SCALE, RoundingMode.HALF_UP)
}
