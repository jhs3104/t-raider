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

/** toString에 토큰 값을 드러내지 않는다. */
data class StoredToken(
    val accessToken: String,
    val expiresAt: Instant,
    val issuedAt: Instant,
) {
    override fun toString() = "StoredToken(accessToken=***, expiresAt=$expiresAt, issuedAt=$issuedAt)"
}

/** client_id와 secret은 어디에도 저장하지 않는다. */
object TossClientKey {
    fun of(clientId: String): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(clientId.toByteArray(Charsets.UTF_8))
            .take(KEY_BYTES)
            .joinToString("") { "%02x".format(it) }

    private const val KEY_BYTES = 8
}

/** 토스는 클라이언트당 유효 토큰이 하나이고 재발급하면 이전 토큰이 바로 무효가 된다. 앱과 엔진이 이 저장소를 같이 쓴다. */
interface TossTokenStore {
    fun read(clientKey: String): StoredToken?

    fun locked(
        clientKey: String,
        action: (current: StoredToken?) -> StoredToken,
    ): StoredToken

    fun canPersist(): Boolean = true
}

class InMemoryTossTokenStore : TossTokenStore {
    private val tokens = ConcurrentHashMap<String, StoredToken>()
    private val locks = ConcurrentHashMap<String, ReentrantLock>()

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

/** DB 오류에는 SQL이나 값이 들어 있을 수 있어 예외 종류만 남긴다. */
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

    override fun canPersist(): Boolean = seal(StoredToken("probe", Instant.EPOCH, Instant.EPOCH)) != null

    /** 토큰은 평문으로 두지 않는다. 마스터 키가 없으면 저장하지 않는다. */
    private fun seal(t: StoredToken): String? =
        try {
            cipher.encrypt(t.accessToken, createKey = false)
        } catch (e: CredentialCryptoException) {
            null
        }

    private fun open(row: StoredToken): StoredToken? {
        if (row.accessToken.isBlank()) return null
        return try {
            row.copy(accessToken = cipher.decrypt(row.accessToken))
        } catch (e: CredentialCryptoException) {
            null
        }
    }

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
