package com.traid.agent.command.application

import com.traid.agent.command.domain.entity.AgentRejection
import com.traid.agent.command.domain.repository.AgentRejectionRepository
import com.traid.agent.command.domain.vo.AgentKind
import com.traid.agent.command.domain.vo.AgentPrompt
import com.traid.agent.command.domain.vo.OpinionTriggerConfig
import com.traid.agent.command.domain.vo.RejectionReason
import com.traid.agent.command.domain.vo.TriggerPlan
import com.traid.agent.command.domain.vo.Validation
import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/**
 * 에이전트의 일. 로컬 LLM 문의 등급은 infra가 이 값으로 정한다(분위기 P0, 의견(보유) P1, 공시 판정 P2, 의견(나머지) P3).
 */
enum class AgentWork { MOOD, OPINION_HELD, DISCLOSURE, OPINION_OTHER }

/** 로컬 LLM에 보내는 한 번의 요청. 지시는 [system], 데이터는 [user](JSON으로 보낸다). [format]은 출력 스키마다. */
data class LlmRequest(
    val work: AgentWork,
    val system: String,
    val user: Map<String, Any?>,
    val format: Map<String, Any>,
)

sealed interface LlmReply {
    val latencyMs: Int

    /** 응답을 받았다. [parsed]는 JSON으로 읽은 값이고 읽히지 않으면 null이다. */
    data class Answered(
        val raw: String,
        val parsed: Any?,
        override val latencyMs: Int,
    ) : LlmReply

    /** 응답을 받지 못했다(꺼짐, 연결 거부, 시간 초과). */
    data class Failed(
        val reason: RejectionReason,
        override val latencyMs: Int,
    ) : LlmReply
}

/** 에이전트가 쓰는 로컬 LLM(Ollama). 모델 ID는 `ollama:<OLLAMA_MODEL>`이다. 키가 비면 [enabled]가 false다. */
interface AgentLlm {
    val modelId: String
    val enabled: Boolean

    fun chat(request: LlmRequest): LlmReply
}

/** 휴장일 판단. 정규장 시간은 `common.MarketSessions`를 쓴다. */
fun interface MarketCalendar {
    fun isTradingDay(
        market: Market,
        date: LocalDate,
    ): Boolean

    companion object {
        val WEEKDAYS =
            MarketCalendar { _, d -> d.dayOfWeek != java.time.DayOfWeek.SATURDAY && d.dayOfWeek != java.time.DayOfWeek.SUNDAY }
    }
}

/** 설정 `traid.agent.*` (ADR-0021 8절). 값은 infra가 채운다. */
data class AgentSettings(
    val disclosureThreshold: BigDecimal = BigDecimal("0.6"),
    val moodThreshold: BigDecimal = BigDecimal("0.6"),
    val krMoodAt: LocalTime = LocalTime.of(8, 30),
    val usBeforeOpen: Duration = Duration.ofMinutes(60),
    val llmDeadlineBeforeOpen: Duration = Duration.ofMinutes(10),
    val opinionThreshold: BigDecimal = BigDecimal("0.6"),
    val trigger: OpinionTriggerConfig = OpinionTriggerConfig(),
    /** 공시 판정이 거슬러 보는 기간(묶음 첫 기사 발행 기준). */
    val disclosureLookback: Duration = Duration.ofHours(24),
    val disclosureMaxPerRun: Int = 10,
    val disclosureMaxAttempts: Int = 2,
    /** 그림자 협의(ADR-0022 8절 1단계)를 돌리는가. 끄면 한 번짜리 의견만 나온다. */
    val deliberationEnabled: Boolean = true,
    /** 한 순환에 여는 협의의 상한(ADR-0022 6절). 한 번짜리 의견의 상한(`trigger.maxPerCycle`)과 따로다. */
    val deliberationMaxPerCycle: Int = 3,
) {
    init {
        require(deliberationMaxPerCycle >= 1) { "deliberation max-per-cycle" }
    }
}

/** 한 번 부르고 검증한 결과. 실패는 이미 버린 출력으로 남겼다. */
sealed interface AgentCall {
    data class Ok(
        val valid: Validation.Valid,
        val latencyMs: Int,
        /** 받은 글자 그대로(코드가 한 번 더 검사해 버릴 때 앞 500자를 남긴다). */
        val raw: String = "",
    ) : AgentCall

