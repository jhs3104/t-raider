package com.traid.trading.infra.query

import com.traid.evaluation.query.GoLiveSampleQuery
import com.traid.evaluation.query.ModelCheckGateQuery
import com.traid.trading.command.domain.service.GoLiveGateService
import com.traid.trading.command.domain.vo.EntryPaths
import com.traid.trading.command.domain.vo.JudgmentSampleFacts
import com.traid.trading.command.domain.vo.ModelCheckFacts
import com.traid.trading.command.domain.vo.OpinionSampleFacts
import com.traid.trading.command.domain.vo.PaperFacts
import com.traid.trading.query.GoLiveCriterionView
import com.traid.trading.query.GoLiveGateQuery
import com.traid.trading.query.GoLiveGateView
import com.traid.trading.query.PaperBookView
import com.traid.trading.query.TradingQuery
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration

/** ADR-0016 통과 기준. 숫자만 모으고, 판단은 GoLiveGateService가 한다. */
class GoLiveGateQueryAdapter(
    private val modelCheck: ModelCheckGateQuery,
    private val samples: GoLiveSampleQuery,
    private val trading: TradingQuery,
    private val primaryModel: () -> String,
    private val costKrPct: () -> BigDecimal,
    private val costUsPct: () -> BigDecimal,
    private val clock: Clock,
    /** 규칙 파일을 읽지 못하면 모두 켜진 것으로 본다(fail closed). */
    private val entryPaths: () -> EntryPaths = { EntryPaths.ALL },
    private val opinionModel: () -> Pair<String, String>? = { null },
) : GoLiveGateQuery {
    override fun gate(): GoLiveGateView {
        val check =
            runCatching {
                modelCheck.status()
            }.getOrNull()?.let { ModelCheckFacts(it.labeledKr, it.labeledUs, it.targetPerMarket, it.done) }

        val model = primaryModel()
        val sample =
            runCatching {
                samples.primaryModelSample(
                    model,
                    GoLiveGateService.MIN_PROBABILITY,
                    costKrPct(),
                    costUsPct(),
                )
            }.getOrNull()
        val sampleFacts =
            JudgmentSampleFacts(
                modelId = model,
                scored = sample?.scored ?: 0,
                meanNetExcess5d = sample?.meanNetExcess5d,
                ci95LowerNetExcess5d = sample?.ci95LowerNetExcess5d,
                distinctSymbols = sample?.distinctSymbols ?: 0,
                distinctDays = sample?.distinctDays ?: 0,
                costKrPct = costKrPct(),
                costUsPct = costUsPct(),
            )

        // 실거래 통과 기준은 RULES 장부로만 잰다. TEAM 장부는 늘 미충족인 필수 항목(team_book_paper_only)으로만 나온다(ADR-0037).
        val stats = trading.paperStats(PaperBookView.RULES)
        val paper =
            PaperFacts(
                paperDays = stats.firstOrderAt?.let { Duration.between(it, clock.instant()).toDays() } ?: 0L,
                firstOrder = stats.firstOrderAt?.toString(),
                ordersTotal = stats.ordersTotal,
                closedTrades = stats.closedTrades,
                netPnlKrw = stats.netPnlKrw,
                ordersWithoutRecord = stats.ordersWithoutRecord,
                pendingFxSettlements = stats.pendingFxSettlements,
            )

        val pinned = runCatching { opinionModel() }.getOrNull()
        val opinion =
            pinned?.let { (modelId, promptVersion) ->
                val s =
                    runCatching {
                        samples.opinionSample(modelId, promptVersion, GoLiveGateService.MIN_PROBABILITY, costKrPct(), costUsPct())
                    }.getOrNull()
                OpinionSampleFacts(
                    modelId,
                    promptVersion,
                    s?.scored ?: 0,
                    s?.meanNetExcess5d,
                    s?.ci95LowerNetExcess5d,
                    s?.distinctSymbols ?: 0,
                    s?.distinctDays ?: 0,
                )
            }
        val paths = runCatching { entryPaths() }.getOrDefault(EntryPaths.ALL)
        val criteria = GoLiveGateService.evaluate(check, sampleFacts, paper, opinion, paths)
        return GoLiveGateView(
            criteria.map { GoLiveCriterionView(it.id, it.title, it.current, it.target, it.unit, it.met, it.note, it.required) },
            GoLiveGateService.allMet(criteria),
        )
    }
}
