package com.traid.judgment.command.application

import com.traid.account.query.AccountQuery
import com.traid.account.query.ChartDrawingQuery
import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.Symbol
import com.traid.common.zone
import com.traid.judgment.command.domain.entity.ChartJudgment
import com.traid.judgment.command.domain.repository.ChartJudgmentRepository
import com.traid.judgment.command.domain.vo.ThresholdPolicy
import com.traid.market.query.ListedStockQuery
import com.traid.market.query.MarketQuery
import com.traid.market.query.chartLevelsOf
import org.slf4j.LoggerFactory
import java.time.Clock
import java.util.UUID

sealed interface ChartJudgeResult {
    data class Created(
        val judgment: ChartJudgment,
    ) : ChartJudgeResult {
        val id: java.util.UUID get() = judgment.id
    }

    /** 같은 (종목, 기준 봉, 모델, 프롬프트 버전)이 이미 있다. */
    data class AlreadyJudged(
        val judgment: ChartJudgment,
    ) : ChartJudgeResult {
        val id: java.util.UUID get() = judgment.id
    }

    /** 모델이 설정되지 않았다. */
    data object Disabled : ChartJudgeResult

    /** 판정할 만큼 일봉이 없다. */
    data object NoData : ChartJudgeResult

    /** 모델이 응답하지 않았다. */
    data class Unreachable(
        val message: String,
    ) : ChartJudgeResult

    /** 모델 출력이 스키마를 어겨 버렸다. */
    data class Invalid(
        val message: String,
    ) : ChartJudgeResult
}

data class ChartJudgeReport(
    val created: Int,
    val alreadyJudged: Int,
    val failed: Int,
)

class JudgeChartUseCase(
    private val model: ChartJudgmentModel,
    private val market: MarketQuery,
    private val drawings: ChartDrawingQuery,
    private val listed: ListedStockQuery,
    private val account: AccountQuery,
    private val repository: ChartJudgmentRepository,
    private val json: JsonWriter,
    private val clock: Clock,
    /** 판정을 저장할 때 적용한 기준값과 판단 보류 여부를 함께 남긴다. */
    private val thresholds: ThresholdPolicy,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    val enabled: Boolean get() = model.enabled

    val modelId: String get() = model.modelId

    /** 일봉 최근 120개로 입력을 만들어 판정한다. 같은 기준 봉을 이미 판정했으면 모델을 부르지 않고 그 기록을 돌려준다. */
    fun judge(
        symbol: Symbol,
        mkt: Market,
    ): ChartJudgeResult {
        if (!model.enabled) return ChartJudgeResult.Disabled
        val candles = settledDailyCandles(symbol, mkt)
        if (candles.size < MIN_BARS) return ChartJudgeResult.NoData
        val asOf =
            candles
                .last()
                .time
                .atZone(mkt.zone())
                .toLocalDate()
        repository.find(symbol, asOf, model.modelId, model.promptVersion)?.let { return ChartJudgeResult.AlreadyJudged(it) }

        val levels = chartLevelsOf(candles, "1d")
        val snapshot = ChartSnapshot.build(symbol, mkt, candles, levels, drawings.drawings(symbol, "1d"))
        val snapshotJson = json.write(snapshot)
        val answer =
            try {
                model.judge(snapshotJson)
            } catch (e: ModelUnreachableException) {
                log.warn("Chart judgment skipped, model unreachable: {} {}", symbol, e.message)
                return ChartJudgeResult.Unreachable(e.message.orEmpty())
            } catch (e: InvalidModelOutputException) {
                // 스키마를 어긴 출력은 저장하지 않고 버린다. 기록은 로그로 남긴다.
                log.warn("Chart judgment discarded, invalid model output: {} {} {}", symbol, model.modelId, e.message)
                return ChartJudgeResult.Invalid(e.message.orEmpty())
            }
        val judgment =
            ChartJudgment(
                id = UUID.randomUUID(),
                symbol = symbol,
                market = mkt,
                exchange = runCatching { listed.exchangeOf(symbol, mkt) }.getOrNull(),
                interval = "1d",
                asOfBar = asOf,
                modelId = model.modelId,
                promptVersion = model.promptVersion,
                direction = answer.direction,
                probability = answer.probability,
                reasons = answer.reasons.take(MAX_REASONS),
                keyLevel = answer.keyLevel,
                inputSnapshot = snapshotJson,
                judgedAt = clock.instant(),
            ).decidedWith(thresholds)
        if (!repository.saveIfAbsent(judgment)) {
            return repository.find(symbol, asOf, model.modelId, model.promptVersion)?.let { ChartJudgeResult.AlreadyJudged(it) }
                ?: ChartJudgeResult.NoData
        }
        return ChartJudgeResult.Created(judgment)
    }

    /** 해당 시장의 관심·보유 종목을 판정한다. 모델이 응답하지 않으면 거기서 멈춘다. */
    fun judgeWatched(mkt: Market): ChartJudgeReport {
        if (!model.enabled) return ChartJudgeReport(0, 0, 0)
        val symbols =
            (
                account.watchlist().filter { it.market == mkt }.map { it.symbol } +
                    account.holdings().filter { it.market == mkt }.map { it.symbol }
            ).distinct()
        var created = 0
        var already = 0
        var failed = 0
        for (s in symbols) {
            when (val r = runCatching { judge(s, mkt) }.getOrElse { ChartJudgeResult.Invalid(it.message.orEmpty()) }) {
                is ChartJudgeResult.Created -> created++
                is ChartJudgeResult.AlreadyJudged -> already++
                is ChartJudgeResult.Unreachable -> return ChartJudgeReport(created, already, failed + 1)
                is ChartJudgeResult.Invalid -> failed++
                ChartJudgeResult.NoData, ChartJudgeResult.Disabled -> Unit
            }
        }
        return ChartJudgeReport(created, already, failed)
    }

    /** 오늘 장이 아직 끝나지 않았으면 오늘 봉은 확정 전이라 뺀다(평가가 종가 대 종가라서 기준 봉은 확정된 종가여야 한다). */
    private fun settledDailyCandles(
        symbol: Symbol,
        mkt: Market,
    ): List<com.traid.market.query.CandleView> {
        val candles = market.instrumentCandlePage(symbol, "1d", BARS).candles.sortedBy { it.time }
        val now = clock.instant()
        val today = MarketSessions.tradingDateOf(mkt, now)
        val closeAt = MarketSessions.regularSession(mkt, today).second
        val open = now.atZone(mkt.zone()).isBefore(closeAt)
        return candles.filter { !(open && it.time.atZone(mkt.zone()).toLocalDate() == today) }
    }

    companion object {
        const val BARS = 120
        const val MIN_BARS = 30
        const val MAX_REASONS = 3
    }
}
