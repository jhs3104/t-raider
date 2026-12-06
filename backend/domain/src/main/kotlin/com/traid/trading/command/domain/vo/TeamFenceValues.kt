package com.traid.trading.command.domain.vo

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.Position
import java.math.BigDecimal
import java.time.Instant

/** 팀 결정의 행동. agent 컨텍스트의 enum을 쓰지 않고 계약 뷰의 글자에서 옮긴다. */
enum class TeamAction { BUY, SELL, HOLD }

/**
 * 계약 뷰 `trading_team_decision_v`의 한 줄(ADR-0037 1절). 받아들여진 결정의 항목만 온다.
 * 팀이 낸 값일 뿐이고, 수량·손절·대상·한도는 [com.traid.trading.command.domain.service.TeamFenceService]가 정한다.
 */
data class TeamDecisionInput(
    val decisionId: String,
    val meetingId: String,
    val seq: Int,
    val market: Market,
    val symbol: Symbol,
    val action: TeamAction,
    /** 종목당 한도에 대한 비율(0~1). */
    val targetWeight: BigDecimal,
    val stopPrice: BigDecimal?,
    val targetPrice: BigDecimal?,
    val holdingDays: Int,
    val decidedAt: Instant,
    val validUntil: Instant,
) {
    val key: String get() = keyOf(decisionId, seq.toString())

    companion object {
        fun keyOf(
            decisionId: String,
            seq: String,
        ): String = "$decisionId#$seq"
    }
}

sealed interface TeamFenceOutcome {
    data class Submit(
        val intent: OrderIntent,
    ) : TeamFenceOutcome

    /** 보유 중인 종목에 hold·buy가 다시 왔다. 최대 보유만 늘리고 주문은 없다. */
    data class Extend(
        val position: Position,
        val fromDays: Int,
        val toDays: Int,
    ) : TeamFenceOutcome

    data class Rejected(
        val reason: String,
        val detail: String? = null,
    ) : TeamFenceOutcome

    data object NoOrder : TeamFenceOutcome
}
