package com.traid.support.toss

import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpFailures
import org.springframework.http.MediaType
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.client.RestClient
import java.time.Clock
import java.time.Duration
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 클라이언트당 유효 토큰은 하나이고 재발급하면 이전 토큰이 무효가 된다. 앱과 매매 엔진이 같은 토큰을 쓰도록
 * 저장소(DB)를 공유한다. 순서는 메모리 -> 저장소 읽기 -> 저장소 줄 잠금 후 재확인과 발급이다.
 * 만료 60초 전까지 재사용한다. 키가 비어 있으면 저장소도 HTTP도 건드리지 않는다.
 * client_secret과 토큰은 로그와 예외 메시지에 넣지 않고, 원본 예외도 달지 않는다.
 */
class TossTokenCache(
    private val props: TraidProperties.Toss,
    private val http: RestClient,
    private val clock: Clock,
    private val store: TossTokenStore = InMemoryTossTokenStore(),
) {
    private val lock = ReentrantLock()

    @Volatile
    private var token: StoredToken? = null

    private val clientKey: String by lazy { TossClientKey.of(props.clientId) }

    fun token(): String {
        check(props.enabled) { "토스 키가 설정되지 않았다" }
        fresh()?.let { return it }
        return lock.withLock { fresh() ?: obtain(rejected = null) }
    }

    /**
     * 서버가 401로 거절한 토큰을 버리고 쓸 토큰을 돌려준다. 그사이 메모리나 저장소에 다른 토큰이 있으면 재발급 없이 그것을 쓰고,
     * 저장소의 토큰도 거절당한 것과 같을 때만 줄을 잠그고 다시 발급한다.
     */
    fun replace(rejected: String): String {
        check(props.enabled) { "토스 키가 설정되지 않았다" }
        return lock.withLock {
            if (token?.accessToken == rejected) token = null
            fresh()?.takeIf { it != rejected } ?: obtain(rejected)
        }
    }

    private fun fresh(): String? = token?.takeIf { usable(it) }?.accessToken

    private fun usable(t: StoredToken) = clock.instant().isBefore(t.expiresAt.minus(REFRESH_MARGIN))

    private fun usable(
        t: StoredToken?,
        rejected: String?,
    ) = t != null && usable(t) && t.accessToken != rejected

    private fun obtain(rejected: String?): String {
        val stored = store.read(clientKey)
        if (stored != null && usable(stored, rejected)) return remember(stored)
        val result = store.locked(clientKey) { current -> if (current != null && usable(current, rejected)) current else issue() }
        return remember(result)
    }

    private fun remember(t: StoredToken): String {
        token = t
        return t.accessToken
    }

    private fun issue(): StoredToken {
        val form =
            LinkedMultiValueMap<String, String>().apply {
                add("grant_type", "client_credentials")
                add("client_id", props.clientId)
                add("client_secret", props.clientSecret)
            }
        val body =
            HttpFailures.redacted("토스 토큰 발급 실패:") {
                http
                    .post()
                    .uri("/oauth2/token")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(String::class.java)
            }
        val root = HttpFailures.parseJson(body, "토스 토큰 발급 실패: 빈 응답")
        val value = root.path("access_token").asString("")
        check(value.isNotBlank()) { "토스 토큰 발급 실패: access_token 없음" }
        val expiresIn = root.path("expires_in").asLong(0)
        val now = clock.instant()
        return StoredToken(value, now.plusSeconds(expiresIn), now)
    }

    private companion object {
        val REFRESH_MARGIN: Duration = Duration.ofSeconds(60)
    }
}
