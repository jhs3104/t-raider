package com.traid.trading.infra

import com.traid.evaluation.query.GoLiveSampleQuery
import com.traid.evaluation.query.ModelCheckGateQuery
import com.traid.trading.query.GoLiveCriterionView
import com.traid.trading.query.GoLiveGateQuery
import com.traid.trading.query.GoLiveGateView
import com.traid.trading.query.TradingQuery
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.time.Duration

/**
 * 실거래 통과 기준(ADR-0016)의 진행. 데이터로 셀 수 있는 항목만 센다. 읽기 전용이고 기준을 바꾸지 않는다.
 * 사람이 확인해야 하는 항목(비상 정지 훈련, 증권사 쪽 보호 주문, 사용자가 직접 켜기)은 항상 met=false다.
 * 모의 체결은 실제보다 낙관적이므로 모든 항목을 채워도 실거래를 보장하지 않는다.
 */
class GoLiveGateService(
    private val modelCheck: ModelCheckGateQuery,
    private val samples: GoLiveSampleQuery,
    private val trading: TradingQuery,
    private val primaryModel: () -> String,
    private val costKrPct: () -> BigDecimal,
    private val costUsPct: () -> BigDecimal,
    private val clock: Clock,
) : GoLiveGateQuery {
    override fun gate(): GoLiveGateView {
        val criteria = mutableListOf<GoLiveCriterionView>()

        // 1. 판정 모델 확인 관문
        val check = runCatching { modelCheck.status() }.getOrNull()
        criteria +=
            if (check == null) {
                GoLiveCriterionView(
                    "model_check_gate",
                    "Judgment model check gate",
                    null,
                    null,
                    "labels",
                    false,
                    "not started (status unavailable)",
                )
            } else {
                val current = check.labeledKr + check.labeledUs
                val target = check.targetPerMarket * 2
                GoLiveCriterionView(
                    "model_check_gate",
                    "Judgment model check gate",
                    BigDecimal(current),
                    BigDecimal(target),
                    "labels",
                    check.done,
                    "KR ${check.labeledKr} / US ${check.labeledUs}, target ${check.targetPerMarket} per market" +
                        if (current == 0) " (not started)" else "",
                )
            }

        // 2. 판정 표본과 초과수익
        val model = primaryModel()
        val sample = runCatching { samples.primaryModelSample(model, MIN_PROBABILITY, costKrPct(), costUsPct()) }.getOrNull()
        val scored = sample?.scored ?: 0
        criteria +=
            GoLiveCriterionView(
                "judgment_sample_size",
                "Scored primary-model judgments (probability >= 0.8, not late, not backfill, actionable)",
                BigDecimal(scored),
                BigDecimal(TARGET_JUDGMENTS),
                "judgments",
                scored >= TARGET_JUDGMENTS,
                "model $model; ${sample?.distinctSymbols ?: 0} symbols on ${sample?.distinctDays ?: 0} days (watch for concentration)",
            )
        val mean = sample?.meanNetExcess5d
        criteria +=
            GoLiveCriterionView(
                "judgment_net_excess_mean",
                "Mean 5-day excess return after the cost assumption",
                mean?.pct(),
                BigDecimal.ZERO,
                "%",
                mean != null && mean.signum() > 0,
                "costs: KR ${costKrPct().toPlainString()}% / US ${costUsPct().toPlainString()}% round trip (assumption, check the fee table)",
            )
        val lower = sample?.ci95LowerNetExcess5d
        criteria +=
            GoLiveCriterionView(
                "judgment_net_excess_ci_lower",
                "Lower bound of the 95% confidence interval of that mean",
                lower?.pct(),
                BigDecimal.ZERO,
                "%",
                lower != null && lower.signum() > 0,
                if (lower == null) "needs at least 2 scored judgments" else "mean +- 1.96 standard errors",
            )

        // 3. 모의 운용
        val stats = trading.paperStats()
        val days = stats.firstOrderAt?.let { Duration.between(it, clock.instant()).toDays() } ?: 0L
        criteria +=
            GoLiveCriterionView(
                "paper_days",
                "Paper trading days since the first paper order",
                BigDecimal(days),
                BigDecimal(TARGET_PAPER_DAYS),
                "days",
                days >= TARGET_PAPER_DAYS,
                if (stats.firstOrderAt == null) "no paper order yet" else "first order ${stats.firstOrderAt}",
            )
        criteria +=
            GoLiveCriterionView(
                "paper_closed_trades",
                "Closed paper trades",
                BigDecimal(stats.closedTrades),
                BigDecimal(TARGET_TRADES),
                "trades",
                stats.closedTrades >= TARGET_TRADES,
                "paper fills are optimistic (no partial fills, no queue)",
            )
        criteria +=
            GoLiveCriterionView(
                "paper_net_pnl",
                "Paper net P&L after costs",
                stats.netPnlKrw.setScale(0, RoundingMode.HALF_UP),
                BigDecimal.ZERO,
                "KRW",
                stats.netPnlKrw.signum() > 0,
                "must be above 0",
            )
        criteria +=
            GoLiveCriterionView(
                "orders_without_record",
                "Orders without a recorded rule or input snapshot",
                BigDecimal(stats.ordersWithoutRecord),
                BigDecimal.ZERO,
                "orders",
                stats.ordersWithoutRecord == 0 && stats.ordersTotal > 0,
                "${stats.ordersTotal} orders in total; limits are enforced per order and recorded with it",
            )

        // 4~6. 사람이 확인한다
        criteria +=
            manual(
                "kill_switch_drill",
                "Kill switch drill on both paths (screen and engine local command)",
                "run the drill and record it; not automated",
            )
        criteria +=
            manual(
                "broker_protective_orders",
                "Broker-side protective orders survive a machine shutdown",
                "unconfirmed (ADR-0016 condition 5, needs verification with Toss)",
            )
        criteria += manual("user_switch", "The user turns live trading on by hand", "never automatic; there is no live mode in this code")

        return GoLiveGateView(criteria, criteria.all { it.met })
    }

    private fun manual(
        id: String,
        title: String,
        note: String,
    ) = GoLiveCriterionView(id, title, null, null, "manual", false, note)

    private fun BigDecimal.pct(): BigDecimal = multiply(BigDecimal(100)).setScale(PCT_SCALE, RoundingMode.HALF_UP)

    private companion object {
        val MIN_PROBABILITY = BigDecimal("0.8")
        const val TARGET_JUDGMENTS = 300
        const val TARGET_PAPER_DAYS = 28
        const val TARGET_TRADES = 30
        const val PCT_SCALE = 3
    }
}
