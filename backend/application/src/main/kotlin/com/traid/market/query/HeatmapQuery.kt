package com.traid.market.query

import com.traid.common.Market
import com.traid.common.SessionStatus
import com.traid.common.Symbol
import java.time.Instant
import java.time.LocalDate

/** 히트맵 한 칸. changeRate는 소수 비율(0.012 = +1.2%)이고, 시세를 못 받았으면 null. */
data class HeatmapItemView(
    val symbol: String,
    val name: String,
    val weight: Double,
    val changeRate: Double?,
)

data class HeatmapSectorView(
    val name: String,
    val items: List<HeatmapItemView>,
)

data class HeatmapView(
    val index: String,
    val label: String,
    val asOf: Instant?,
    val source: String,
    /** OPEN, DAY_MARKET, CLOSED, PRE_OPEN, HOLIDAY 중 하나. */
    val sessionStatus: String,
    val sessionLabel: String,
    val sectors: List<HeatmapSectorView>,
)

/** 다른 영역과 화면에 내놓는 히트맵 조회. 모르는 지수는 null. */
interface HeatmapQuery {
    fun heatmap(index: String): HeatmapView?
}

/** 저장된 지수 구성 종목(조회용). market은 KR 또는 US. */
data class ConstituentSetView(
    val index: String,
    val label: String,
    val market: Market,
    val source: String,
    val asOf: LocalDate?,
    val refreshedAt: Instant,
    val items: List<ConstituentView>,
)

data class ConstituentView(
    val symbol: Symbol,
    val name: String,
    val sector: String,
    val weight: Double,
)

/** 지수 구성 종목 한 줄 (매매 대상 판단용). 엔진의 `trading_index_member_v`와 같은 출처(코스피200, S&P500, 나스닥100)다. */
data class IndexMemberView(
    val indexId: String,
    val market: Market,
    val symbol: Symbol,
    val name: String,
)

interface IndexConstituentQuery {
    fun find(index: String): ConstituentSetView?

    /**
     * 엔진이 신규 진입을 고를 수 있는 지수의 구성 종목 (ADR-0021 8절의 우선순위 등급). 묶음 줄(받은 시각)이 있는 지수만 낸다.
     * 기본 구현은 비어 있다(구성 종목을 모르면 그 등급의 종목은 없다).
     */
    fun tradableMembers(): List<IndexMemberView> = emptyList()
}

/** 구성 종목의 전일 대비 등락률(소수 비율)과 시장 상태. 받지 못한 종목은 changeRates에 없다. 키가 없으면 changeRates가 비어 있다. */
data class QuoteSnapshot(
    val changeRates: Map<Symbol, Double>,
    val sessionStatus: SessionStatus,
    val asOf: Instant?,
)

/** 외부로 나가는 포트: 종목들의 등락률을 모아서 받는다. */
fun interface HeatmapQuoteSource {
    fun quotes(
        market: Market,
        symbols: List<Symbol>,
    ): QuoteSnapshot
}

class HeatmapService(
    private val constituents: IndexConstituentQuery,
    private val quotes: HeatmapQuoteSource,
) : HeatmapQuery {
    override fun heatmap(index: String): HeatmapView? {
        val set = constituents.find(index) ?: return null
        val quote = quotes.quotes(set.market, set.items.map { it.symbol })
        val sectors =
            set.items
                .groupBy { it.sector }
                .map { (name, rows) ->
                    HeatmapSectorView(
                        name,
                        rows
                            .sortedByDescending { it.weight }
                            .map { HeatmapItemView(it.symbol.value, it.name, it.weight, quote.changeRates[it.symbol]) },
                    )
                }.sortedByDescending { s -> s.items.sumOf { it.weight } }
        return HeatmapView(
            index = set.index,
            label = set.label,
            asOf = quote.asOf ?: set.refreshedAt,
            source = set.source,
            sessionStatus = quote.sessionStatus.name,
            sessionLabel = quote.sessionStatus.label,
            sectors = sectors,
        )
    }
}
