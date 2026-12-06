package com.traid.agent.command.domain.service

import com.traid.agent.command.domain.vo.MeetingBudget
import com.traid.agent.command.domain.vo.MeetingEndReason
import com.traid.agent.command.domain.vo.PostCheckFailure
import com.traid.agent.command.domain.vo.PostFields
import com.traid.agent.command.domain.vo.RejectionReason
import com.traid.agent.command.domain.vo.Stance
import com.traid.agent.command.domain.vo.SymbolStance
import com.traid.agent.command.domain.vo.TeamAction
import com.traid.agent.command.domain.vo.TeamDecisionItem
import com.traid.agent.command.domain.vo.TeamPrompts
import com.traid.agent.command.domain.vo.TeamReasonCode
import com.traid.agent.command.domain.vo.TeamRole
import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration

/**
 * 의장의 규칙(ADR-0037 2·3절). 의장은 코드이고 의견을 내지 않는다.
 * 회의가 끝나는 것은 [beforeCall]이 보장한다: 라운드 수, 호출 수, 시간 가운데 하나라도 다하면 더 부르지 않는다.
 */
object MeetingChairService {
    const val MAX_CANDIDATES = 5

    val BRIEFERS: List<TeamRole> = listOf(TeamRole.STOCK_ANALYST, TeamRole.NEWS_ANALYST, TeamRole.MARKET_ANALYST, TeamRole.RISK)
    val ROUND_ORDER: List<TeamRole> = BRIEFERS + TeamRole.TRADER

    sealed interface PostParse {
        data class Ok(
            val fields: PostFields,
        ) : PostParse

        /** [reason]은 [RejectionReason]이나 [PostCheckFailure]의 wire다. */
        data class Discard(
            val reason: String,
        ) : PostParse
    }

    sealed interface DecisionParse {
        data class Ok(
            val items: List<TeamDecisionItem>,
            val droppedBuys: Int,
        ) : DecisionParse

        data class Discard(
            val reason: String,
        ) : DecisionParse
    }

    /** 라운드 안에서 다음 LLM 호출 전에 본다. 리스크 검토와 결정 몫([MeetingBudget.reservedCalls])은 남긴다. */
    fun beforeCall(
        budget: MeetingBudget,
        callsSoFar: Int,
        elapsed: Duration,
    ): MeetingEndReason? =
        when {
            elapsed >= budget.maxDuration -> MeetingEndReason.BUDGET_TIME
            callsSoFar >= budget.maxCalls - budget.reservedCalls -> MeetingEndReason.BUDGET_CALLS
            else -> null
        }

    /** 리스크 검토와 결정은 남겨 둔 몫을 쓴다. 시간이 다했거나 호출 상한에 닿았으면 부르지 않는다. */
    fun closingCallAllowed(
        budget: MeetingBudget,
        callsSoFar: Int,
        elapsed: Duration,
    ): Boolean = elapsed < budget.maxDuration && callsSoFar < budget.maxCalls

    /** 시간이 다했으면 매매가 준비됐어도 예산 초과다(모르면 안 사는 쪽). */
    fun afterRound(
        budget: MeetingBudget,
        round: Int,
        traderReady: Boolean,
        newPosts: Int,
        elapsed: Duration,
    ): MeetingEndReason? =
        when {
            elapsed >= budget.maxDuration -> MeetingEndReason.BUDGET_TIME
            traderReady -> MeetingEndReason.TRADER_READY
            newPosts == 0 -> MeetingEndReason.QUIET_ROUND
            round >= budget.maxRounds -> MeetingEndReason.BUDGET_ROUNDS
            else -> null
        }

    /** 결정 응답을 받은 뒤 시간이 다했으면 회의도 시간 초과로 끝난다. team_meeting_end와 team_decision의 budget_exceeded가 같아진다. */
    fun closingEnd(
        roundsEnd: MeetingEndReason,
        decisionBudgetExceeded: Boolean,
    ): MeetingEndReason = if (decisionBudgetExceeded && !roundsEnd.budgetExceeded) MeetingEndReason.BUDGET_TIME else roundsEnd

    /** 사건 회의의 의제(ADR-0038 1절): TEAM 보유 종목과 사건 종목. 브리핑으로 거르지 않는다. 지수 사건은 종목이 없어 보유 종목만 남는다. */
    fun eventAgenda(
        holdings: List<Symbol>,
        eventSymbols: List<Symbol>,
    ): List<Symbol> = (holdings + eventSymbols).distinct()

