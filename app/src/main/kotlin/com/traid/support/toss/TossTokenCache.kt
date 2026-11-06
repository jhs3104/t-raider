package com.traid.support.toss

import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import org.springframework.http.MediaType
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 클라이언트당 유효 토큰은 하나이고 재발급하면 이전 토큰이 무효가 된다.
 * 만료 60초 전까지 재사용하고, 발급은 잠금으로 직렬화해서 동시에 두 번 발급하지 않는다.
 * client_secret과 토큰은 예외 메시지에 넣지 않고, 원본 예외도 달지 않는다.
 */
class TossTokenCache(
    private val props: TraidProperties.Toss,
    private val http: RestClient,
    private val clock: Clock,
) {
    private val lock = ReentrantLock()

    @Volatile
    private var token: Issued? = null

    private class Issued(
        val value: String,
        val refreshAt: Instant,
    )

    fun token(): String {
        fresh()?.let { return it }
        return lock.withLock { fresh() ?: issue() }
    }

    /**
     * 서버가 401로 거절한 토큰을 버린다. 그사이 다른 호출이 이미 새 토큰을 받았으면 그 토큰은 두고,
     * 거절당한 토큰이 아직 캐시에 있을 때만 지운다.
     */
    fun invalidate(rejected: String) {
        lock.withLock {
            if (token?.value == rejected) token = null
        }
    }

    private fun fresh(): String? = token?.takeIf { clock.instant().isBefore(it.refreshAt) }?.value

    private fun issue(): String {
        val form =
            LinkedMultiValueMap<String, String>().apply {
                add("grant_type", "client_credentials")
                add("client_id", props.clientId)
                add("client_secret", props.clientSecret)
            }
        val body =
            try {
                http
                    .post()
                    .uri("/oauth2/token")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(String::class.java)
            } catch (e: RestClientException) {
                val status = (e as? RestClientResponseException)?.statusCode?.value()
                throw IllegalStateException("토스 토큰 발급 실패: ${e.javaClass.simpleName}" + (status?.let { " status=$it" } ?: ""))
            }
        val root = body?.let { HttpClients.json.readTree(it) } ?: throw IllegalStateException("토스 토큰 발급 실패: 빈 응답")
        val value = root.path("access_token").asString("")
        check(value.isNotBlank()) { "토스 토큰 발급 실패: access_token 없음" }
        val expiresIn = root.path("expires_in").asLong(0)
        token = Issued(value, clock.instant().plusSeconds(expiresIn).minus(REFRESH_MARGIN))
        return value
    }

    private companion object {
        val REFRESH_MARGIN: Duration = Duration.ofSeconds(60)
    }
}
