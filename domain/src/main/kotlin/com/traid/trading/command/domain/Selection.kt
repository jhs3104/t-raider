package com.traid.trading.command.domain

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/**
 * 종목 코드를 비교용 한 가지 모양으로 맞춘다. 판정의 종목과 지수 구성 종목은 출처가 달라서 모양이 다를 수 있다.
 * - 국내: 대문자, 한투 접두어 `A`(A005930) 제거, 숫자만이면 6자리로 0을 채운다.
 * - 미국: 대문자, 클래스 구분자 `-` `/` `_` 공백을 `.`으로 바꾼다(BRK-B, BRK/B -> BRK.B).
 * 코드 모양이 아니면 null이다.
 */
object SymbolForm {
    private val US_SEPARATORS = Regex("[-/_\\s]+")
    private const val KR_LENGTH = 6

    fun normalize(
        market: Market,
        raw: String,
    ): Symbol? {
        val text = raw.trim().uppercase()
        if (text.isEmpty()) return null
        val form =
            when (market) {
                Market.KR -> {
                    val body = if (text.length == KR_LENGTH + 1 && text.startsWith("A")) text.substring(1) else text
                    if (body.all { it.isDigit() } && body.length < KR_LENGTH) body.padStart(KR_LENGTH, '0') else body
                }
                Market.US -> text.replace(US_SEPARATORS, ".")
            }
        return runCatching { Symbol(form) }.getOrNull()
    }
}

