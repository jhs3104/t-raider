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

    /**
     * 시장을 모르는 코드를 시장과 함께 맞춘다. 숫자만이면(앞의 0이 빠진 것까지) 국내, 아니면 [Market.inferFrom]이 정한다.
     * 한투 접두어(A005930)는 떼고 시장을 짐작한다. 코드 모양이 아니면 null이다.
     */
    fun parseAny(raw: String): Pair<Market, Symbol>? {
        val text = raw.trim().uppercase()
        if (text.isEmpty()) return null
        val core = if (text.length == KR_LENGTH + 1 && text.startsWith("A")) text.substring(1) else text
        val market = if (core.all { it.isDigit() }) Market.KR else Market.inferFrom(core)
        return normalize(market, text)?.let { market to it }
    }

    /**
     * 같은 종목인가: 코드가 같거나, [market]의 모양으로 맞추면 같다. 그 시장의 규칙만 쓴다.
     * 국내는 6자리 0 채움과 한투 접두어 `A`(7자), 미국은 `-` `/` `_` 공백을 `.`으로 바꾸고 접두어는 떼지 않는다.
     * 대소문자는 두 시장 모두 구별하지 않는다([normalize]가 대문자로 맞춘다): 미국 클래스 접미어의 소문자 표기(한투 `BRKb`)는
     * 저장하기 전에 `BRK.B`로 바뀌므로 여기서는 `BRKb`, `brk-b`, `BRK.B`를 같은 종목으로 본다. 미국 티커는 원래 대문자뿐이라 충돌이 없다.
     */
    fun same(
        market: Market,
        a: Symbol,
        b: Symbol,
    ): Boolean = a == b || normalize(market, a.value).let { it != null && it == normalize(market, b.value) }
}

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
    const val BREAKOUT_USED = "breakout_already_used"
    const val NO_FX = "no_exchange_rate"
    const val TOO_SMALL = "quantity_below_one"
    const val MARKET_MISMATCH = "market_mismatch"
    const val NOT_CANDIDATE = "not_a_candidate"
    const val MARKET_CLOSED = "market_closed"
    const val NO_BREAKOUT = "no_breakout"
    const val LOW_VOLUME = "volume_too_low"
    const val NO_ROOM = "not_enough_room"
    const val NO_LEVEL_DATA = "no_level_data"
    const val STALE_BAR = "no_completed_bar"
    const val SCAN_ERROR = "scan_error"
    const val TAKEN_BY_OTHER_PATH = "taken_by_judgment_path"

    /** 의견 경로(C): 앞의 경로(판정, 돌파)가 이미 고른 종목 (ADR-0021 10절). */
    const val TAKEN_BY_EARLIER_PATH = "taken_by_other_path"
    const val MOOD_RISK_OFF = "mood_risk_off"
    const val MOOD_UNAVAILABLE = "mood_unavailable"
    const val OPINION_USED = "opinion_already_used"

    /** 의견의 판단 보류 기준값이 의견 경로의 진입 확률 기준보다 높다(실행 중 확인, 그 경로만 끈다). */
    const val OPINION_THRESHOLD = "opinion_threshold_above_min_probability"
    const val OPINION_NOT_USABLE = "opinion_not_usable"

    /** 차트 거름망(ADR-0024 1절): 위 저항선까지 남은 자리가 모자라다, 내려오는 추세선 아래다, 일봉이 없거나 모자라다. */
    const val NO_ROOM_TO_RESISTANCE = "no_room_to_resistance"
    const val BELOW_FALLING_TRENDLINE = "below_falling_trendline"
    const val CHART_UNAVAILABLE = "chart_unavailable"

    /** 반등 경로(ADR-0024 2절, 백테스트 전용). */
    const val DRAWDOWN_TOO_SMALL = "drawdown_too_small"
    const val NO_CONFIRMED_LOW = "no_confirmed_low"
    const val BOUNCE_TOO_SMALL = "bounce_too_small"
    const val REBOUND_TOO_LATE = "rebound_too_late"
    const val REBOUND_USED = "rebound_already_used"

    /** 주문 때의 가격이 반등의 저점 이하다(반등이 무너졌다). */
    const val BELOW_REBOUND_LOW = "below_rebound_low"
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
        val live = membership.fresh(now, rules.selection.membershipMaxAge)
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
            val member = live.member(j.market, j.symbol)
            if (member == null) reject(Rejection.NOT_INDEX_MEMBER) else passed += j to member
        }
        val ordered = passed.sortedWith { a, b -> JUDGMENT_ORDER.compare(a.first, b.first) }
        val kept = ordered.take(rules.selection.maxCandidates)
        repeat(ordered.size - kept.size) { reject(Rejection.OVER_CAP) }
        val candidates = kept.map { (j, m) -> EntryCandidate(m.symbol, j.market, m.name, j.id, j.probability, j.decidedAt) }
        return EntrySelection(candidates, normalized, markets, best.size, passed.size, rejections)
    }

    /**
     * 돌파 신호(경로 B)를 후보에 합친다. 후보 상한은 두 경로가 함께 쓴다: 판정 경로의 후보가 먼저 자리를 차지하고, 남은 자리를 거래량 비율이 큰 신호부터 채운다.
     * 신호는 지금도 지수 구성 종목이고 그 시장이 열려 있을 때만 후보가 된다. 이미 보유·주문 중인 종목([skip])은 자리를 차지하지 않는다.
     */
    fun addBreakouts(
        rules: RuleSet,
        selection: EntrySelection,
        hits: List<BreakoutHit>,
        membership: IndexMembership,
        now: Instant,
        open: Set<Market> = Market.entries.toSet(),
        skip: (BreakoutHit) -> Boolean = { false },
    ): EntrySelection {
        val ordered = hits.sortedWith(compareByDescending<BreakoutHit> { it.volumeRatio }.thenBy { it.symbol.value })
        val (kept, rejections) =
            keepPriceSignals(
                rules,
                selection,
                ordered,
                { it.market to it.symbol },
                membership,
                now,
                open,
                Rejection.TAKEN_BY_OTHER_PATH,
                skip,
            )
        val added = kept.map { (s, m) -> EntryCandidate(s.symbol, s.market, m.name, null, null, null) }
        return selection.copy(
            candidates = selection.candidates + added,
            breakouts = kept.map { it.first },
            breakoutRejections = rejections,
        )
    }

    /**
     * 반등 신호를 후보에 합친다 (ADR-0024 2절, 백테스트 전용). 돌파 신호와 같은 방식이다: 후보 상한을 함께 쓰고 앞의 경로(판정, 돌파) 뒤에 남은 자리를
     * 하락 폭(ATR 배수)이 큰 신호부터 채운다. 운영 엔진의 순환은 반등 신호를 만들지 않으므로 이 함수가 더하는 것이 없다.
     */
    fun addRebounds(
        rules: RuleSet,
        selection: EntrySelection,
        hits: List<ReboundHit>,
        membership: IndexMembership,
        now: Instant,
        open: Set<Market> = Market.entries.toSet(),
        skip: (ReboundHit) -> Boolean = { false },
    ): EntrySelection {
        val ordered = hits.sortedWith(compareByDescending<ReboundHit> { it.drawdownAtr }.thenBy { it.symbol.value })
        val (kept, rejections) =
            keepPriceSignals(
                rules,
                selection,
                ordered,
                { it.market to it.symbol },
                membership,
                now,
                open,
                Rejection.TAKEN_BY_EARLIER_PATH,
                skip,
            )
        val added = kept.map { (s, m) -> EntryCandidate(s.symbol, s.market, m.name, null, null, null) }
        return selection.copy(
            candidates = selection.candidates + added,
            rebounds = kept.map { it.first },
            reboundRejections = rejections,
        )
    }

    /**
     * 가격 신호(돌파, 반등)가 후보가 되는 공통 조건: 그 시장이 열려 있고, 지금도 지수 구성 종목이고, 앞의 경로가 고르지 않았고,
     * 보유·주문 중이 아니고([skip]), 후보 상한에 자리가 남아 있다. [ordered]는 우선순위대로다.
     */
    private fun <T> keepPriceSignals(
        rules: RuleSet,
        selection: EntrySelection,
        ordered: List<T>,
        key: (T) -> Pair<Market, Symbol>,
        membership: IndexMembership,
        now: Instant,
        open: Set<Market>,
        takenReason: String,
        skip: (T) -> Boolean,
    ): Pair<List<Pair<T, IndexMember>>, Map<String, Int>> {
        val live = membership.fresh(now, rules.selection.membershipMaxAge)
        val rejections = linkedMapOf<String, Int>()

        fun reject(reason: String) {
            rejections[reason] = (rejections[reason] ?: 0) + 1
        }
        val have = selection.candidates.map { it.market to it.symbol }.toMutableSet()
        val kept = mutableListOf<Pair<T, IndexMember>>()
        for (s in ordered) {
            val (market, symbol) = key(s)
            val member = live.member(market, symbol)
            when {
                market !in open -> reject(Rejection.MARKET_CLOSED)
                member == null -> reject(Rejection.NOT_INDEX_MEMBER)
                (market to symbol) in have -> reject(takenReason)
                skip(s) -> reject(Rejection.ALREADY_HELD_OR_OPEN)
                selection.candidates.size + kept.size >= rules.selection.maxCandidates -> reject(Rejection.OVER_CAP)
                else -> {
                    kept += s to member
                    have += market to symbol
                }
            }
        }
        return kept to rejections
    }

    /**
     * 의견 경로(C)가 쓸 수 있는 매수 의견 (ADR-0021 10절 1번): 지정한 모델·프롬프트 버전, buy, 판단 보류·늦음 아님, 확률 기준 이상,
     * 의견 시각이 지금 이전이고 기준 시간(staleness) 안. 종목마다 확률이 가장 높은 것 하나(같으면 최신), 확률이 높은 순.
     * 매도·보유 의견은 규칙에 쓰지 않는다.
     */
    fun usableOpinions(
        rules: RuleSet,
        opinions: List<OpinionInput>,
        now: Instant,
    ): List<OpinionInput> {
        val o = rules.opinion
        val order = compareByDescending<OpinionInput> { it.probability }.thenByDescending { it.decidedAt }.thenBy { it.id }
        return opinions
            .mapNotNull { op ->
                SymbolForm.normalize(op.market, op.symbol.value)?.let {
                    if (it ==
                        op.symbol
                    ) {
                        op
                    } else {
                        op.copy(symbol = it)
                    }
                }
            }.filter {
                it.modelId == o.model &&
                    it.promptVersion == o.promptVersion &&
                    it.action == OpinionAction.BUY &&
                    !it.withheld &&
                    !it.late &&
                    it.probability >= o.minProbability &&
                    !it.decidedAt.isAfter(now) &&
                    java.time.Duration.between(it.decidedAt, now) <= rules.staleness
            }.groupBy { it.market to it.symbol }
            .values
            .map { it.sortedWith(order).first() }
            .sortedWith(order)
    }

    /**
     * 매수 의견(경로 C)을 후보에 합친다 (ADR-0021 10절). 후보 상한은 세 경로가 함께 쓰고 의견 경로는 맨 뒤에 채운다:
     * 켜도 한 순환 안에서 판정 경로와 돌파 경로가 고르는 종목은 바뀌지 않는다. 앞의 경로가 이미 고른 종목은 `taken_by_other_path`다.
     * 지수 구성 종목 범위면 지금도 구성 종목이고 그 시장이 열려 있어야 하고, 관심 종목 범위면 관심 종목이어야 한다(상한 없음).
     */
    fun addOpinions(
        rules: RuleSet,
        selection: EntrySelection,
        usable: List<OpinionInput>,
        membership: IndexMembership,
        watchlist: Collection<Instrument>,
        now: Instant,
        open: Set<Market> = Market.entries.toSet(),
        skip: (OpinionInput) -> Boolean = { false },
    ): EntrySelection {
        val rejections = linkedMapOf<String, Int>()

        fun reject(reason: String) {
            rejections[reason] = (rejections[reason] ?: 0) + 1
        }
        val have = selection.candidates.map { it.market to it.symbol }.toMutableSet()
        val live = membership.fresh(now, rules.selection.membershipMaxAge)
        val listed = watchlist.associateBy { it.market to (SymbolForm.normalize(it.market, it.symbol.value) ?: it.symbol) }
        val kept = mutableListOf<Pair<OpinionInput, String>>()
        var added = 0
        for (op in usable) {
            val key = op.market to op.symbol
            val name =
                when (rules.scope) {
                    TradingScope.INDEX_MEMBERS -> live.member(op.market, op.symbol)?.name
                    TradingScope.WATCHLIST -> listed[key]?.name
                }
            val alreadyCandidate = key in have
            when {
                op.market !in open -> reject(Rejection.MARKET_CLOSED)
                rules.scope == TradingScope.INDEX_MEMBERS && name == null -> reject(Rejection.NOT_INDEX_MEMBER)
                rules.scope == TradingScope.WATCHLIST && name == null -> reject(Rejection.NOT_CANDIDATE)
                // 관심 종목 범위의 후보 목록에는 관심 종목이 모두 있으므로, 앞의 경로가 이 종목으로 주문을 냈는지는 평가에서 본다.
                rules.scope == TradingScope.INDEX_MEMBERS && alreadyCandidate -> reject(Rejection.TAKEN_BY_EARLIER_PATH)
                skip(op) -> reject(Rejection.ALREADY_HELD_OR_OPEN)
                rules.scope == TradingScope.INDEX_MEMBERS && selection.candidates.size + added >= rules.selection.maxCandidates ->
                    reject(Rejection.OVER_CAP)
                else -> {
                    kept += op to (name ?: op.symbol.value)
                    if (!alreadyCandidate) {
                        added++
                        have += key
                    }
                }
            }
        }
        val newCandidates =
            kept
                .filter { (op, _) -> selection.candidates.none { it.market == op.market && it.symbol == op.symbol } }
                .map { (op, name) -> EntryCandidate(op.symbol, op.market, name, null, op.probability, op.decidedAt) }
        return selection.copy(
            candidates = selection.candidates + newCandidates,
            opinions = kept.map { it.first },
            opinionRejections = rejections,
        )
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

    /** 진입 조건을 채운 판정(종목마다 가장 좋은 것 하나). 매매 가능 판정 + 호재 + 진입 확률 이상이고 시점 기준 기간 안이다. */
    fun qualified(
        rules: RuleSet,
        normalized: List<JudgmentInput>,
        now: Instant,
    ): List<JudgmentInput> =
        bestPerSymbol(
            RuleEvaluator.usableJudgments(rules, RuleInputs(normalized), now).filter { RuleEvaluator.entryQualifying(rules, it) },
        )

    /**
     * 기간을 따지지 않는 [qualified]. 같은 진입 조건([RuleEvaluator.entryQualifying])을 쓴다. 과거 구간을 되돌려 볼 때
     * 어느 종목이 한 번이라도 조건을 채웠는지 고르는 데 쓴다. 확률이 높은 순(같으면 최신)이다.
     */
    fun qualifiedAnyTime(
        rules: RuleSet,
        normalized: List<JudgmentInput>,
    ): List<JudgmentInput> = bestPerSymbol(normalized.filter { RuleEvaluator.entryQualifying(rules, it) })

    private fun bestPerSymbol(list: List<JudgmentInput>): List<JudgmentInput> =
        list
            .groupBy { it.market to it.symbol }
            .values
            .map { it.sortedWith(JUDGMENT_ORDER).first() }
            .sortedWith(JUDGMENT_ORDER)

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
        val live = membership.fresh(now, rules.selection.membershipMaxAge)
        // 두 지수의 비중은 서로 견줄 수 없으므로(S&P500은 SPY, 코스피200은 시가총액 몫) 시장마다 몫을 똑같이 나눈다.
        val usable = markets.filter { it.usable && it.market in open }
        // 시장마다 BACKTEST_MAX_PER_MARKET개를 넘기지 않는다(시장 하나만 쓸 수 있을 때도).
        val share = if (usable.isEmpty()) 0 else minOf(SelectionOptions.BACKTEST_MAX_PER_MARKET, maxOf(1, limit / usable.size))
        val picked =
            usable
                .flatMap { m ->
                    live
                        .members(m.market)
                        .sortedWith(compareByDescending<IndexMember> { it.weight ?: Double.NEGATIVE_INFINITY }.thenBy { it.symbol.value })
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
