package com.traid.market.query

import com.traid.common.Market
import com.traid.common.SessionStatus
import com.traid.common.Symbol
import java.time.Instant
import java.time.LocalDate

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
    val sessionStatus: String,
    val sessionLabel: String,
    val sectors: List<HeatmapSectorView>,
)

interface HeatmapQuery {
    fun heatmap(index: String): HeatmapView?
}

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

/** 엔진의 `trading_index_member_v`와 같은 출처다. */
data class IndexMemberView(
    val indexId: String,
    val market: Market,
    val symbol: Symbol,
    val name: String,
)

interface IndexConstituentQuery {
    fun find(index: String): ConstituentSetView?

    fun tradableMembers(): List<IndexMemberView> = emptyList()
}

data class QuoteSnapshot(
    val changeRates: Map<Symbol, Double>,
    val sessionStatus: SessionStatus,
    val asOf: Instant?,
)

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