/** 지수 구성 종목 한 줄. [symbol]은 [SymbolForm]으로 맞춘 모양이다. */
data class IndexMember(
    val indexId: String,
    val market: Market,
    val symbol: Symbol,
    val name: String,
    /** 지수 안의 비중(%). */
    val weight: Double,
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

/** 지금 알고 있는 지수 구성 종목. 시장마다(국내 코스피200, 미국 S&P500) 한 묶음이다. 나스닥100은 출처가 없어 없다. */
class IndexMembership(
    sets: List<IndexMemberSet>,
) {
    private val byMarket: Map<Market, List<IndexMemberSet>> = sets.groupBy { it.market }
    private val index: Map<Market, Map<Symbol, IndexMember>> =
        byMarket.mapValues { (_, list) -> list.flatMap { it.members }.associateBy { it.symbol } }

    fun member(
        market: Market,
        symbol: Symbol,
    ): IndexMember? = index[market]?.get(symbol)

    fun members(market: Market): List<IndexMember> = index[market]?.values?.toList().orEmpty()

    /** 구성 종목이 없거나 [maxAge]보다 낡으면 쓸 수 없다. 낡았는지는 가장 오래된 묶음 기준이다. */
    fun assess(
        market: Market,
        now: Instant,
        maxAge: Duration,
    ): MarketMembership {
        val sets = byMarket[market].orEmpty()
        val count = index[market]?.size ?: 0
        if (sets.isEmpty() || count == 0) {
            return MarketMembership(market, false, "index members of ${market.name} are missing", null, 0)
        }
        val oldest = sets.minOf { it.refreshedAt }
        if (Duration.between(oldest, now) > maxAge) {
            return MarketMembership(
                market,
                false,
                "index members of ${market.name} are older than ${maxAge.toDays()} days (refreshed $oldest)",
                oldest,
                count,
            )
        }
        return MarketMembership(market, true, null, oldest, count)
    }

    companion object {
        val EMPTY = IndexMembership(emptyList())
    }
}

/** 지수 구성 종목을 읽는 포트. 읽지 못하면 예외를 던진다(읽는 쪽이 "없음"으로 본다). */
fun interface IndexMembershipSource {
    fun read(): IndexMembership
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
)

/** 탈락 사유 이름. 상태와 화면이 같은 이름을 쓴다. */
object Rejection {
    const val NOT_INDEX_MEMBER = "not_index_member"
    const val MEMBERSHIP_UNUSABLE = "membership_missing_or_stale"
    const val OVER_CAP = "over_candidate_cap"
    const val NO_QUOTE = "no_quote"
    const val STALE_QUOTE = "stale_quote"
    const val NOT_ABOVE_SMA = "not_above_sma"
    const val SHORT_HISTORY = "short_price_history"
    const val ALREADY_HELD_OR_OPEN = "held_or_order_open"
    const val JUDGMENT_USED = "judgment_already_used"
    const val NO_FX = "no_exchange_rate"
    const val TOO_SMALL = "quantity_below_one"
    const val MARKET_MISMATCH = "market_mismatch"
    const val NOT_CANDIDATE = "not_a_candidate"
    const val MARKET_CLOSED = "market_closed"
    const val ENTRIES_BLOCKED = "entries_blocked"
    const val LIMIT_PREFIX = "limit:"
    const val BROKER_REJECTED = "broker_rejected"
}

/**
 * 진입 후보를 정한다 (ADR-0018 보강 5). 입력만 보고 정하는 순수 함수라서 운영 엔진과 백테스트가 같은 코드를 쓴다.
 * AI는 판정(재료)만 주고, 어느 종목을 살 수 있는지는 여기 규칙이 정한다 (ADR-0005).
 * 후보 = 주 판정자의 진입 조건 판정이 시점 기준 기간 안에 있는 종목 중 지금 지수 구성 종목인 것, 확률이 높은 순으로 상한까지.
 * 보유 종목의 청산과 보호 주문은 후보와 무관하다.
 */
object CandidateSelector {
    private val JUDGMENT_ORDER: Comparator<JudgmentInput> =
        compareByDescending<JudgmentInput> { it.probability }
            .thenByDescending { it.decidedAt }
            .thenBy { it.id }

    fun select(
        rules: RuleSet,
        judgments: List<JudgmentInput>,
        membership: IndexMembership,
        now: Instant,
        /** 지금 정규장인 시장. 닫힌 시장의 종목은 후보 상한을 차지하지 않는다. */
        open: Set<Market> = Market.entries.toSet(),
    ): EntrySelection {
        val normalized = normalize(judgments)
        val markets = assessAll(rules, membership, now)
        val best = qualified(rules, normalized, now)
        val rejections = linkedMapOf<String, Int>()

        fun reject(reason: String) {
            rejections[reason] = (rejections[reason] ?: 0) + 1
        }
        val passed = mutableListOf<Pair<JudgmentInput, IndexMember>>()
        for (j in best) {
            if (j.market !in open) {
                reject(Rejection.MARKET_CLOSED)
                continue
            }
            if (markets.first { it.market == j.market }.usable.not()) {
                reject(Rejection.MEMBERSHIP_UNUSABLE)
                continue
            }
            val member = membership.member(j.market, j.symbol)
            if (member == null) reject(Rejection.NOT_INDEX_MEMBER) else passed += j to member
        }
        val ordered = passed.sortedWith { a, b -> JUDGMENT_ORDER.compare(a.first, b.first) }
        val kept = ordered.take(rules.selection.maxCandidates)
        repeat(ordered.size - kept.size) { reject(Rejection.OVER_CAP) }
        val candidates = kept.map { (j, m) -> EntryCandidate(m.symbol, j.market, m.name, j.id, j.probability, j.decidedAt) }
        return EntrySelection(candidates, normalized, markets, best.size, passed.size, rejections)
    }

    /** 관심 종목 범위(처음 규칙). 후보는 관심 종목에 있는 종목 전부이고 상한이 없다. */
    fun selectWatchlist(
        rules: RuleSet,
        judgments: List<JudgmentInput>,
        watchlist: Collection<Instrument>,
        now: Instant,
        open: Set<Market> = Market.entries.toSet(),
    ): EntrySelection {
        val normalized = normalize(judgments)
        val best = qualified(rules, normalized, now)
        val listed = watchlist.map { it.market to (SymbolForm.normalize(it.market, it.symbol.value) ?: it.symbol) }.toSet()
        val inList = best.filter { (it.market to it.symbol) in listed }
        val rejections = linkedMapOf<String, Int>()
        if (best.size > inList.size) rejections[Rejection.NOT_CANDIDATE] = best.size - inList.size
        val closed = inList.count { it.market !in open }
        if (closed > 0) rejections[Rejection.MARKET_CLOSED] = closed
        val candidates =
            watchlist
                .filter { it.market in open }
                .sortedBy { it.symbol.value }
                .map { EntryCandidate(it.symbol, it.market, it.name, null, null, null) }
        return EntrySelection(candidates, normalized, emptyList(), best.size, inList.size, rejections)
    }

    /** 판정의 종목 코드를 [SymbolForm]으로 맞춘다. 코드 모양이 아닌 판정은 버린다. */
    fun normalize(judgments: List<JudgmentInput>): List<JudgmentInput> =
        judgments.mapNotNull { j ->
            SymbolForm.normalize(j.market, j.symbol.value)?.let { if (it == j.symbol) j else j.copy(symbol = it) }
        }

    /** 진입 조건을 채운 판정(종목마다 가장 좋은 것 하나). 매매 가능 판정 + 호재 + 진입 확률 이상. */
    fun qualified(
        rules: RuleSet,
        normalized: List<JudgmentInput>,
        now: Instant,
    ): List<JudgmentInput> =
        RuleEvaluator
            .usableJudgments(rules, RuleInputs(normalized), now)
            .filter { it.direction == JudgmentDirection.POSITIVE && it.probability >= rules.entry.minProbability }
            .groupBy { it.market to it.symbol }
            .values
            .map { list -> list.sortedWith(JUDGMENT_ORDER).first() }

    /**
     * 가격만 쓰는 백테스트: 판정이 없으므로 쓸 수 있는 시장마다 구성 종목 가운데 비중이 큰 것을 [limit]개까지(시장끼리 똑같이 나눠) 고른다.
     * 구성 종목은 오늘 기준이다(과거 시점의 구성이 아니다).
     */
    fun selectByWeight(
        rules: RuleSet,
        membership: IndexMembership,
        now: Instant,
        open: Set<Market> = Market.entries.toSet(),
        limit: Int = rules.selection.backtestMembers,
    ): EntrySelection {
        val markets = assessAll(rules, membership, now)
        // 두 지수의 비중은 서로 견줄 수 없으므로(S&P500은 SPY, 코스피200은 시가총액 몫) 시장마다 몫을 똑같이 나눈다.
        val usable = markets.filter { it.usable && it.market in open }
        val share = if (usable.isEmpty()) 0 else maxOf(1, limit / usable.size)
        val picked =
            usable
                .flatMap { m ->
                    membership
                        .members(m.market)
                        .sortedWith(compareByDescending<IndexMember> { it.weight }.thenBy { it.symbol.value })
                        .take(share)
                }.take(limit)
        val candidates = picked.map { EntryCandidate(it.symbol, it.market, it.name, null, null, null) }
        return EntrySelection(candidates, emptyList(), markets, candidates.size, candidates.size, emptyMap())
    }

    private fun assessAll(
        rules: RuleSet,
        membership: IndexMembership,
        now: Instant,
    ) = Market.entries.map { membership.assess(it, now, rules.selection.membershipMaxAge) }
}

/** 후보를 고르는 옵션. 같은 규칙 파일에서 읽으므로 engine과 백테스트가 같은 값을 쓴다. */
data class SelectionOptions(
    /** 한 순환에 시세를 보는 후보의 상한(확률이 높은 순). */
    val maxCandidates: Int = 10,
    /** 구성 종목을 마지막으로 받은 뒤 이 기간이 지나면 신규 진입을 하지 않는다. 갱신은 주 1회다. */
    val membershipMaxAge: Duration = Duration.ofDays(14),
    /** 가격만 쓰는 백테스트가 비중 순으로 고르는 구성 종목 수. */
    val backtestMembers: Int = 30,
) {
    init {
        require(maxCandidates in 1..MAX) { "selection.maxCandidates must be in 1..$MAX" }
        require(!membershipMaxAge.isNegative && !membershipMaxAge.isZero) { "selection.membershipMaxAge" }
        require(backtestMembers in 1..BACKTEST_MAX) { "selection.backtestMembers must be in 1..$BACKTEST_MAX" }
    }

    companion object {
        const val MAX = 50
        const val BACKTEST_MAX = 30
    }
}
