package com.traid.judgment.infra.client

import com.traid.judgment.command.application.DecisionModel
import com.traid.judgment.command.application.JudgmentInput
import com.traid.judgment.command.application.ModelAnswer
import com.traid.judgment.command.application.ModelUnreachableException
import com.traid.support.http.HttpClients
import org.springframework.http.MediaType
import org.springframework.web.client.ResourceAccessException
import tools.jackson.databind.JsonNode
import java.time.Duration

/** api-key는 헤더로만 보내고 예외 메시지나 로그에 쓰지 않는다. */
class SystemOneDecisionModel(
    override val modelId: String,
    private val baseUrl: String,
    private val apiKey: String,
    readTimeout: Duration = DEFAULT_TIMEOUT,
    private val model: String = "",
) : DecisionModel {
    override val promptVersion: String = SystemOneProtocol.PROMPT_VERSION
    override val enabled: Boolean get() = baseUrl.isNotBlank()

    private val client by lazy { HttpClients.restClient(baseUrl, readTimeout) }

    override fun judge(input: JudgmentInput): ModelAnswer {
        val response =
            try {
                client
                    .post()
                    .uri(SystemOneProtocol.PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .headers { if (apiKey.isNotBlank()) it.setBearerAuth(apiKey) }
                    .body(SystemOneProtocol.request(input, model))
                    .retrieve()
                    .body(JsonNode::class.java)
            } catch (e: ResourceAccessException) {
                throw ModelUnreachableException("$modelId unreachable: ${(e.cause ?: e).javaClass.simpleName}")
            }
        val (verdict, probabilities) = SystemOneProtocol.parse(response)
        return ModelAnswer(verdict, probabilities, null)
    }

    companion object {
        val DEFAULT_TIMEOUT: Duration = Duration.ofSeconds(15)
    }
}
