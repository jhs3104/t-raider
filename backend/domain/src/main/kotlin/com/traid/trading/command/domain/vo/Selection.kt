package com.traid.trading.command.domain.vo

import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

data class IndexMember(
    val indexId: String,
    val market: Market,
    val symbol: Symbol,
    val name: String,
    /** 나스닥100은 비중 출처가 없어서 null이다. */
    val weight: Double?,
)

data class IndexMemberSet(
    val indexId: String,
    val market: Market,
    val refreshedAt: Instant,
    val asOf: LocalDate?,
    val members: List<IndexMember>,
)

data class MarketMembership(
    val market: Market,
    val usable: Boolean,
    val reason: String?,
    val refreshedAt: Instant?,
    val memberCount: Int,
)

class IndexMembership(
    private val sets: List<IndexMemberSet>,
) {
    private val byMarket: Map<Market, List<IndexMemberSet>> = sets.groupBy { it.market }
    private val index: Map<Market, Map<Symbol, IndexMember>> =
        byMarket.mapValues { (_, list) -> merge(list.flatMap { it.members }) }

    fun member(
        market: Market,
        symbol: Symbol,
    ): IndexMember? = index[market]?.get(symbol)

    fun members(market: Market): List<IndexMember> = index[market]?.values?.toList().orEmpty()

    /** 받은 시각이 now보다 늦은 묶음(시계가 어긋남)도 쓰지 않는다. */
    fun fresh(
        now: Instant,
        maxAge: Duration,
    ): IndexMembership = IndexMembership(sets.filter { usable(it, now, maxAge) })

    fun refreshedAt(at: Instant): IndexMembership = IndexMembership(sets.map { it.copy(refreshedAt = at) })

    fun assess(
        market: Market,
        now: Instant,
        maxAge: Duration,
    ): MarketMembership {
        val all = byMarket[market].orEmpty().filter { it.members.isNotEmpty() }
        if (all.isEmpty()) {
            return MarketMembership(market, false, "index members of ${market.name} are missing", null, 0)
        }
        val (good, bad) = all.partition { usable(it, now, maxAge) }
        val notes =
            bad.map {
                val why =
                    if (it.refreshedAt.isAfter(
                            now,
                        )
                    ) {
                        "refreshed in the future (${it.refreshedAt})"
                    } else {
                        "older than ${maxAge.toDays()} days (refreshed ${it.refreshedAt})"
                    }
                "${it.indexId} $why"
            }
        if (good.isEmpty()) {
            return MarketMembership(
                market,
                false,
                "index members of ${market.name}: ${notes.joinToString("; ")}",
                all.minOf { it.refreshedAt },
                0,
            )
        }
        val count =
            good
                .flatMap { it.members }
                .map { it.symbol }
                .toSet()
                .size
        return MarketMembership(
            market,
            true,
            notes.takeIf { it.isNotEmpty() }?.joinToString("; ", prefix = "not used: "),
            good.minOf { it.refreshedAt },
            count,
        )
    }

    private fun usable(
        set: IndexMemberSet,
        now: Instant,
        maxAge: Duration,
    ) = !set.refreshedAt.isAfter(now) && Duration.between(set.refreshedAt, now) <= maxAge

    companion object {
        val EMPTY = IndexMembership(emptyList())

        fun merge(members: List<IndexMember>): Map<Symbol, IndexMember> =
            members
                .sortedWith(compareBy<IndexMember>({ it.weight == null }, { it.indexId }))
                .groupBy { it.symbol }
                .mapValues { it.value.first() }
    }
}

data class EntryCandidate(
    val symbol: Symbol,
    val market: Market,
    val name: String,
    val judgmentId: String?,
    val probability: BigDecimal?,
    val decidedAt: Instant?,
)

data class EntrySelection(
    val candidates: List<EntryCandidate>,
    val judgments: List<JudgmentInput>,
    val markets: List<MarketMembership>,
    val qualified: Int,
    val passedMembership: Int,
    val rejections: Map<String, Int>,
    val breakouts: List<BreakoutHit> = emptyList(),
    val breakoutRejections: Map<String, Int> = emptyMap(),
    val opinions: List<OpinionInput> = emptyList(),
    val opinionRejections: Map<String, Int> = emptyMap(),
    /** 백테스트 전용이다. 운영 엔진에서는 늘 비어 있다(ADR-0024 2절). */
    val rebounds: List<ReboundHit> = emptyList(),
    val reboundRejections: Map<String, Int> = emptyMap(),
    /** 백테스트 전용이다. 운영 엔진에서는 늘 비어 있다(ADR-0033 2단계). */
    val pullbacks: List<PullbackHit> = emptyList(),
    val pullbackRejections: Map<String, Int> = emptyMap(),
)

data class SelectionOptions(
    val maxCandidates: Int = 10,
    /** 구성 종목 갱신이 주 1회라서 이 기간이 지나면 신규 진입을 하지 않는다. */
    val membershipMaxAge: Duration = Duration.ofDays(14),
    val backtestMembers: Int = 30,
) {
    init {
        require(maxCandidates in 1..MAX) { "selection.maxCandidates must be in 1..$MAX" }
        require(!membershipMaxAge.isNegative && !membershipMaxAge.isZero) { "selection.membershipMaxAge" }
        require(backtestMembers in 1..BACKTEST_MAX) { "selection.backtestMembers must be in 1..$BACKTEST_MAX" }
    }

    companion object {
        const val MAX = 50

        const val BACKTEST_MAX_PER_MARKET = 100

        const val BACKTEST_MAX = BACKTEST_MAX_PER_MARKET * 2
    }
}
