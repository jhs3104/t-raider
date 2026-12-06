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

/** 로컬 LLM 등급: TEAM_MEETING·MOOD P0, OPINION_HELD P1, DISCLOSURE P2, OPINION_OTHER P3. 회의 시간에는 회의를 먼저 처리한다(ADR-0037 3절). */
enum class AgentWork { MOOD, OPINION_HELD, DISCLOSURE, OPINION_OTHER, TEAM_MEETING }

/** 지시는 [system], 데이터는 [user]로 나눈다. [format]은 출력 스키마다. */
data class LlmRequest(
    val work: AgentWork,
    val system: String,
    val user: Map<String, Any?>,
    val format: Map<String, Any>,
)

sealed interface LlmReply {
    val latencyMs: Int

    data class Answered(
        val raw: String,
        val parsed: Any?,
        override val latencyMs: Int,
    ) : LlmReply

    data class Failed(
        val reason: RejectionReason,
        override val latencyMs: Int,
    ) : LlmReply
}

/** 모델 ID는 `ollama:<OLLAMA_MODEL>`이다. */
interface AgentLlm {
    val modelId: String
    val enabled: Boolean

    fun chat(request: LlmRequest): LlmReply
}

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

data class AgentSettings(
    val disclosureThreshold: BigDecimal = BigDecimal("0.6"),
    val moodThreshold: BigDecimal = BigDecimal("0.6"),
    val krMoodAt: LocalTime = LocalTime.of(8, 30),
    val usBeforeOpen: Duration = Duration.ofMinutes(60),
    val llmDeadlineBeforeOpen: Duration = Duration.ofMinutes(10),
    val opinionThreshold: BigDecimal = BigDecimal("0.6"),
    val trigger: OpinionTriggerConfig = OpinionTriggerConfig(),
    val disclosureLookback: Duration = Duration.ofHours(24),
    val disclosureMaxPerRun: Int = 10,
    val disclosureMaxAttempts: Int = 2,
    val deliberationEnabled: Boolean = true,
    /** ADR-0022 6절. 한 번짜리 의견의 상한(`trigger.maxPerCycle`)과 따로다. */
    val deliberationMaxPerCycle: Int = 3,
) {
    init {
        require(deliberationMaxPerCycle >= 1) { "deliberation max-per-cycle" }
    }
}

sealed interface AgentCall {
    data class Ok(
        val valid: Validation.Valid,
        val latencyMs: Int,
        val raw: String = "",
    ) : AgentCall

    data class Rejected(
        val reason: RejectionReason,
    ) : AgentCall
}

/** ADR-0021 4절: 스키마에 어긋나면 메시지를 만들지 않고 [AgentRejectionRepository]에 남긴다. 자르거나 고쳐서 살리지 않는다. */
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
