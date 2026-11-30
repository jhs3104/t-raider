package com.traid.trading.command.application

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.KillSwitchState
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.IndicatorReading
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.KillLevel
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.Side
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** 증권사에 내는 주문 요청. 지정가만 있다. 보호 주문(PROTECTIVE)은 [limitPrice]가 발동 가격인 조건주문이다. */
data class BrokerOrderRequest(
    val orderId: OrderId,
    val symbol: Symbol,
    val market: Market,
    val side: Side,
    val quantity: Int,
    val limitPrice: BigDecimal,
    val kind: OrderKind,
)

sealed interface BrokerSubmitResult {
    data object Accepted : BrokerSubmitResult

    data class Rejected(
        val reason: String,
    ) : BrokerSubmitResult

    /** 응답이 시간 안에 오지 않았다. 주문이 들어갔는지 모른다. 다시 보내지 않는다. */
    data object Timeout : BrokerSubmitResult
}

sealed interface BrokerCancelResult {
    data object Cancelled : BrokerCancelResult

    data class NotCancellable(
        val reason: String,
    ) : BrokerCancelResult
}

enum class BrokerOrderStatus { OPEN, FILLED, CANCELLED, REJECTED }

data class BrokerFill(
    val fillId: String,
    val orderId: OrderId,
    val symbol: Symbol,
    val market: Market,
    val side: Side,
    val quantity: Int,
    val price: BigDecimal,
    val fee: BigDecimal,
    val at: Instant,
    val optimistic: Boolean,
)

data class BrokerOrderState(
    val orderId: OrderId,
    val symbol: Symbol,
    val market: Market,
    val side: Side,
    val kind: OrderKind,
    val quantity: Int,
    val limitPrice: BigDecimal,
    val status: BrokerOrderStatus,
    val fill: BrokerFill? = null,
    val reason: String? = null,
)

data class BrokerPosition(
    val symbol: Symbol,
    val market: Market,
    val quantity: Int,
    val avgPrice: BigDecimal,
)

sealed interface BrokerLookup {
    data class Found(
        val state: BrokerOrderState,
    ) : BrokerLookup

    /** 증권사가 확실히 모른다고 답했다. 주문은 도착하지 않았다. */
    data object NotFound : BrokerLookup

    /** 조회가 실패했다. 모르는 채로 둔다. */
    data object Error : BrokerLookup
}

/**
 * 주문 포트. 구현은 2단계에 `PaperBroker` 하나다. 토스 주문 어댑터는 ADR-0016을 통과하기 전에는 만들지 않는다.
 * [submit]은 [OrderGateway]만 부른다(한도 검사와 비상 정지 확인을 거치는 유일한 길).
 */
interface Broker {
    /** 같은 orderId로 다시 부르면 처음 결과를 돌려준다(멱등). */
    fun submit(request: BrokerOrderRequest): BrokerSubmitResult

    fun cancel(orderId: OrderId): BrokerCancelResult

    fun openOrders(): List<BrokerOrderState>

    fun positions(): List<BrokerPosition>

    /** 대사용 조회. 찾음, 증권사가 모르는 주문, 조회 실패를 구별한다. */
    fun find(orderId: OrderId): BrokerLookup

    /** 지난 호출 이후 새로 체결된 것. */
    fun pollFills(): List<BrokerFill>
}

data class Quote(
    val price: BigDecimal,
    val at: Instant,
)

interface QuoteSource {
    fun lastPrice(
        symbol: Symbol,
        market: Market,
    ): Quote?

    /** [before] 이전에 끝난 일봉 종가 최근 [count]개, 오래된 것부터. */
    fun dailyCloses(
        symbol: Symbol,
        market: Market,
        before: LocalDate,
        count: Int,
    ): List<DailyClose>

    /**
     * [before] 이전에 끝난 일봉(시가·고가·저가·종가·거래량) 최근 [count]개, 오래된 것부터. 지지·저항선이 필요한 규칙(ADR-0020)이 쓴다.
     * 기본 구현은 일봉을 줄 수 없다는 뜻으로 빈 목록이다(그 규칙은 진입하지 않는다).
     */
    fun dailyCandles(
        symbol: Symbol,
        market: Market,
        before: LocalDate,
        count: Int,
    ): List<DailyCandle> = emptyList()

    /** 원/달러 환율과 그 값을 받은 시각. 낡은 값은 낡았다고 드러나게 시각을 그대로 둔다. */
    fun usdKrwQuote(): Quote

    /** 원/달러 환율. 신선도가 필요 없는 곳(평가, 표시)용이다. */
    fun usdKrw(): BigDecimal = usdKrwQuote().price
}

