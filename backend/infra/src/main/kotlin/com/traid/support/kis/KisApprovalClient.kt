package com.traid.support.kis

import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import com.traid.support.http.HttpFailures
import org.springframework.http.MediaType
import org.springframework.web.client.RestClient

/** 예외 메시지에 키·접속키·원본 예외를 담지 않는다. */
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
            HttpFailures.redacted("한투 요청 실패: $PATH") {
                http
                    .post()
                    .uri(PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .body(String::class.java)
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
