package com.traid.support.http

import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.JsonNode

/** 키나 토큰이 URL·본문에 들어갈 수 있어 원본 예외를 달지 않는다. 예외 종류와 상태 코드만 남긴다. */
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

    fun parseJson(
        body: String?,
        emptyMessage: String,
    ): JsonNode = body?.let { HttpClients.json.readTree(it) } ?: throw IllegalStateException(emptyMessage)
}
