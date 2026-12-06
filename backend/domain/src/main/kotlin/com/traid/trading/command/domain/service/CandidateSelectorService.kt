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
import com.traid.trading.command.domain.vo.PullbackHit
import com.traid.trading.command.domain.vo.ReboundHit
import com.traid.trading.command.domain.vo.Rejection
import com.traid.trading.command.domain.vo.RuleInputs
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.SelectionOptions
import com.traid.trading.command.domain.vo.TradingScope
import java.time.Duration
import java.time.Instant

/** 진입 후보를 정한다(ADR-0018 보강 5). AI는 판정만 주고 어느 종목을 살 수 있는지는 이 규칙이 정한다(ADR-0005). */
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

    /** ADR-0033, 0035 2단계. 돌파 다음, 반등 앞이다(설계 3.2). 이미 고른 종목은 [Rejection.TAKEN_BY_EARLIER_PATH]다. */
    fun addPullbacks(
        rules: RuleSet,
        selection: EntrySelection,
        hits: List<PullbackHit>,
        membership: IndexMembership,
        now: Instant,
        open: Set<Market> = Market.entries.toSet(),
        skip: (PullbackHit) -> Boolean = { false },
    ): EntrySelection {
        val ordered = hits.sortedWith(compareByDescending<PullbackHit> { it.pullbackAtr }.thenBy { it.symbol.value })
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
            pullbacks = kept.map { it.first },
            pullbackRejections = rejections,
        )
    }

    /** ADR-0024 2절, 백테스트 전용. */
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

    /** ADR-0021 10절 1번. 매도·보유 의견은 규칙에 쓰지 않는다. */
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

    /** ADR-0021 10절. 의견 경로는 후보 상한의 맨 뒤를 채우므로, 켜도 판정·돌파 경로가 고르는 종목은 바뀌지 않는다. */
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

    /** 엔진의 대상 종목(ADR-0037 6절). 구성 종목은 [SelectionOptions.membershipMaxAge] 안의 것만, 관심 종목은 표기가 달라도 같은 종목이면 든다. */
    fun scope(
        rules: RuleSet,
        membership: IndexMembership,
        watchlist: Collection<Instrument>,
        now: Instant,
    ): (Market, Symbol) -> Boolean {
        if (rules.scope == TradingScope.WATCHLIST) return { m, s -> watchlist.any { it.market == m && Symbol.same(m, it.symbol, s) } }
        val live = membership.fresh(now, rules.selection.membershipMaxAge)
        return { m, s -> live.member(m, s) != null }
    }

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

    fun normalize(judgments: List<JudgmentInput>): List<JudgmentInput> =
        judgments.mapNotNull { j ->
            Symbol.normalize(j.market, j.symbol.value)?.let { if (it == j.symbol) j else j.copy(symbol = it) }
        }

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

    /** 구성 종목은 오늘 기준이다(과거 시점의 구성이 아니다). */
    fun selectByWeight(
        rules: RuleSet,
        membership: IndexMembership,
        now: Instant,
        open: Set<Market> = Market.entries.toSet(),
        limit: Int = rules.selection.backtestMembers,
    ): EntrySelection {
        val markets = assessAll(rules, membership, now)
        val live = membership.fresh(now, rules.selection.membershipMaxAge)
        // S&P500(SPY)과 코스피200(시가총액 몫)의 비중은 서로 견줄 수 없어서 시장마다 똑같이 나눈다.
        val usable = markets.filter { it.usable && it.market in open }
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
