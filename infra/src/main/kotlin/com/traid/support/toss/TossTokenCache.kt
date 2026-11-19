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
 * 클라이언트당 유효 토큰은 하나이고 재발급하면 이전 토큰이 무효가 된다. 앱과 매매 엔진이 같은 토큰을 쓰도록
 * 저장소(DB)를 공유한다. 순서는 메모리 -> 저장소 읽기 -> 저장소 줄 잠금 후 재확인과 발급이다.
 * 만료 60초 전까지 재사용한다. 키가 비어 있으면 저장소도 HTTP도 건드리지 않는다.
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

    /** 키마다 마지막으로 발급한 시각. 던진 뒤에도 남아 재발급 하한을 지킨다. */
    private val lastIssuedAt = java.util.concurrent.ConcurrentHashMap<String, Instant>()

    fun token(): String {
        val cred = checkNotNull(credentials.current()) { "토스 키가 설정되지 않았다" }
        fresh(cred)?.let { return it }
        return lock.withLock { fresh(cred) ?: obtain(cred, null, null) }
    }

    /**
     * 서버가 401로 거절한 토큰을 버리고 쓸 토큰을 돌려준다. 그사이 메모리나 저장소에 다른 토큰이 있으면 재발급 없이 그것을 쓰고,
     * 저장소의 토큰도 거절당한 것과 같을 때만 줄을 잠그고 다시 발급한다.
     */
    fun replace(rejected: String): String {
        val cred = checkNotNull(credentials.current()) { "토스 키가 설정되지 않았다" }
        return lock.withLock {
            // 저장소에 못 남기는 토큰도 발급 시각을 기억해서 재발급 하한을 지킨다.
            val memoryIssuedAt = token?.takeIf { it.accessToken == rejected }?.issuedAt
            if (memoryIssuedAt != null) token = null
            fresh(cred)?.takeIf { it != rejected } ?: obtain(cred, rejected, memoryIssuedAt)
        }
    }

    /** 메모리 토큰은 지금 키로 발급한 것일 때만 쓴다(키가 바뀌면 버린다). */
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
                    // 이 캐시가 방금 발급했다면(저장하지 못해 잠금 안에서 current가 비어도, 401 없이 token()으로 다시 와도) 또 발급하지 않는다.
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

        /** 발급한 지 이 시간이 안 된 토큰이 401을 받아도 다시 발급하지 않는다. */
        val REISSUE_FLOOR: Duration = Duration.ofSeconds(60)
    }
}

/** 토큰 발급 HTTP 한 번. 저장과 잠금은 호출하는 쪽이 한다. 예외에는 키도 토큰도 담지 않는다. */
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
