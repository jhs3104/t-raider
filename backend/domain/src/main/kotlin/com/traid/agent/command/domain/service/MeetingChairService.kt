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
import com.traid.agent.command.domain.vo.TeamTool
import com.traid.agent.command.domain.vo.ToolCallKey
import com.traid.agent.command.domain.vo.ToolRequest
import com.traid.agent.command.domain.vo.ToolRequestCheck
import com.traid.agent.command.domain.vo.ToolRequestRejection
import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration

/**
 * 의장의 규칙(ADR-0037 2·3절, ADR-0039, ADR-0040). 의장은 코드이고 의견을 내지 않는다.
 * 회의가 끝나는 것은 라운드 수와 시간이 보장한다. LLM 호출 수는 묶지 않는다(ADR-0040). 다시 부르기는 차례마다 한 번이라
 * 회의 하나의 호출 수는 (브리핑 역할 수 + 라운드 수 × 라운드 역할 수) × 2 + 3(리스크 검토와 그 다시 부르기, 결정)을 넘지 않는다.
 */
object MeetingChairService {
    const val MAX_CANDIDATES = 5

    /** 한 차례에 실행을 검사하는 도구 요청 수(ADR-0039 1절). 넘는 요청은 거절한다. */
    const val MAX_TOOL_REQUESTS_PER_TURN = 2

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

    /** 남은 시간이 리스크 검토와 결정 몫([MeetingBudget.CLOSING_RESERVE])보다 많아야 토론의 LLM 호출(첫 글과 다시 부르기)을 한다. */
    fun discussionTimeLeft(
        budget: MeetingBudget,
        elapsed: Duration,
    ): Boolean = budget.maxDuration.minus(elapsed) >= MeetingBudget.CLOSING_RESERVE

    /**
     * 브리핑과 라운드 안에서 다음 LLM 호출 전에 본다. 호출 수는 보지 않는다(ADR-0040).
     * 남은 시간이 결정 몫뿐이면 토론을 멈추고 리스크 검토와 결정으로 간다. 그때는 예산 초과가 아니다.
     */
    fun beforeCall(
        budget: MeetingBudget,
        elapsed: Duration,
    ): MeetingEndReason? =
        when {
            elapsed >= budget.maxDuration -> MeetingEndReason.BUDGET_TIME
            !discussionTimeLeft(budget, elapsed) -> MeetingEndReason.TIME_RESERVE
            else -> null
        }

    /** 리스크 검토와 결정은 시간이 다하기 전까지 부른다. */
    fun closingCallAllowed(
        budget: MeetingBudget,
        elapsed: Duration,
    ): Boolean = elapsed < budget.maxDuration

