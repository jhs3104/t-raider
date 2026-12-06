package com.traid.agent.command.domain.vo

import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant

/** 회의의 LLM 역할(ADR-0037 2절). 의장은 코드라서 여기에 없다. */
enum class TeamRole { STOCK_ANALYST, NEWS_ANALYST, MARKET_ANALYST, RISK, TRADER }

/**
 * 회의 종류(ADR-0038 1절). 정해진 회의는 [PRE_OPEN] 하나이고, 장중에는 사건이 [EVENT]를 연다.
 * [MIDDAY]와 [PRE_CLOSE]는 ADR-0037 일정에서 열린 기록을 읽으려고 남긴다. 새로 열지 않는다.
 */
enum class MeetingSlot { PRE_OPEN, MIDDAY, PRE_CLOSE, EVENT }

/** 회의 사건(ADR-0038 2절). */
enum class MeetingTriggerKind { DISCLOSURE, NEWS, PRICE_MOVE, INDEX_MOVE }

/**
 * 사건이 회의를 열지 못한 이유(ADR-0038 3절). 회의 사이 간격이나 다른 회의 때문에 기다리는 사건은 이유를 남기지 않고 다음 회의로 모은다.
 * [NO_HOLDINGS]는 지수 사건인데 그 시장에 TEAM 보유 종목이 없어 의제가 없는 것이다.
 * [STALE]은 앱이 멈췄다 뜬 뒤처럼 사건이 [EventMeetingLimits.maxAge]보다 오래된 것이다.
 * [OTHER_CAP]은 그 밖의 사건(보유 종목 사건이 아닌 것)이 하루 [EventMeetingLimits.maxOtherPerDay]번에 걸린 것이다(ADR-0041).
 */
enum class TriggerSkipReason { OUTSIDE_SESSION, DAILY_CAP, SUBJECT_COOLDOWN, STALE, NO_HOLDINGS, OTHER_CAP }

/** 사건 회의의 상한과 사건 기준(ADR-0038 2·3절). */
data class EventMeetingLimits(
    val maxPerDay: Int = 6,
    /** 그 밖의 사건으로 여는 회의의 하루 상한. 남은 [maxPerDay]는 보유 종목 사건 몫이다(ADR-0041). */
    val maxOtherPerDay: Int = 4,
    val minGap: Duration = Duration.ofMinutes(20),
    val subjectCooldown: Duration = Duration.ofHours(2),
    val maxAge: Duration = Duration.ofHours(1),
    /** 한 회의의 의제에 올리는 사건 종목 수. 넘는 사건은 다음 회의를 기다린다. ADR-0037의 후보 수(5)와 같다. */
    val maxSubjects: Int = 5,
    /** 뉴스 관문(ADR-0035)과 같은 숫자다. */
    val newsMinProbability: BigDecimal = BigDecimal("0.8"),
    val priceMove: BigDecimal = BigDecimal("0.05"),
    val indexMove: BigDecimal = BigDecimal("0.02"),
) {
    init {
        require(maxPerDay >= 0 && maxOtherPerDay in 0..maxPerDay && maxSubjects >= 1) { "event meeting caps" }
        require(!minGap.isNegative && !subjectCooldown.isNegative && maxAge.toMinutes() >= 1) { "event meeting durations" }
        require(newsMinProbability > BigDecimal.ZERO && newsMinProbability <= BigDecimal.ONE) { "news probability" }
        require(priceMove.signum() > 0 && indexMove.signum() > 0) { "move thresholds" }
    }
}

/**
 * 시장 하나의 사건 회의 기록 요약. [subjectMeetingAt]은 사건 대상(종목 코드나 지수 ID)마다 그 사건이 연 회의의 가장 늦은 시작 시각이다.
 * [otherMeetingsToday]는 보유 종목 사건이 하나도 없던 사건 회의의 수다(ADR-0041).
 */
data class EventMeetingHistory(
    val eventMeetingsToday: Int,
    val lastMeetingEndedAt: Instant?,
    val subjectMeetingAt: Map<String, Instant>,
    val otherMeetingsToday: Int = 0,
)

enum class MeetingPhase { BRIEFING, ROUND, RISK_REVIEW }

/** 게시글의 종목별 입장. 판정의 호재·악재(`Verdict`)와 다르고, 기준값·판단 보류가 없다. 확신은 채점에서 같이 쓴다. */
enum class Stance { POSITIVE, NEUTRAL, NEGATIVE }

/**
 * PASSED는 그 라운드에 할 말이 없다고 낸 것이다. 게시판에 오르지 않고 새 글로 세지 않는다.
 * SUPERSEDED는 도구를 요청해서 다시 부른 차례의 첫 글이다(ADR-0039 3절). 기록만 하고 게시판에 오르지 않는다.
 */
enum class PostStatus { POSTED, PASSED, DISCARDED, SUPERSEDED }

/**
 * [TIME_RESERVE]는 남은 시간이 [MeetingBudget.CLOSING_RESERVE]보다 적어 토론을 멈추고 리스크 검토와 결정으로 간 것이다(ADR-0040). 예산 초과가 아니다.
 * [BUDGET_CALLS]는 ADR-0040 전의 호출 수 상한으로 끝난 옛 기록을 읽으려고 남긴다. 새로 쓰지 않는다.
 */
