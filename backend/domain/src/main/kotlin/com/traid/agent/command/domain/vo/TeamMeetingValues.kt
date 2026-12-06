package com.traid.agent.command.domain.vo

import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.Duration

/** 회의의 LLM 역할(ADR-0037 2절). 의장은 코드라서 여기에 없다. */
enum class TeamRole { STOCK_ANALYST, NEWS_ANALYST, MARKET_ANALYST, RISK, TRADER }

/** 시장마다 하루 세 번(ADR-0037 3절). */
enum class MeetingSlot { PRE_OPEN, MIDDAY, PRE_CLOSE }

enum class MeetingPhase { BRIEFING, ROUND, RISK_REVIEW }

/** 게시글의 종목별 입장. 판정의 호재·악재(`Verdict`)와 다르고, 기준값·판단 보류가 없다. 확신은 채점에서 같이 쓴다. */
enum class Stance { POSITIVE, NEUTRAL, NEGATIVE }

/** PASSED는 그 라운드에 할 말이 없다고 낸 것이다. 게시판에 오르지 않고 새 글로 세지 않는다. */
enum class PostStatus { POSTED, PASSED, DISCARDED }

enum class MeetingEndReason(
    val budgetExceeded: Boolean,
) {
    TRADER_READY(false),
    QUIET_ROUND(false),
    BUDGET_ROUNDS(true),
    BUDGET_CALLS(true),
    BUDGET_TIME(true),
}

/** 게시 전 글 검사에서 걸린 이유(ADR-0037 4절). 스키마 위반은 [RejectionReason]의 wire로 남긴다. */
enum class PostCheckFailure(
    val wire: String,
) {
    INSTRUCTION_LIKE("instruction_like"),
    URL("url"),
    CODE_BLOCK("code_block"),
    TOO_LONG("too_long"),
    UNKNOWN_SYMBOL("unknown_symbol"),

    /** 뉴스 역할이 받은 기사 제목·요약을 옮겨 적었다. 기사 원문은 뉴스 역할 밖으로 나가지 않는다. */
    COPIES_HEADLINE("copies_headline"),
}

/** 사유 코드. 칸은 나중에 역할별 채점에 쓰므로(ADR-0037 9절) 바꾸려면 프롬프트 버전을 올린다. */
enum class TeamReasonCode {
    CHART_BREAKOUT,
    CHART_PULLBACK,
    CHART_EXTENDED,
    CHART_BROKEN,
    NEAR_SUPPORT,
    NEAR_RESISTANCE,
    DISCLOSURE_POSITIVE,
    DISCLOSURE_NEGATIVE,
    NEWS_POSITIVE,
    NEWS_NEGATIVE,
    NEWS_ALREADY_PRICED,
    MOOD_RISK_ON,
    MOOD_RISK_OFF,
    MACRO_RATES,
    MACRO_FX,
    CONCENTRATION,
    LOSS_LIMIT_NEAR,
    HOLDING_LOSS,
    HOLDING_GAIN,
    THIN_EVIDENCE,
    OTHER,
}

enum class TeamAction(
    val wire: String,
) {
    BUY("buy"),
    SELL("sell"),
    HOLD("hold"),
    ;

    companion object {
        fun fromWire(s: String): TeamAction? = entries.firstOrNull { it.wire == s }
    }
}

/** ADR-0037 3절의 회의 예산. 리스크 검토와 결정에 [reservedCalls]번을 남겨 두어 호출 수가 [maxCalls]를 넘지 않는다. */
data class MeetingBudget(
    val maxRounds: Int = 6,
    val maxCalls: Int = 40,
    val maxDuration: Duration = Duration.ofMinutes(20),
) {
    val reservedCalls: Int get() = 2

    init {
        require(maxRounds >= 1 && maxCalls > reservedCalls && !maxDuration.isNegative && !maxDuration.isZero) { "meeting budget" }
    }
}

data class SymbolStance(
    val symbol: Symbol,
    val stance: Stance,
    val confidence: BigDecimal,
) {
    init {
        require(confidence >= BigDecimal.ZERO && confidence <= BigDecimal.ONE) { "confidence" }
    }
}

/** 받는 역할이 비어 있으면 전체에게 쓴 글이다. */
data class PostFields(
    val text: String,
    val stances: List<SymbolStance>,
    val reasonCodes: List<TeamReasonCode>,
    val to: List<TeamRole>,
    val readyToDecide: Boolean,
) {
    val isPass: Boolean get() = text.isBlank() && stances.isEmpty()
}

/** ADR-0037 6절의 결정 하나. 목표 비중은 종목당 한도에 대한 비율이고 DB 열(numeric(5,4))과 같은 자리수다. */
data class TeamDecisionItem(
    val market: Market,
    val symbol: Symbol,
    val action: TeamAction,
    val targetWeight: BigDecimal,
    val stopPrice: BigDecimal?,
    val targetPrice: BigDecimal?,
    val holdingDays: Int,
    val reasonCodes: List<TeamReasonCode>,
    val supporters: List<TeamRole>,
    val opposers: List<TeamRole>,
) {
    init {
        require(targetWeight >= BigDecimal.ZERO && targetWeight <= BigDecimal.ONE) { "target weight" }
        require(targetWeight.scale() <= TARGET_WEIGHT_SCALE) { "target weight scale" }
        require(holdingDays in 1..MAX_HOLDING_DAYS) { "holding days" }
        require(stopPrice == null || stopPrice.signum() > 0) { "stop price" }
        require(targetPrice == null || targetPrice.signum() > 0) { "target price" }
        require(reasonCodes.isNotEmpty()) { "reason codes" }
    }

    companion object {
        /** ADR-0037 6절의 최대 보유. */
        const val MAX_HOLDING_DAYS = 20

        const val TARGET_WEIGHT_SCALE = 4
    }
}

enum class TeamDecisionStatus { ACCEPTED, DISCARDED }

/** 결정을 버린 이유. 스키마 위반은 [RejectionReason]의 wire를, 예산으로 결정을 묻지 못했으면 [BUDGET]을 쓴다. */
object TeamDecisionDiscard {
    const val BUDGET = "budget"
}

/** 도구(ADR-0037 5절). 읽기만 하고 코드가 부른다. 역할마다 부를 수 있는 도구는 [allowed]에 고정한다. */
enum class TeamTool {
    CHART_LEVELS,
    DISCLOSURES,
    PRIMARY_JUDGMENTS,
    HEADLINES,
    MARKET_MOOD,
    TEAM_BOOK,
    ;

    companion object {
        /** 기사 원문(제목·요약)을 주는 HEADLINES는 뉴스 역할만 갖는다(ADR-0037 4절). */
        val allowed: Map<TeamRole, List<TeamTool>> =
            mapOf(
                TeamRole.STOCK_ANALYST to listOf(CHART_LEVELS, DISCLOSURES),
                TeamRole.NEWS_ANALYST to listOf(PRIMARY_JUDGMENTS, HEADLINES, DISCLOSURES),
                TeamRole.MARKET_ANALYST to listOf(MARKET_MOOD),
                TeamRole.RISK to listOf(TEAM_BOOK, CHART_LEVELS),
                TeamRole.TRADER to listOf(TEAM_BOOK, CHART_LEVELS),
            )

        fun allowedFor(role: TeamRole): List<TeamTool> = allowed[role].orEmpty()
    }
}
