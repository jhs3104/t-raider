package com.traid.support.toss

import com.traid.support.http.HttpFailures
import org.springframework.http.MediaType
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.client.RestClient
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 토스는 클라이언트당 유효 토큰이 하나이고, 재발급하면 이전 토큰이 무효가 된다. 그래서 앱과 엔진이 저장소(DB)의 토큰을 같이 쓴다.
 * client_secret과 토큰은 로그와 예외 메시지에 넣지 않고, 원본 예외도 달지 않는다.
 */
class TossTokenCache(
    private val credentials: TossCredentialProvider,
    http: RestClient,
    private val clock: Clock,
    private val store: TossTokenStore = InMemoryTossTokenStore(),
) {
    private val issuer = TossTokenIssuer(http, clock)
    private val lock = ReentrantLock()

    @Volatile
    private var token: StoredToken? = null

    @Volatile
    private var memoryKey: String? = null

    private val lastIssuedAt = java.util.concurrent.ConcurrentHashMap<String, Instant>()

    fun token(): String {
        val cred = checkNotNull(credentials.current()) { "토스 키가 설정되지 않았다" }
        fresh(cred)?.let { return it }
        return lock.withLock { fresh(cred) ?: obtain(cred, null, null) }
    }

    fun replace(rejected: String): String {
        val cred = checkNotNull(credentials.current()) { "토스 키가 설정되지 않았다" }
        return lock.withLock {
            val memoryIssuedAt = token?.takeIf { it.accessToken == rejected }?.issuedAt
            if (memoryIssuedAt != null) token = null
            fresh(cred)?.takeIf { it != rejected } ?: obtain(cred, rejected, memoryIssuedAt)
        }
    }

    private fun fresh(cred: TossCredential): String? =
        token?.takeIf { memoryKey == TossClientKey.of(cred.clientId) && usable(it) }?.accessToken

    private fun usable(t: StoredToken) = clock.instant().isBefore(t.expiresAt.minus(REFRESH_MARGIN))

    private fun usable(
        t: StoredToken?,
        rejected: String?,
    ) = t != null && usable(t) && t.accessToken != rejected

    private fun obtain(
        cred: TossCredential,
        rejected: String?,
        memoryIssuedAt: Instant?,
    ): String {
        val clientKey = TossClientKey.of(cred.clientId)
        val stored = store.read(clientKey)
        if (stored != null && usable(stored, rejected)) return remember(clientKey, stored)
        val result =
            store.locked(clientKey) { current ->
                when {
                    current != null && usable(current, rejected) -> current
                    // 방금 받은 토큰이 바로 거절됐다면 같은 키를 다른 곳에서도 쓰는 것이다. 다시 발급하면 서로 무효로 만든다.
                    rejected != null && tooFresh((if (current?.accessToken == rejected) current.issuedAt else memoryIssuedAt)) ->
                        throw IllegalStateException("토스 토큰이 발급 직후 거절됐다. 같은 키를 다른 곳에서 쓰는지 확인하라(재발급하지 않는다)")
                    tooFresh(lastIssuedAt[clientKey]) ->
                        throw IllegalStateException("토스 토큰을 방금 발급했다. 잠시 뒤 다시 시도하라(같은 키를 다른 곳에서 쓰는지 확인하라)")
                    else -> issuer.issue(cred.clientId, cred.clientSecret).also { lastIssuedAt[clientKey] = it.issuedAt }
                }
            }
        return remember(clientKey, result)
    }

    private fun tooFresh(issuedAt: Instant?) = issuedAt != null && clock.instant().isBefore(issuedAt.plus(REISSUE_FLOOR))

    private fun remember(
        clientKey: String,
        t: StoredToken,
    ): String {
        token = t
        memoryKey = clientKey
        return t.accessToken
    }

    private companion object {
        val REFRESH_MARGIN: Duration = Duration.ofSeconds(60)

        val REISSUE_FLOOR: Duration = Duration.ofSeconds(60)
    }
}

/** 예외에 키도 토큰도 담지 않는다. */
class TossTokenIssuer(
    private val http: RestClient,
    private val clock: Clock,
) {
    fun issue(
        clientId: String,
        clientSecret: String,
    ): StoredToken {
        val form =
            LinkedMultiValueMap<String, String>().apply {
                add("grant_type", "client_credentials")
                add("client_id", clientId)
                add("client_secret", clientSecret)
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
}
