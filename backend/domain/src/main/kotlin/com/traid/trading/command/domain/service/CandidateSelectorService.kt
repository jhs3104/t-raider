package com.traid.trading.command.domain.service

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.vo.BreakoutHit
import com.traid.trading.command.domain.vo.EntryCandidate
import com.traid.trading.command.domain.vo.EntrySelection
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.OpinionAction
import com.traid.trading.command.domain.vo.OpinionInput
import com.traid.trading.command.domain.vo.ReboundHit
import com.traid.trading.command.domain.vo.Rejection
import com.traid.trading.command.domain.vo.RuleInputs
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.SelectionOptions
import com.traid.trading.command.domain.vo.TradingScope
import java.time.Duration
import java.time.Instant

/**
 * 진입 후보를 정한다 (ADR-0018 보강 5). 입력만 보고 정하는 순수 함수라서 운영 엔진과 백테스트가 같은 코드를 쓴다.
 * AI는 판정(재료)만 주고, 어느 종목을 살 수 있는지는 여기 규칙이 정한다 (ADR-0005).
 * 후보 = 주 판정자의 진입 조건 판정이 시점 기준 기간 안에 있는 종목 중 지금 지수 구성 종목인 것, 확률이 높은 순으로 상한까지.
 * 보유 종목의 청산과 보호 주문은 후보와 무관하다.
 */
object CandidateSelectorService {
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
                Symbol.normalize(op.market, op.symbol.value)?.let {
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
        val listed = watchlist.associateBy { it.market to (Symbol.normalize(it.market, it.symbol.value) ?: it.symbol) }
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
        val listed = watchlist.map { it.market to (Symbol.normalize(it.market, it.symbol.value) ?: it.symbol) }.toSet()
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

    /** 판정의 종목 코드를 [Symbol]으로 맞춘다. 코드 모양이 아닌 판정은 버린다. */
    fun normalize(judgments: List<JudgmentInput>): List<JudgmentInput> =
        judgments.mapNotNull { j ->
            Symbol.normalize(j.market, j.symbol.value)?.let { if (it == j.symbol) j else j.copy(symbol = it) }
        }

    /** 진입 조건을 채운 판정(종목마다 가장 좋은 것 하나). 매매 가능 판정 + 호재 + 진입 확률 이상이고 시점 기준 기간 안이다. */
    fun qualified(
        rules: RuleSet,
        normalized: List<JudgmentInput>,
        now: Instant,
    ): List<JudgmentInput> =
        bestPerSymbol(
            RuleEvaluatorService
                .usableJudgments(
                    rules,
                    RuleInputs(normalized),
                    now,
                ).filter { RuleEvaluatorService.entryQualifying(rules, it) },
        )

    /**
     * 기간을 따지지 않는 [qualified]. 같은 진입 조건([RuleEvaluatorService.entryQualifying])을 쓴다. 과거 구간을 되돌려 볼 때
     * 어느 종목이 한 번이라도 조건을 채웠는지 고르는 데 쓴다. 확률이 높은 순(같으면 최신)이다.
     */
    fun qualifiedAnyTime(
        rules: RuleSet,
        normalized: List<JudgmentInput>,
    ): List<JudgmentInput> = bestPerSymbol(normalized.filter { RuleEvaluatorService.entryQualifying(rules, it) })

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
