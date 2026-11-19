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

/** DB_UNREADABLE: DB에 줄은 있는데 마스터 키가 없거나 맞지 않아 풀 수 없다. 이때 토스는 꺼진 상태이고 환경변수로 돌아가지 않는다. */
enum class CredentialSource { DB, ENV, NONE, DB_UNREADABLE }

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

    private class Resolved(
        val credential: TossCredential?,
        val source: CredentialSource,
    )

    private class Cached(
        val value: Resolved,
        val at: Instant,
    )

    @Volatile private var cached: Cached? = null

    @Volatile private var warned = false

    /** 지금 쓸 키. 없으면 null이고 토스 어댑터는 꺼진 상태다. */
    fun current(): TossCredential? = resolved().credential

    val enabled: Boolean get() = current() != null

    fun source(): CredentialSource = resolved().source

    private fun resolved(): Resolved {
        val c = cached
        val now = clock.instant()
        if (c != null && Duration.between(c.at, now) < ttl) return c.value
        return resolve().also { cached = Cached(it, now) }
    }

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

    /**
     * 키를 암호화해서 저장한다. 마스터 키 파일은 DB에 줄이 없을 때만 새로 만든다. 줄이 있는데 풀 수 없으면
     * replaceUnreadable=true로 명시해야 바꾼다(그때 이미 있는 마스터 키 파일은 덮어쓰지 않고 그대로 쓴다).
     */
    fun save(
        clientId: String,
        clientSecret: String,
        replaceUnreadable: Boolean = false,
    ) {
        val s = checkNotNull(store) { "토스 키 저장소 없음" }
        val existing = s.load()
        if (existing != null && !readable(existing) && !replaceUnreadable) {
            throw IllegalStateException("저장된 토스 키를 풀 수 없다. 마스터 키를 되돌리거나 키를 다시 등록하라")
        }
        val createKey = existing == null || replaceUnreadable
        s.save(
            EncryptedCredential(
                cipher.encrypt(clientId, createKey),
                cipher.encrypt(clientSecret, createKey),
                clientId.takeLast(TossCredential.HINT_LENGTH),
                clock.instant(),
            ),
        )
        invalidate()
    }

    private fun readable(row: EncryptedCredential) =
        try {
            cipher.decrypt(row.clientIdEnc)
            cipher.decrypt(row.clientSecretEnc)
            true
        } catch (e: CredentialCryptoException) {
            false
        }

    fun delete() {
        store?.delete()
        invalidate()
    }

    /** 줄이 있으면 DB만 본다(풀 수 없으면 꺼진 상태). 환경변수는 줄이 아예 없을 때만 쓴다. */
    private fun resolve(): Resolved {
        val row = loadRow()
        if (row ==
            null
        ) {
            return if (env.enabled &&
                !loadFailed
            ) {
                Resolved(TossCredential(env.clientId, env.clientSecret, CredentialSource.ENV), CredentialSource.ENV)
            } else {
                Resolved(null, CredentialSource.NONE)
            }
        }
        return try {
            Resolved(
                TossCredential(cipher.decrypt(row.clientIdEnc), cipher.decrypt(row.clientSecretEnc), CredentialSource.DB, row.updatedAt),
                CredentialSource.DB,
            )
        } catch (e: CredentialCryptoException) {
            warnOnce("저장된 토스 키를 풀 수 없다(마스터 키 확인). 토스는 꺼진 상태다")
            Resolved(null, CredentialSource.DB_UNREADABLE)
        }
    }

    @Volatile private var loadFailed = false

    private fun loadRow(): EncryptedCredential? =
        try {
            loadFailed = false
            store?.load()
        } catch (e: DataAccessException) {
            loadFailed = true
            warnOnce("토스 키 DB 읽기 실패")
            null
        }

    private fun warnOnce(message: String) {
        if (!warned) {
            warned = true
            log.warn(message)
        }
    }
}
