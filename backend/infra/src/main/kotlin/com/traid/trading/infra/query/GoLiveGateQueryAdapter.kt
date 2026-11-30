package com.traid.trading.infra.query

import com.traid.evaluation.query.GoLiveSampleQuery
import com.traid.evaluation.query.ModelCheckGateQuery
import com.traid.trading.command.domain.service.GoLiveGateService
import com.traid.trading.command.domain.vo.JudgmentSampleFacts
import com.traid.trading.command.domain.vo.ModelCheckFacts
import com.traid.trading.command.domain.vo.NewsPaths
import com.traid.trading.command.domain.vo.OpinionSampleFacts
import com.traid.trading.command.domain.vo.PaperFacts
import com.traid.trading.query.GoLiveCriterionView
import com.traid.trading.query.GoLiveGateQuery
import com.traid.trading.query.GoLiveGateView
import com.traid.trading.query.TradingQuery
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration

/**
 * 실거래 통과 기준(ADR-0016)의 진행. 숫자만 모아서 도메인의 [GoLiveGateService]에 넘기고, 판단(기준 숫자와 "채웠다"의 정의)은 도메인이 한다.
 * 읽기 전용이다.
 */
class GoLiveGateQueryAdapter(
    private val modelCheck: ModelCheckGateQuery,
    private val samples: GoLiveSampleQuery,
    private val trading: TradingQuery,
    private val primaryModel: () -> String,
    private val costKrPct: () -> BigDecimal,
    private val costUsPct: () -> BigDecimal,
    private val clock: Clock,
    /** 매매에 켠 뉴스 기반 진입 경로와 의견 경로가 고정한 모델·프롬프트 버전. 규칙 파일을 읽지 못하면 둘 다 켜진 것으로 본다. */
    private val newsPaths: () -> NewsPaths = { NewsPaths.BOTH },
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

        val stats = trading.paperStats()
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
        val paths = runCatching { newsPaths() }.getOrDefault(NewsPaths.BOTH)
        val criteria = GoLiveGateService.evaluate(check, sampleFacts, paper, opinion, paths)
        return GoLiveGateView(
            criteria.map { GoLiveCriterionView(it.id, it.title, it.current, it.target, it.unit, it.met, it.note, it.required) },
            GoLiveGateService.allMet(criteria),
        )
    }
}
