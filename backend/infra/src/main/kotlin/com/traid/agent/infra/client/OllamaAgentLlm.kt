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

/**
 * 에이전트의 로컬 LLM(Ollama, ADR-0021 2절). `think: false`, `temperature: 0`, `format`으로 스키마를 건다([OllamaChat]).
 * 호출은 모두 [LocalLlmGate]를 지난다. 어느 일이 어느 등급인지는 여기서 정한다: 분위기 P0, 의견(보유) P1, 공시 판정 P2, 의견(나머지) P3.
 * 응답은 글자 그대로 받아서 JSON으로 읽어 본다. 읽히지 않아도 버린 출력으로 남길 수 있게 글자를 함께 돌려준다.
 */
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
                // 오류 응답이나 content가 없는 응답: 출력을 받지 못했다.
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
            }

        /** JSON으로 읽어 Map·List·BigDecimal·String·Boolean으로 바꾼다. 읽히지 않으면 null. */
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
