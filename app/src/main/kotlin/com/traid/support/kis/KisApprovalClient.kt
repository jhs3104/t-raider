package com.traid.support.kis

import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import org.springframework.http.MediaType
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException

/**
 * 웹소켓 접속키 발급(POST /oauth2/Approval). 접속키는 24시간 쓴다.
 * 예외 메시지에는 경로와 상태 코드만 담고 키·접속키·원본 예외는 담지 않는다.
 */
class KisApprovalClient(
    private val props: TraidProperties.Kis,
    private val http: RestClient,
) {
    fun approvalKey(): String {
        KisOrderPathGuard.check(PATH)
        check(props.enabled) { "한투 키가 설정되지 않았다" }
        val request =
            HttpClients.json.writeValueAsString(
                mapOf("grant_type" to "client_credentials", "appkey" to props.appKey, "secretkey" to props.appSecret),
            )
        val body =
            try {
                http
                    .post()
                    .uri(PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .body(String::class.java)
            } catch (e: RestClientException) {
                val status = (e as? RestClientResponseException)?.statusCode?.value()
                throw IllegalStateException("한투 요청 실패: $PATH ${e.javaClass.simpleName}" + (status?.let { " status=$it" } ?: ""))
            }
        val key =
            try {
                body?.let {
                    HttpClients.json
                        .readTree(it)
                        .path("approval_key")
                        .asString()
                }
            } catch (e: RuntimeException) {
                null
            }
        return key?.takeIf { it.isNotBlank() } ?: throw IllegalStateException("한투 요청 실패: $PATH 접속키 없음")
    }

    private companion object {
        const val PATH = "/oauth2/Approval"
    }
}