    /** 보유 종목은 모두 의제다. 후보는 종목 역할이 브리핑에서 입장을 낸 것 가운데 POSITIVE 먼저, 확신 높은 순으로 많아야 [MAX_CANDIDATES]개다. */
    fun agenda(
        holdings: List<Symbol>,
        pool: List<Symbol>,
        stockBriefing: PostFields?,
    ): List<Symbol> {
        val candidates =
            stockBriefing
                ?.stances
                .orEmpty()
                .filter { it.symbol in pool && it.symbol !in holdings }
                .sortedWith(compareBy<SymbolStance>({ it.stance.ordinal }, { -it.confidence.toDouble() }, { it.symbol.value }))
                .map { it.symbol }
                .distinct()
                .take(MAX_CANDIDATES)
        return (holdings + candidates).distinct()
    }

    /**
     * 스키마를 통과한 값을 글로 바꾸고 게시 전 검사를 한다. 의제 밖 종목에 입장을 낸 글도 버린다.
     * [headlines]는 그 역할이 받은 기사 제목·요약이다(뉴스 역할만 받는다).
     */
    fun parsePost(
        values: Map<String, Any?>,
        known: Collection<Symbol>,
        headlines: Collection<String> = emptyList(),
    ): PostParse {
        val text = values["text"] as String
        MeetingPostCheckService.check(text, headlines)?.let { return PostParse.Discard(it.wire) }
        val stances =
            (values["stances"] as List<*>).map {
                val m = it as Map<*, *>
                val symbol = Symbol(m["symbol"] as String)
                if (symbol !in known) return PostParse.Discard(PostCheckFailure.UNKNOWN_SYMBOL.wire)
                SymbolStance(symbol, Stance.valueOf(m["stance"] as String), m["confidence"] as BigDecimal)
            }
        if (stances.map { it.symbol }.toSet().size != stances.size) return PostParse.Discard(RejectionReason.SCHEMA_INVALID.wire)
        val to = strings(values["to"])
        if (TeamPrompts.TO_ALL in to && to.size > 1) return PostParse.Discard(RejectionReason.SCHEMA_INVALID.wire)
        return PostParse.Ok(
            PostFields(
                text = text,
                stances = stances,
                reasonCodes = strings(values["reasonCodes"]).map(TeamReasonCode::valueOf),
                to = to.filter { it != TeamPrompts.TO_ALL }.map(TeamRole::valueOf),
                readyToDecide = values["readyToDecide"] == true,
            ),
        )
    }

    /**
     * 결정의 어느 한 줄이라도 어긋나면 결정 전체를 버린다(ADR-0037 4절). 고쳐서 살리지 않는다.
     * 예산을 넘긴 회의는 BUY 줄을 뺀다(ADR-0037 3절: 모르면 안 사는 쪽).
     * 목표 비중은 DB 자리수(소수 넷째 자리)로 반올림한다. 반올림해서 0이 된 BUY 줄은 살 것이 없으므로 뺀다.
     */
    fun parseDecision(
        values: Map<String, Any?>,
        market: Market,
        agenda: Collection<Symbol>,
        budgetExceeded: Boolean,
    ): DecisionParse {
        val rows = values["decisions"] as List<*>
        val items =
            rows.map {
                val m = it as Map<*, *>
                val symbol = Symbol(m["symbol"] as String)
                if (symbol !in agenda) return DecisionParse.Discard(RejectionReason.ENUM_UNKNOWN.wire)
                val stop = m["stopPrice"] as BigDecimal?
                val target = m["targetPrice"] as BigDecimal?
                if ((stop != null && stop.signum() <= 0) || (target != null && target.signum() <= 0)) {
                    return DecisionParse.Discard(RejectionReason.OUT_OF_RANGE.wire)
                }
                val supporters = strings(m["supporters"]).map(TeamRole::valueOf)
                val opposers = strings(m["opposers"]).map(TeamRole::valueOf)
                if (supporters.any { it in opposers }) return DecisionParse.Discard(RejectionReason.SCHEMA_INVALID.wire)
                TeamDecisionItem(
                    market = market,
                    symbol = symbol,
                    action = TeamAction.fromWire(m["action"] as String)!!,
                    targetWeight = (m["targetWeight"] as BigDecimal).setScale(TeamDecisionItem.TARGET_WEIGHT_SCALE, RoundingMode.HALF_UP),
                    stopPrice = stop,
                    targetPrice = target,
                    holdingDays = m["holdingDays"] as Int,
                    reasonCodes = strings(m["reasonCodes"]).map(TeamReasonCode::valueOf),
                    supporters = supporters,
                    opposers = opposers,
                )
            }
        if (items.map { it.symbol }.toSet().size != items.size) return DecisionParse.Discard(RejectionReason.SCHEMA_INVALID.wire)
        val kept =
            items.filter { it.action != TeamAction.BUY || (!budgetExceeded && it.targetWeight.signum() > 0) }
        return DecisionParse.Ok(kept, items.size - kept.size)
    }

    private fun strings(v: Any?): List<String> = (v as List<*>).map { it as String }
}
