package com.traid.trading.command.domain

import java.math.BigDecimal
import java.math.RoundingMode

/** 통과 기준 한 항목 (ADR-0016). */
data class GoLiveCriterion(
    val id: String,
    val title: String,
    val current: BigDecimal?,
    val target: BigDecimal?,
    val unit: String,
    val met: Boolean,
    val note: String,
    /**
     * 통과에 필요한 항목인가. 조건 2는 매매에 켠 뉴스 기반 진입 경로마다다(ADR-0016 변경, ADR-0021 11절): 꺼진 경로의 기준은 비교용으로 보이지만
     * 통과를 막지 않는다.
     */
    val required: Boolean = true,
)

/** 매매에 켠 뉴스 기반 진입 경로. 규칙 파일을 읽지 못하면 둘 다 켜진 것으로 본다(fail closed). */
data class NewsPaths(
    val judgment: Boolean,
    val opinion: Boolean,
) {
    companion object {
        val BOTH = NewsPaths(judgment = true, opinion = true)
    }
}

/** 의견 경로의 채점된 buy 의견 표본(조건 2b). 수익률은 소수 비율이다. */
data class OpinionSampleFacts(
    val modelId: String,
    val promptVersion: String,
    val scored: Int,
    val meanNetExcess5d: BigDecimal?,
    val ci95LowerNetExcess5d: BigDecimal?,
    val distinctSymbols: Int,
    val distinctDays: Int,
)

/** 판정 모델 확인 관문의 진행(없으면 시작 전). */
data class ModelCheckFacts(
    val labeledKr: Int,
    val labeledUs: Int,
    val targetPerMarket: Int,
    val done: Boolean,
)

/** 주 판정자의 채점된 판정 표본. 수익률은 소수 비율(0.01 = 1%)이다. */
data class JudgmentSampleFacts(
    val modelId: String,
    val scored: Int,
    val meanNetExcess5d: BigDecimal?,
    val ci95LowerNetExcess5d: BigDecimal?,
    val distinctSymbols: Int,
    val distinctDays: Int,
    val costKrPct: BigDecimal,
    val costUsPct: BigDecimal,
)

data class PaperFacts(
    val paperDays: Long,
    val firstOrder: String?,
    val ordersTotal: Int,
    val closedTrades: Int,
    val netPnlKrw: BigDecimal,
    val ordersWithoutRecord: Int,
    /** 환율을 몰라서 원화로 확정하지 못한 체결 수. 0보다 크면 순손익을 믿을 수 없다. */
    val pendingFxSettlements: Int,
)

/**
 * 실거래 통과 기준(ADR-0016)의 판단. 순수 함수다. 기준 숫자와 "채웠다"의 정의는 여기에만 있고, infra는 숫자만 모은다.
 * 사람이 확인하는 항목(비상 정지 훈련, 증권사 쪽 보호 주문, 사용자가 직접 켜기)은 늘 채우지 못한 것으로 둔다.
 * 기준을 바꾸려면 새 ADR로 이유를 남긴다. 이 값을 낮춰서 통과시키지 않는다.
 */
object GoLiveGate {
    val MIN_PROBABILITY: BigDecimal = BigDecimal("0.8")
    const val TARGET_JUDGMENTS = 300
    const val TARGET_PAPER_DAYS = 28
    const val TARGET_TRADES = 30
    private const val PCT_SCALE = 3

    fun evaluate(
        modelCheck: ModelCheckFacts?,
        sample: JudgmentSampleFacts,
        paper: PaperFacts,
        /** 의견 경로의 표본. 읽지 못했으면 null(0건으로 본다). */
        opinion: OpinionSampleFacts? = null,
        /** 매매에 켠 뉴스 기반 진입 경로. 기본은 판정 경로만(이 ADR 전과 같다). */
        paths: NewsPaths = NewsPaths(judgment = true, opinion = false),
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

        // 조건 2a: 판정 경로(entry.judgment_sma). 꺼져 있으면 비교용으로만 보인다.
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
        out += manual("user_switch", "사용자의 실거래 전환", "사용자가 직접 켜야 합니다. 이 코드에는 실거래 모드가 없습니다")
        return out
    }

    /** 통과 = 필요한 항목을 모두 채움. 꺼진 경로의 항목(required = false)은 막지 않는다. */
    fun allMet(criteria: List<GoLiveCriterion>): Boolean = criteria.filter { it.required }.all { it.met }

    /**
     * 조건 2b: 의견 경로(entry.opinion). 규칙 파일이 고정한 모델·프롬프트 버전의 채점된 buy 의견(확률 0.8 이상, 판단 보류·늦음 아님)이 300건 이상,
     * 비용을 뺀 5거래일 초과수익 평균 > 0, 95% 신뢰구간 하한 > 0. 프롬프트 버전이 바뀌면 처음부터 다시 센다. 숫자는 2a와 같고 낮추지 않는다.
     */
    private fun opinionCriteria(
        o: OpinionSampleFacts?,
        costs: JudgmentSampleFacts,
        paths: NewsPaths,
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

    private fun manual(
        id: String,
        title: String,
        note: String,
    ) = GoLiveCriterion(id, title, null, null, "manual", false, note)

    private fun BigDecimal.pct(): BigDecimal = multiply(BigDecimal(100)).setScale(PCT_SCALE, RoundingMode.HALF_UP)
}
