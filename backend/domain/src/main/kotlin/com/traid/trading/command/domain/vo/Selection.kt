package com.traid.trading.command.domain.vo

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.service.SymbolForm
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/** 지수 구성 종목 한 줄. [symbol]은 [SymbolForm]으로 맞춘 모양이다. */
data class IndexMember(
    val indexId: String,
    val market: Market,
    val symbol: Symbol,
    val name: String,
    /** 지수 안의 비중(%). 비중 출처가 없는 지수(나스닥100)는 null이다. */
    val weight: Double?,
)

/** 한 지수의 구성 종목과 그것을 마지막으로 받은 시각. */
data class IndexMemberSet(
    val indexId: String,
    val market: Market,
    val refreshedAt: Instant,
    val asOf: LocalDate?,
    val members: List<IndexMember>,
)

/** 한 시장의 구성 종목을 매매에 쓸 수 있는지. 쓸 수 없으면 [reason]에 이유가 있다. */
data class MarketMembership(
    val market: Market,
    val usable: Boolean,
    val reason: String?,
    val refreshedAt: Instant?,
    val memberCount: Int,
)

/**
 * 지금 알고 있는 지수 구성 종목. 시장마다 묶음(지수)이 여러 개일 수 있고, 그 시장의 구성 종목은 묶음의 합집합이다:
 * 국내 = 코스피200, 미국 = S&P500 + 나스닥100. 최신성은 묶음마다 따로 본다([fresh]): 낡은 나스닥100이 S&P500 종목을 막지 않고 그 반대도 같다.
 */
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

    /** [now] 기준으로 낡지 않은 묶음만 남긴다. 받은 시각이 [now]보다 늦은 묶음(시계가 어긋남)도 쓰지 않는다. */
    fun fresh(
        now: Instant,
        maxAge: Duration,
    ): IndexMembership = IndexMembership(sets.filter { usable(it, now, maxAge) })

    /** 모든 묶음의 받은 시각을 [at]으로 바꾼다. 과거 시점을 되돌려 보는 백테스트가 "그 시점에 받은 것"으로 쓴다. */
    fun refreshedAt(at: Instant): IndexMembership = IndexMembership(sets.map { it.copy(refreshedAt = at) })

    /**
     * 시장의 구성 종목을 쓸 수 있는지. 낡지 않은 묶음이 하나라도 있으면 쓸 수 있고, 낡거나 없는 묶음은 [MarketMembership.reason]에 남는다.
     * 쓸 수 있는 묶음이 없으면 쓸 수 없다(없음, 낡음, 받은 시각이 미래).
     */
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

        /**
         * 여러 지수에 모두 든 종목의 합치기 규칙(입력 순서와 상관없이 같은 결과): 비중이 있는 쪽을 먼저, 그다음 지수 ID 순으로 첫 번째를 쓴다.
         * 이름과 지수 ID와 비중이 모두 그 한 줄에서 온다.
         */
        fun merge(members: List<IndexMember>): Map<Symbol, IndexMember> =
            members
                .sortedWith(compareBy<IndexMember>({ it.weight == null }, { it.indexId }))
                .groupBy { it.symbol }
                .mapValues { it.value.first() }
    }
}

/** 진입 후보 한 종목. 판정 없이 고른 후보(가격만 쓰는 백테스트)는 판정 값이 null이다. */
data class EntryCandidate(
    val symbol: Symbol,
    val market: Market,
    val name: String,
    val judgmentId: String?,
    val probability: BigDecimal?,
    val decidedAt: Instant?,
)

/** 한 순환의 후보 선정 결과와 그 숫자. 상태 화면에 그대로 나간다. */
data class EntrySelection(
    val candidates: List<EntryCandidate>,
    /** 규칙에 넘길 판정. 종목 코드를 맞춘 모양이다. */
    val judgments: List<JudgmentInput>,
    val markets: List<MarketMembership>,
    /** 진입 조건을 채운 판정이 있는 종목 수. */
    val qualified: Int,
    /** 그 가운데 지수 구성 종목이고 구성 종목이 신선했던 종목 수. */
    val passedMembership: Int,
    /** 사유별 탈락 종목 수. */
    val rejections: Map<String, Int>,
    /** 후보로 합쳐진 돌파 신호(경로 B). 후보 목록의 뒷부분이다. */
    val breakouts: List<BreakoutHit> = emptyList(),
    /** 돌파 신호가 후보가 되지 못한 사유별 건수. */
    val breakoutRejections: Map<String, Int> = emptyMap(),
    /** 후보로 합쳐진 매수 의견(경로 C). 후보 목록의 맨 뒷부분이다. */
    val opinions: List<OpinionInput> = emptyList(),
    /** 매수 의견이 후보가 되지 못한 사유별 건수. */
    val opinionRejections: Map<String, Int> = emptyMap(),
    /** 후보로 합쳐진 반등 신호 (ADR-0024 2절, 백테스트 전용). 운영 엔진에서는 늘 비어 있다. */
    val rebounds: List<ReboundHit> = emptyList(),
    /** 반등 신호가 후보가 되지 못한 사유별 건수. */
    val reboundRejections: Map<String, Int> = emptyMap(),
)

/** 후보를 고르는 옵션. 같은 규칙 파일에서 읽으므로 engine과 백테스트가 같은 값을 쓴다. */
data class SelectionOptions(
    /** 한 순환에 시세를 보는 후보의 상한(확률이 높은 순). */
    val maxCandidates: Int = 10,
    /** 구성 종목을 마지막으로 받은 뒤 이 기간이 지나면 신규 진입을 하지 않는다. 갱신은 주 1회다. */
    val membershipMaxAge: Duration = Duration.ofDays(14),
    /** 가격만 쓰는 백테스트가 비중 순으로 고르는 구성 종목 수(합계, 시장마다 100개까지). 코드 기본값은 30이고 출고 파일이 200을 적는다. */
    val backtestMembers: Int = 30,
) {
    init {
        require(maxCandidates in 1..MAX) { "selection.maxCandidates must be in 1..$MAX" }
        require(!membershipMaxAge.isNegative && !membershipMaxAge.isZero) { "selection.membershipMaxAge" }
        require(backtestMembers in 1..BACKTEST_MAX) { "selection.backtestMembers must be in 1..$BACKTEST_MAX" }
    }

    companion object {
        const val MAX = 50

        /** 백테스트가 시장마다 고르는 구성 종목 수의 상한. */
        const val BACKTEST_MAX_PER_MARKET = 100

        /** 백테스트가 구성 종목으로 고르는 합계 상한(시장 둘). 한 곳에서만 정한다. */
        const val BACKTEST_MAX = BACKTEST_MAX_PER_MARKET * 2
    }
}
