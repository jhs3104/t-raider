package com.traid.support.http

import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.JsonNode

/**
 * 요청 실패를 비밀값 없는 예외로 바꾼다. 키나 토큰이 URL·본문에 들어가므로 원본 예외는 달지 않고
 * 예외 종류와 상태 코드만 남긴다. 모든 어댑터가 이 규칙 하나를 쓴다.
 */
object HttpFailures {
    fun <T> redacted(
        label: String,
        block: () -> T,
    ): T =
        try {
            block()
        } catch (e: RestClientException) {
            val status = (e as? RestClientResponseException)?.statusCode?.value()
            throw IllegalStateException("$label ${e.javaClass.simpleName}" + (status?.let { " status=$it" } ?: ""))
        }

    /** 응답 본문을 JSON으로 읽는다. 본문이 없으면 emptyMessage로 실패한다. */
    fun parseJson(
        body: String?,
        emptyMessage: String,
    ): JsonNode = body?.let { HttpClients.json.readTree(it) } ?: throw IllegalStateException(emptyMessage)
}