/** 시점 기준 입력. 구현은 [asOf] 이후에 생긴 값을 돌려주면 안 된다. */
interface JudgmentSource {
    /** decidedAt이 [notBefore] 이상 [asOf] 이하인 판정. */
    fun judgments(
        notBefore: Instant,
        asOf: Instant,
    ): List<JudgmentInput>

    fun nasdaqChangePct(asOf: Instant): IndicatorReading?
}

/**
 * 매매 의견 입력 (ADR-0021 10절). 읽는 곳은 DB 계약 뷰 `trading_opinion_v` 하나다. 시점 기준이다: 의견 시각이 [asOf]보다 늦은 것은 돌려주지 않는다.
 * 읽지 못하면 예외를 던지고, 부르는 쪽이 "없음"으로 본다(의견 경로는 사지 않는다).
 */
fun interface OpinionSource {
    fun opinions(
        notBefore: Instant,
        asOf: Instant,
    ): List<com.traid.trading.command.domain.vo.OpinionInput>

    companion object {
        val NONE = OpinionSource { _, _ -> emptyList() }
    }
}

/** 시장 분위기 입력. 읽는 곳은 DB 계약 뷰 `trading_mood_v` 하나다. 시점 기준이다. 읽지 못하면 예외(관문 대상 경로는 `mood_unavailable`). */
fun interface MoodSource {
    fun moods(asOf: Instant): List<com.traid.trading.command.domain.vo.MoodInput>

    companion object {
        val NONE = MoodSource { emptyList() }
    }
}

fun interface WatchlistSource {
    fun watchlist(): List<Instrument>
}

/** 비상 정지 DB 상태. 화면(app API)이 쓰고 engine이 읽는다. */
interface KillSwitchStore {
    /** 줄이 없으면 null(읽는 쪽이 정지로 본다). 읽지 못하면 예외. */
    fun read(): KillSwitchState?

    fun write(
        state: KillSwitchState,
        by: String,
        at: Instant,
    )

    /**
     * [expected](방금 읽은 줄)와 같을 때만(단계와 변경 시각이 같다) 쓴다. 읽은 뒤 사용자가 바꿨다면 쓰지 않고 false다.
     * 줄이 없었으면([expected]가 null) 줄이 아직 없을 때만 넣는다.
     */
    fun writeIfUnchanged(
        expected: KillSwitchState?,
        state: KillSwitchState,
        by: String,
        at: Instant,
    ): Boolean
}

/** 비상 정지를 쓰는 쪽. 읽는 쪽은 [KillSwitch]다. */
class KillSwitchService(
    private val store: KillSwitchStore,
    private val clock: java.time.Clock,
) {
    fun pauseEntries(reason: String = "entries paused from screen") =
        store.write(KillSwitchState(KillLevel.PAUSE_ENTRIES, reason, clock.instant(), "db"), "app", clock.instant())

    fun halt(reason: String = "halted from screen") =
        store.write(KillSwitchState(KillLevel.HALT, reason, clock.instant(), "db"), "app", clock.instant())

    fun resume() = store.write(KillSwitchState(KillLevel.NONE, null, clock.instant()), "app", clock.instant())
}

/** 비상 정지 읽기. 쓰는 쪽(화면, engine 로컬 명령)은 infra가 맡는다. 읽지 못하면 정지로 본다. */
fun interface KillSwitch {
    fun state(): KillSwitchState
}

/** 휴장일 판단. 정규장 시간은 `common.MarketSessions`를 쓴다. */
fun interface TradingCalendar {
    fun isTradingDay(
        market: Market,
        date: LocalDate,
    ): Boolean
}

fun interface OrderIdGenerator {
    fun next(): OrderId
}

data class EngineStatus(
    val mode: com.traid.trading.command.domain.vo.TradingMode,
    val killSwitch: KillSwitchState,
    val lastCycleAt: Instant?,
    val lastCycleSummary: String?,
    /** 엔진 프로세스가 마지막으로 살아 있다고 쓴 시각. */
    val heartbeatAt: Instant? = null,
    val rulesVersion: String? = null,
    val rulesHash: String? = null,
    val tossConfigured: Boolean? = null,
    /** 신규 진입이 막힌 이유(토스 키 없음 등). 막히지 않았으면 null. */
    val entriesDisabledReason: String? = null,
    /** 입력별 신선도. true면 기준 시간보다 오래됐다. */
    val staleInputs: Map<String, Boolean> = emptyMap(),
    /** 사람이 봐야 하는 일: 풀리지 않은 UNKNOWN 주문, 반복 거절된 청산 주문, 순환 단계 실패. */
    val alerts: List<String> = emptyList(),
    /** 마지막 순환의 후보 선정 결과(ADR-0018 보강 5). 아직 순환이 없으면 null. */
    val selection: SelectionStatus? = null,
)

