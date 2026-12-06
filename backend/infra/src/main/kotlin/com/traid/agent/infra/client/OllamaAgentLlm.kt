package com.traid.agent.infra.client

import com.traid.agent.command.application.AgentLlm
import com.traid.agent.command.application.AgentWork
import com.traid.agent.command.application.LlmReply
import com.traid.agent.command.application.LlmRequest
import com.traid.agent.command.domain.vo.RejectionReason
import com.traid.support.http.HttpClients
import com.traid.support.ollama.LlmPriority
import com.traid.support.ollama.LocalLlmGate
import com.traid.support.ollama.OllamaChat
import org.springframework.web.client.ResourceAccessException
import tools.jackson.databind.JsonNode
import java.net.SocketTimeoutException
import java.time.Duration

/** LocalLlmGate 등급(ADR-0021 12절, ADR-0037 3절): 회의·분위기 P0, 보유 종목 의견 P1, 공시 판정 P2, 나머지 의견 P3. */
class OllamaAgentLlm(
    private val baseUrl: String,
    private val modelName: String,
    private val gate: LocalLlmGate,
    readTimeout: Duration = OllamaChat.DEFAULT_TIMEOUT,
) : AgentLlm {
    override val modelId: String = "ollama:" + modelName.ifBlank { "unconfigured" }
    override val enabled: Boolean get() = baseUrl.isNotBlank() && modelName.isNotBlank()

    private val client by lazy { OllamaChat.client(baseUrl, readTimeout) }

    override fun chat(request: LlmRequest): LlmReply {
        if (!enabled) return LlmReply.Failed(RejectionReason.UNREACHABLE, 0)
        val started = System.nanoTime()

        fun elapsed() =
            Duration
                .ofNanos(System.nanoTime() - started)
                .toMillis()
                .coerceAtMost(Int.MAX_VALUE.toLong())
                .toInt()
        val raw =
            try {
                OllamaChat.callRaw(client, modelName, request.system, request.user, request.format, gate, priorityOf(request.work))
            } catch (e: ResourceAccessException) {
                val timeout = generateSequence<Throwable>(e) { it.cause }.any { it is SocketTimeoutException }
                return LlmReply.Failed(if (timeout) RejectionReason.TIMEOUT else RejectionReason.UNREACHABLE, elapsed())
            } catch (e: Exception) {
                return LlmReply.Failed(RejectionReason.UNREACHABLE, elapsed())
            }
        return LlmReply.Answered(raw, parse(raw), elapsed())
    }

    companion object {
        fun priorityOf(work: AgentWork): LlmPriority =
            when (work) {
                AgentWork.MOOD -> LlmPriority.P0
                AgentWork.OPINION_HELD -> LlmPriority.P1
                AgentWork.DISCLOSURE -> LlmPriority.P2
                AgentWork.OPINION_OTHER -> LlmPriority.P3
                AgentWork.TEAM_MEETING -> LlmPriority.P0
            }

        fun parse(raw: String): Any? =
            try {
                plain(HttpClients.json.readTree(raw))
            } catch (e: Exception) {
                null
            }

        private fun plain(node: JsonNode): Any? =
            when {
                node.isObject -> node.properties().associate { it.key to plain(it.value) }
                // Jackson 3의 JsonNode.map은 노드 자신에 함수를 적용하므로(원소가 아니다) 원소를 번호로 읽는다.
                node.isArray -> (0 until node.size()).map { plain(node.get(it)) }
                node.isNumber -> node.decimalValue()
                node.isString -> node.asString()
                node.isBoolean -> node.booleanValue()
                else -> null
            }
    }
}
