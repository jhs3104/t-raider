package com.traid.support.toss

import com.traid.support.config.TraidProperties
import org.slf4j.LoggerFactory
import org.springframework.dao.DataAccessException
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Timestamp
import java.time.Clock
import java.time.Duration
import java.time.Instant

enum class CredentialSource { DB, ENV, NONE }

/** 토스 키 한 쌍. toString은 값을 드러내지 않는다. */
data class TossCredential(
    val clientId: String,
    val clientSecret: String,
    val source: CredentialSource,
    val updatedAt: Instant? = null,
) {
    val hint: String get() = clientId.takeLast(HINT_LENGTH)

    override fun toString() = "TossCredential(source=$source)"

    companion object {
        const val HINT_LENGTH = 4
    }
}

/** DB에 암호화해서 둔 키 한 줄. */
data class EncryptedCredential(
    val clientIdEnc: String,
    val clientSecretEnc: String,
    val clientIdHint: String,
    val updatedAt: Instant,
) {
    override fun toString() = "EncryptedCredential(updatedAt=$updatedAt)"
}

interface TossCredentialStore {
    fun load(): EncryptedCredential?

    fun save(row: EncryptedCredential)

    fun delete()
}

class InMemoryTossCredentialStore : TossCredentialStore {
    @Volatile private var row: EncryptedCredential? = null

    override fun load() = row

    override fun save(row: EncryptedCredential) {
        this.row = row
    }

    override fun delete() {
        row = null
    }
}

class JdbcTossCredentialStore(
    private val jdbc: JdbcTemplate,
) : TossCredentialStore {
    override fun load(): EncryptedCredential? =
        jdbc
            .query("select client_id_enc, client_secret_enc, client_id_hint, updated_at from toss_credential") { rs, _ ->
                EncryptedCredential(rs.getString(1), rs.getString(2), rs.getString(3), rs.getTimestamp(4).toInstant())
            }.firstOrNull()

    override fun save(row: EncryptedCredential) {
        if (update(row) > 0) return
        try {
            jdbc.update(
                "insert into toss_credential (singleton_key, client_id_enc, client_secret_enc, client_id_hint, updated_at) values (1, ?, ?, ?, ?)",
                row.clientIdEnc,
                row.clientSecretEnc,
                row.clientIdHint,
                Timestamp.from(row.updatedAt),
            )
        } catch (e: DuplicateKeyException) {
            update(row)
        }
    }

    private fun update(row: EncryptedCredential) =
        jdbc.update(
            "update toss_credential set client_id_enc = ?, client_secret_enc = ?, client_id_hint = ?, updated_at = ? where singleton_key = 1",
            row.clientIdEnc,
            row.clientSecretEnc,
            row.clientIdHint,
            Timestamp.from(row.updatedAt),
        )

    override fun delete() {
        jdbc.update("delete from toss_credential")
    }
}

/**
 * 토스 키를 찾는 한 곳. 순서는 DB(복호화) -> 환경변수 -> 없음이다. 결과는 30초 메모리에 두어
 * 다른 프로세스가 바꾼 키가 재시작 없이 닿는다. 마스터 키가 없거나 복호화가 실패하면 DB 키는 없는 것으로 보고
 * WARN을 한 번만 남긴다(값 없이). 키와 비밀은 로그에 남기지 않는다.
 */
class TossCredentialProvider(
    private val env: TraidProperties.Toss,
    private val store: TossCredentialStore?,
    private val cipher: TossCredentialCipher,
    private val clock: Clock,
    private val ttl: Duration = Duration.ofSeconds(30),
) {
    private val log = LoggerFactory.getLogger(TossCredentialProvider::class.java)

    private class Cached(
        val value: TossCredential?,
        val at: Instant,
    )

    @Volatile private var cached: Cached? = null

    @Volatile private var warned = false

    /** 지금 쓸 키. 없으면 null이고 토스 어댑터는 꺼진 상태다. */
    fun current(): TossCredential? {
        val c = cached
        val now = clock.instant()
        if (c != null && Duration.between(c.at, now) < ttl) return c.value
        return resolve().also { cached = Cached(it, now) }
    }

    val enabled: Boolean get() = current() != null

    fun source(): CredentialSource = current()?.source ?: CredentialSource.NONE

    fun invalidate() {
        cached = null
    }

    /** DB에 줄이 없고 환경변수에 둘 다 있으면 한 번 암호화해서 넣는다. */
    fun importFromEnvIfEmpty() {
        if (store == null || !env.enabled) return
        try {
            if (store.load() != null) return
            save(env.clientId, env.clientSecret)
            log.info("토스 키를 환경변수에서 DB로 가져왔다")
        } catch (e: Exception) {
            log.warn("토스 키 가져오기 실패 ({})", e.javaClass.simpleName)
        }
    }

    fun save(
        clientId: String,
        clientSecret: String,
    ) {
        val s = checkNotNull(store) { "토스 키 저장소 없음" }
        s.save(
            EncryptedCredential(
                cipher.encrypt(clientId),
                cipher.encrypt(clientSecret),
                clientId.takeLast(TossCredential.HINT_LENGTH),
                clock.instant(),
            ),
        )
        invalidate()
    }

    fun delete() {
        store?.delete()
        invalidate()
    }

    private fun resolve(): TossCredential? = fromDb() ?: fromEnv()

    private fun fromDb(): TossCredential? {
        val row = loadRow() ?: return null
        return try {
            TossCredential(cipher.decrypt(row.clientIdEnc), cipher.decrypt(row.clientSecretEnc), CredentialSource.DB, row.updatedAt)
        } catch (e: CredentialCryptoException) {
            warnOnce("토스 키를 풀 수 없다(마스터 키 확인). DB 키는 없는 것으로 본다")
            null
        }
    }

    private fun loadRow(): EncryptedCredential? =
        try {
            store?.load()
        } catch (e: DataAccessException) {
            warnOnce("토스 키 DB 읽기 실패")
            null
        }

    private fun fromEnv() = if (env.enabled) TossCredential(env.clientId, env.clientSecret, CredentialSource.ENV) else null

    private fun warnOnce(message: String) {
        if (!warned) {
            warned = true
            log.warn(message)
        }
    }
}
