package com.traid.support.toss

import org.springframework.dao.DataAccessException
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.security.MessageDigest
import java.sql.Timestamp
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** 저장한 토큰 한 줄. toString에 토큰 값을 드러내지 않는다. */
data class StoredToken(
    val accessToken: String,
    val expiresAt: Instant,
    val issuedAt: Instant,
) {
    override fun toString() = "StoredToken(accessToken=***, expiresAt=$expiresAt, issuedAt=$issuedAt)"
}

/** client_key는 client_id의 SHA-256 앞 16자리(16진수)다. id와 secret은 어디에도 저장하지 않는다. */
object TossClientKey {
    fun of(clientId: String): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(clientId.toByteArray(Charsets.UTF_8))
            .take(KEY_BYTES)
            .joinToString("") { "%02x".format(it) }

    private const val KEY_BYTES = 8
}

/**
 * 토스는 클라이언트당 유효 토큰이 하나이고 재발급하면 이전 토큰이 바로 무효가 된다.
 * 앱과 매매 엔진이 따로 도는 프로세스라 토큰을 저장소에서 같이 쓴다.
 */
interface TossTokenStore {
    /** 저장된 토큰. 없거나 자리표시자뿐이면 null. */
    fun read(clientKey: String): StoredToken?

    /**
     * 그 클라이언트의 줄을 잠그고 action을 실행한다. 잠금은 action이 끝날 때까지(저장 포함) 유지되어
     * 다른 프로세스는 기다렸다가 갱신된 값을 본다. action이 현재 값과 다른 토큰을 돌려주면 저장한다.
     */
    fun locked(
        clientKey: String,
        action: (current: StoredToken?) -> StoredToken,
    ): StoredToken

    /**
     * 발급한 토큰을 다른 프로세스가 볼 수 있게 남길 수 있는가. 못 남기면 앱과 엔진이 서로의 토큰을 무효로 만든다(발급할 때마다 이전 토큰이 죽는다).
     */
    fun canPersist(): Boolean = true
}

/** DataSource가 없을 때와 테스트에서 쓴다. 한 프로세스 안에서만 공유된다. */
class InMemoryTossTokenStore : TossTokenStore {
    private val tokens = ConcurrentHashMap<String, StoredToken>()
    private val locks = ConcurrentHashMap<String, ReentrantLock>()

    /** 한 프로세스 안에서만 공유된다. */
    override fun canPersist(): Boolean = false

    override fun read(clientKey: String): StoredToken? = tokens[clientKey]

    override fun locked(
        clientKey: String,
        action: (StoredToken?) -> StoredToken,
    ): StoredToken =
        locks.computeIfAbsent(clientKey) { ReentrantLock() }.withLock {
            val current = tokens[clientKey]
            val result = action(current)
            if (result != current) tokens[clientKey] = result
            result
        }
}

/**
 * toss_token 테이블 구현. 줄이 없으면 자리표시자(빈 토큰, 1970년 만료)를 먼저 넣고(별도 커밋, 중복은 무시),
 * 트랜잭션 안에서 SELECT ... FOR UPDATE로 잠근 뒤 action을 실행하고 갱신한다.
 * DB 오류는 SQL이나 값이 들어 있을 수 있어 예외 종류만 남긴 예외로 바꾼다.
 */
class JdbcTossTokenStore(
    private val jdbc: JdbcTemplate,
    txManager: PlatformTransactionManager,
    private val cipher: TossCredentialCipher,
) : TossTokenStore {
    private val tx = TransactionTemplate(txManager)

    override fun read(clientKey: String): StoredToken? =
        guarded {
            jdbc
                .query("select access_token, expires_at, issued_at from toss_token where client_key = ?", ROW, clientKey)
                .firstOrNull()
                ?.let(::open)
        }

    override fun locked(
        clientKey: String,
        action: (StoredToken?) -> StoredToken,
    ): StoredToken =
        guarded {
            ensureRow(clientKey)
            checkNotNull(
                tx.execute {
                    val row =
                        jdbc
                            .query(
                                "select access_token, expires_at, issued_at from toss_token where client_key = ? for update",
                                ROW,
                                clientKey,
                            ).firstOrNull()
                    val current = row?.let(::open)
                    val result = action(current)
                    val sealed = if (result != current) seal(result) else null
                    if (sealed != null) {
                        jdbc.update(
                            "update toss_token set access_token = ?, expires_at = ?, issued_at = ? where client_key = ?",
                            sealed,
                            Timestamp.from(result.expiresAt),
                            Timestamp.from(result.issuedAt),
                            clientKey,
                        )
                    }
                    result
                },
            )
        }

    /** 마스터 키가 있어서 토큰을 암호화해 남길 수 있는가. */
    override fun canPersist(): Boolean = seal(StoredToken("probe", Instant.EPOCH, Instant.EPOCH)) != null

    /** 토큰은 평문으로 두지 않는다. 마스터 키가 없으면 저장하지 않고(null) 저장소는 빈 것처럼 동작한다. */
    private fun seal(t: StoredToken): String? =
        try {
            cipher.encrypt(t.accessToken, createKey = false)
        } catch (e: CredentialCryptoException) {
            null
        }

    /** 빈 자리표시자이거나 풀 수 없으면 없는 것으로 본다. */
    private fun open(row: StoredToken): StoredToken? {
        if (row.accessToken.isBlank()) return null
        return try {
            row.copy(accessToken = cipher.decrypt(row.accessToken))
        } catch (e: CredentialCryptoException) {
            null
        }
    }

    /** 줄이 없으면 자리표시자를 넣는다. 다른 프로세스가 먼저 넣었으면 중복 오류를 무시한다(자기 트랜잭션이라 잠금 트랜잭션을 깨지 않는다). */
    private fun ensureRow(clientKey: String) {
        val exists = jdbc.queryForObject("select count(*) from toss_token where client_key = ?", Int::class.java, clientKey) ?: 0
        if (exists > 0) return
        try {
            jdbc.update(
                "insert into toss_token (client_key, access_token, expires_at, issued_at) values (?, '', ?, ?)",
                clientKey,
                Timestamp.from(Instant.EPOCH),
                Timestamp.from(Instant.EPOCH),
            )
        } catch (e: DuplicateKeyException) {
            // 동시에 첫 사용: 다른 쪽이 넣었다.
        }
    }

    private fun <T> guarded(block: () -> T): T =
        try {
            block()
        } catch (e: DataAccessException) {
            throw IllegalStateException("토스 토큰 저장소 실패 ${e.javaClass.simpleName}")
        }

    private companion object {
        val ROW =
            org.springframework.jdbc.core.RowMapper { rs, _ ->
                StoredToken(
                    rs.getString("access_token"),
                    rs.getTimestamp("expires_at").toInstant(),
                    rs.getTimestamp("issued_at").toInstant(),
                )
            }
    }
}