enum class MeetingEndReason(
    val budgetExceeded: Boolean,
) {
    TRADER_READY(false),
    QUIET_ROUND(false),
    TIME_RESERVE(false),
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

/**
 * 회의 예산(ADR-0040). 라운드와 시간으로만 묶고 LLM 호출 수 상한은 없다(호출 수는 기록만 한다).
 * 리스크 검토와 결정에 [CLOSING_RESERVE]를 남긴다. [maxToolRequests]는 회의 하나에서 역할의 도구 요청을 실행하는 상한이다(ADR-0039).
 * 기본값이 ADR의 숫자이고 그보다 느슨한 값은 받지 않는다.
 */
data class MeetingBudget(
    val maxRounds: Int = 6,
    val maxDuration: Duration = Duration.ofMinutes(20),
    val maxToolRequests: Int = 30,
) {
    init {
        require(maxRounds in 1..MAX_ROUNDS) { "meeting rounds" }
        require(maxDuration > CLOSING_RESERVE && maxDuration <= MAX_DURATION) { "meeting duration" }
        require(maxToolRequests in 0..MAX_TOOL_REQUESTS) { "meeting tool requests" }
    }

    fun within(limit: MeetingBudget): Boolean =
        maxRounds <= limit.maxRounds && maxDuration <= limit.maxDuration && maxToolRequests <= limit.maxToolRequests

    companion object {
        const val MAX_ROUNDS = 6
        val MAX_DURATION: Duration = Duration.ofMinutes(20)
        const val MAX_TOOL_REQUESTS = 30
        val CLOSING_RESERVE: Duration = Duration.ofMinutes(2)

        /** 사건 회의의 예산(ADR-0038 3절, ADR-0040). */
        val EVENT = MeetingBudget(maxRounds = 4, maxDuration = Duration.ofMinutes(12), maxToolRequests = 15)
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

/**
 * 도구(ADR-0037 5절). 읽기만 하고 코드가 부른다. 역할마다 부를 수 있는 도구는 [allowed]에 고정한다.
 * [takesSymbols]가 아니면 종목 인자를 보지 않는다(시장 하나나 TEAM 장부 전체를 준다).
 */
enum class TeamTool(
    val takesSymbols: Boolean,
) {
    CHART_LEVELS(true),
    DISCLOSURES(true),
    PRIMARY_JUDGMENTS(true),
    HEADLINES(true),
    MARKET_MOOD(false),
    TEAM_BOOK(false),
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

/** 도구 호출이 회의 처음의 기본 호출인지, 역할의 요청으로 의장이 부른 것인지(ADR-0039 4절). */
enum class ToolCallOrigin { BASE, REQUEST }

/** 역할이 글과 함께 낸 도구 요청 하나(ADR-0039 1절). [symbols]가 비면 의제 전체다. */
data class ToolRequest(
    val tool: TeamTool,
    val market: Market,
    val symbols: List<Symbol>,
)

/** 같은 회의에서 같은 도구·같은 인자는 다시 부르지 않는다. 종목을 보지 않는 도구는 [symbols]가 비어 있다. */
data class ToolCallKey(
    val tool: TeamTool,
    val market: Market,
    val symbols: List<Symbol>,
) {
    companion object {
        fun of(
            tool: TeamTool,
            market: Market,
            symbols: Collection<Symbol>,
        ): ToolCallKey = ToolCallKey(tool, market, if (tool.takesSymbols) symbols.distinct().sortedBy { it.value } else emptyList())
    }
}

/**
 * 도구 요청을 실행하지 않은 이유(ADR-0039 2절, ADR-0040). [SAVE_FAILED]와 [FOLLOW_UP] 말고는 의장의 검사에 걸린 것이다.
 * [NO_TIME]은 남은 시간이 리스크 검토와 결정 몫뿐이라 다시 부르지 않은 것이고, [POST_DISCARDED]는 요청과 함께 낸 글이 글 검사에 걸린 것이다.
 * [SAVE_FAILED]는 도구는 불렀지만 그 호출을 저장하지 못해 결과를 쓰지 않은 것이고, [FOLLOW_UP]은 다시 부른 글이 낸 요청이다(차례마다 다시 부르기는 한 번).
 * 둘 다 실행하지 않은 요청으로 남는다(ADR-0039 변경 2026-12-06 검토).
 */
enum class ToolRequestRejection {
    PER_TURN_LIMIT,
    NOT_ALLOWED,
    HEADLINES_NEWS_ONLY,
    OTHER_MARKET,
    OFF_AGENDA,
    MEETING_LIMIT,
    NO_TIME,
    POST_DISCARDED,
    SAVE_FAILED,
    FOLLOW_UP,
}

/** 요청 하나의 검사 결과. 거절이 없고 [reuse]가 아니면 의장이 실행한다. [reuse]면 같은 회의의 앞 결과를 준다. */
data class ToolRequestCheck(
    val request: ToolRequest,
    val key: ToolCallKey,
    val rejection: ToolRequestRejection?,
    val reuse: Boolean,
) {
    init {
        require(rejection == null || !reuse) { "a rejected request reuses nothing" }
    }

    val runs: Boolean get() = rejection == null && !reuse
}