    /** 시간이 다했으면 매매가 준비됐어도 예산 초과다(모르면 안 사는 쪽). 남은 시간이 결정 몫뿐이면 새 라운드를 열지 않는다. */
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
            !discussionTimeLeft(budget, elapsed) -> MeetingEndReason.TIME_RESERVE
            else -> null
        }

    /** 스키마를 통과한 글의 도구 요청. 칸이 없으면(선택 칸) 빈 목록이다. */
    fun parseToolRequests(values: Map<String, Any?>): List<ToolRequest> =
        (values[TeamPrompts.TOOL_REQUESTS] as List<*>?).orEmpty().map {
            val m = it as Map<*, *>
            ToolRequest(TeamTool.valueOf(m["tool"] as String), Market.valueOf(m["market"] as String), strings(m["symbols"]).map(::Symbol))
        }

    /**
     * 의장의 도구 요청 검사(ADR-0039 2절, ADR-0040). 순서대로 본다: 차례당 [MAX_TOOL_REQUESTS_PER_TURN]개, 역할의 허용 목록
     * (HEADLINES는 뉴스 역할만), 회의 시장, 의제 안 종목. 통과한 요청 가운데 같은 회의에서 이미 부른 도구·인자([seen])는 앞 결과를 주고,
     * 새로 부를 것은 회의당 [MeetingBudget.maxToolRequests]번까지다. 글이 글 검사에 걸렸거나([postDiscarded]) 다시 부를 시간이
     * 없으면([followUpTime]) 통과한 요청도 실행하지 않는다. 종목을 비운 요청은 의제 전체([known])를 본다.
     */
    fun checkToolRequests(
        role: TeamRole,
        requests: List<ToolRequest>,
        market: Market,
        known: Collection<Symbol>,
        seen: Set<ToolCallKey>,
        runSoFar: Int,
        budget: MeetingBudget,
        postDiscarded: Boolean,
        followUpTime: Boolean,
    ): List<ToolRequestCheck> {
        val keys = seen.toMutableSet()
        var runs = runSoFar
        return requests.mapIndexed { i, r ->
            val key = ToolCallKey.of(r.tool, market, r.symbols.ifEmpty { known.toList() })
            val rejection =
                when {
                    i >= MAX_TOOL_REQUESTS_PER_TURN -> ToolRequestRejection.PER_TURN_LIMIT
                    r.tool !in TeamTool.allowedFor(role) ->
                        if (r.tool == TeamTool.HEADLINES) ToolRequestRejection.HEADLINES_NEWS_ONLY else ToolRequestRejection.NOT_ALLOWED
                    r.market != market -> ToolRequestRejection.OTHER_MARKET
                    r.tool.takesSymbols && r.symbols.any { it !in known } -> ToolRequestRejection.OFF_AGENDA
                    postDiscarded -> ToolRequestRejection.POST_DISCARDED
                    !followUpTime -> ToolRequestRejection.NO_TIME
                    key !in keys && runs >= budget.maxToolRequests -> ToolRequestRejection.MEETING_LIMIT
                    else -> null
                }
            val reuse = rejection == null && key in keys
            if (rejection == null && !reuse) {
                runs++
                keys += key
            }
            ToolRequestCheck(r, key, rejection, reuse)
        }
    }

    /** 결정 응답을 받은 뒤 시간이 다했으면([decisionLate]) 회의도 시간 초과로 끝난다. */
    fun closingEnd(
        roundsEnd: MeetingEndReason,
        decisionLate: Boolean,
    ): MeetingEndReason = if (decisionLate && !roundsEnd.budgetExceeded) MeetingEndReason.BUDGET_TIME else roundsEnd

    /**
     * 결정에서 새 매수를 빼는지(ADR-0037 3절: 모르면 안 사는 쪽). 예산을 넘겨 끝났거나, 모든 역할을 부른 라운드가 하나도 없이
     * [MeetingEndReason.TIME_RESERVE]로 토론을 멈춘 회의다(ADR-0040 변경 2026-12-06 검토). 한 라운드라도 다 돌았으면 TIME_RESERVE는 매수를 남긴다.
     */
    fun noNewBuy(
        end: MeetingEndReason,
        fullRounds: Int,
    ): Boolean = end.budgetExceeded || (end == MeetingEndReason.TIME_RESERVE && fullRounds == 0)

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
        // 뺀 BUY는 HOLD(비중 0)로 남긴다. 줄을 지우면 latestPerSymbol이 같은 종목의 앞선 장전 BUY를 쓴다(ADR-0038 4절).
        val dropped = items.count { it.action == TeamAction.BUY && (budgetExceeded || it.targetWeight.signum() == 0) }
        val kept =
            items.map {
                if (it.action == TeamAction.BUY && (budgetExceeded || it.targetWeight.signum() == 0)) {
                    it.copy(action = TeamAction.HOLD, targetWeight = BigDecimal.ZERO.setScale(TeamDecisionItem.TARGET_WEIGHT_SCALE))
                } else {
                    it
                }
            }
        return DecisionParse.Ok(kept, dropped)
    }

    private fun strings(v: Any?): List<String> = (v as List<*>).map { it as String }
}