    data class Rejected(
        val reason: RejectionReason,
    ) : AgentCall
}

/**
 * LLM을 부르고 고정 출력 스키마로 다시 검사한다 (ADR-0021 4절). 어긋나면 메시지를 만들지 않고 [AgentRejectionRepository]에 남긴다.
 * 자르거나 고쳐서 살리지 않는다.
 */
class AgentCaller(
    private val llm: AgentLlm,
    private val rejections: AgentRejectionRepository,
    private val clock: Clock,
) {
    fun call(
        agent: AgentKind,
        prompt: AgentPrompt,
        work: AgentWork,
        user: Map<String, Any?>,
        market: Market,
        symbol: Symbol?,
        triggerRef: String,
        inputHash: String,
    ): AgentCall {
        val reply =
            try {
                llm.chat(LlmRequest(work, prompt.system, user, prompt.schema.format()))
            } catch (e: Exception) {
                LlmReply.Failed(RejectionReason.UNREACHABLE, 0)
            }
        return when (reply) {
            is LlmReply.Failed -> {
                reject(agent, prompt, market, symbol, triggerRef, inputHash, reply.reason, null)
                AgentCall.Rejected(reply.reason)
            }
            is LlmReply.Answered ->
                when (val v = prompt.schema.validate(reply.parsed)) {
                    is Validation.Valid -> AgentCall.Ok(v, reply.latencyMs, reply.raw)
                    is Validation.Invalid -> {
                        reject(agent, prompt, market, symbol, triggerRef, inputHash, v.reason, reply.raw)
                        AgentCall.Rejected(v.reason)
                    }
                }
        }
    }

    fun reject(
        agent: AgentKind,
        prompt: AgentPrompt,
        market: Market,
        symbol: Symbol?,
        triggerRef: String,
        inputHash: String?,
        reason: RejectionReason,
        raw: String?,
    ) {
        try {
            rejections.record(
                AgentRejection(
                    UUID.randomUUID(),
                    agent,
                    llm.modelId,
                    prompt.version,
                    market,
                    symbol,
                    triggerRef.take(120),
                    inputHash,
                    reason,
                    AgentRejection.excerpt(raw),
                    clock.instant(),
                ),
            )
        } catch (_: Exception) {
            // 운영 기록을 못 남겨도 메시지를 만들지 않는 것은 같다.
        }
    }
}

/** 의견 대기열과 분위기 실행의 마지막 상태(메모리). 상태 화면이 읽는다. 대기열 자체는 DB에서 다시 만들 수 있으므로 저장하지 않는다. */
class AgentStatusBoard {
    data class OpinionScan(
        val at: Instant,
        val enabled: Boolean,
        val plan: TriggerPlan?,
        val saved: Int,
        val rejected: Int,
        val failure: String?,
    )

    private val lastScan = AtomicReference<OpinionScan?>(null)
    private val totals = AtomicReference(Totals())

    /** 이 프로세스가 켜진 뒤의 합계. 늦음·넘침 수는 대기열을 매번 다시 만들므로 마지막 훑기의 값([lastScan])으로 본다. */
    data class Totals(
        val scans: Long = 0,
        val opinions: Long = 0,
        val rejected: Long = 0,
    )

    fun record(scan: OpinionScan) {
        lastScan.set(scan)
        totals.updateAndGet {
            it.copy(
                scans = it.scans + 1,
                opinions = it.opinions + scan.saved,
                rejected = it.rejected + scan.rejected,
            )
        }
    }

    fun lastScan(): OpinionScan? = lastScan.get()

    /** 그림자 협의 훑기 한 번(ADR-0022). [waiting]은 협의를 기다리는 한 번짜리 의견 수, [givenUp]은 다시 할 횟수를 다 쓴 것. */
    data class DeliberationScan(
        val at: Instant,
        val enabled: Boolean,
        val waiting: Int,
        val started: Int,
        val completed: Int,
        val closed: Int,
        val givenUp: Int,
        val failure: String?,
    )

    private val lastDeliberation = AtomicReference<DeliberationScan?>(null)

    fun record(scan: DeliberationScan) = lastDeliberation.set(scan)

    fun lastDeliberation(): DeliberationScan? = lastDeliberation.get()

    fun totals(): Totals = totals.get()
}