/** 한 시장의 지수 구성 종목 상태. 시각은 구성 종목을 마지막으로 받은 시각이다. */
data class MembershipStatus(
    val market: Market,
    val usable: Boolean,
    val reason: String?,
    val refreshedAt: Instant?,
    val memberCount: Int,
)

/**
 * 마지막 순환의 후보 선정 숫자. 비밀값은 없다.
 * [qualified]는 진입 조건을 채운 판정이 있는 종목 수, [passedMembership]은 그 가운데 매매 대상(지수 구성 종목)인 종목 수,
 * [entered]는 주문이 나간 종목 수, [rejected]는 qualified 가운데 들어가지 못한 종목 수이고 [rejections]가 사유별로 센다.
 */
data class SelectionStatus(
    val scope: String,
    val at: Instant,
    val markets: List<MembershipStatus>,
    val candidates: List<String>,
    val maxCandidates: Int,
    val qualified: Int,
    val passedMembership: Int,
    val entered: Int,
    val rejected: Int,
    val rejections: Map<String, Int>,
    /** 이번 순환에는 후보를 평가하지 않았다(전체 정지, 평가 실패). 이유가 있으면 위 숫자는 모두 비어 있다. */
    val notEvaluated: String? = null,
    /** 진입 경로별 숫자(ADR-0020). 위 숫자는 판정 경로(A)의 것이고, 경로 B(돌파)와 C(의견)는 여기에만 있다. */
    val paths: List<PathStatus> = emptyList(),
    /** 시장별 분위기와 관문 결과(ADR-0021). 관문이 꺼져 있으면 비어 있다. */
    val moods: List<MoodStatus> = emptyList(),
)

/** 한 시장의 오늘 분위기와 관문 결과. [state]는 RISK_ON, NEUTRAL, RISK_OFF, UNKNOWN, 없으면 UNAVAILABLE이다. */
data class MoodStatus(
    val market: Market,
    val state: String,
    val sessionDate: LocalDate?,
    val messageId: String?,
    /** 관문이 의견 경로의 신규 매수에 준 배수(막히면 0). */
    val factor: BigDecimal,
    /** 막혔으면 사유(mood_risk_off, mood_unavailable). */
    val blockedReason: String?,
)

/** 진입 경로 하나의 마지막 순환 숫자. 꺼진 경로는 [enabled]가 false이고 숫자는 0이다. */
data class PathStatus(
    /** 규칙 ID(`entry.judgment_sma`, `entry.breakout`). */
    val id: String,
    val enabled: Boolean,
    val candidates: Int,
    val entered: Int,
    val rejected: Int,
    val rejections: Map<String, Int>,
    /** 돌파 경로의 하루 한 번 훑기 상태(시장별). 판정 경로는 비어 있다. */
    val scans: List<ScanStatus> = emptyList(),
)

/** 한 시장의 돌파 훑기. [barDate]는 신호를 본 마지막 완결된 일봉의 날짜다. */
data class ScanStatus(
    val market: Market,
    val barDate: java.time.LocalDate,
    val finished: Boolean,
    /** 훑을 종목 수(상한 적용 뒤), 지금까지 훑은 수, 신호 수. */
    val total: Int,
    val scanned: Int,
    val hits: Int,
    val rejections: Map<String, Int>,
    val finishedAt: Instant?,
)

/** 주문 단계에서 생긴 탈락 사유의 이름(상태 표시용). 후보 선정과 평가의 사유는 도메인 `Rejection`이다. */
object StatusReason {
    const val LIMIT_PREFIX = "limit:"
    const val BROKER_REJECTED = "broker_rejected"
    const val ENTRIES_BLOCKED = "entries_blocked"

    /** 의견 경로(C)의 의견이나 분위기를 계약 뷰에서 읽지 못했다(의견 경로만 사지 않는다). */
    const val OPINION_INPUT_UNREADABLE = "opinion_input_unreadable"
}

/** 지수 구성 종목을 읽는 포트. 읽지 못하면 예외를 던진다(읽는 쪽이 "없음"으로 본다). */
fun interface IndexMembershipSource {
    fun read(): IndexMembership
}

interface EngineStatusStore {
    fun save(status: EngineStatus)

    fun find(): EngineStatus?
}

/**
 * 여러 애그리거트(주문, 보유 종목, 하루 장부)를 함께 바꾸는 쓰기를 한 트랜잭션으로 묶는다.
 * "트랜잭션 하나에 애그리거트 하나" 원칙의 의도된 예외다(ADR-0018): 체결은 셋을 한꺼번에 바꿔야 하고 DB는 로컬 하나다.
 */
interface TransactionRunner {
    fun <T> inTransaction(block: () -> T): T

    /** 메모리 저장소와 백테스트용. 트랜잭션이 없다. */
    object PassThrough : TransactionRunner {
        override fun <T> inTransaction(block: () -> T): T = block()
    }
}
