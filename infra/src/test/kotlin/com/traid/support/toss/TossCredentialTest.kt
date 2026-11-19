package com.traid.support.toss

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.traid.news.infra.baseUrl
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import com.traid.testsupport.MutableClock
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TossCredentialTest {
    @TempDir lateinit var dir: Path

    private val clock = MutableClock(Instant.parse("2026-11-06T06:00:00Z"))
    private val noEnv = TraidProperties.Toss("", "", "http://unused")
    private val env = TraidProperties.Toss("env-id-1234", "env-secret", "http://unused")
    private lateinit var logs: ListAppender<ILoggingEvent>
    private val root = LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME) as Logger

    @BeforeEach
    fun capture() {
        logs = ListAppender<ILoggingEvent>().also { it.start() }
        root.addAppender(logs)
    }

    @AfterEach
    fun release() {
        root.detachAppender(logs)
    }

    private fun cipher(name: String = "master.key") = TossCredentialCipher(dir.resolve(name))

    private fun provider(
        props: TraidProperties.Toss = noEnv,
        store: TossCredentialStore? = InMemoryTossCredentialStore(),
        cipher: TossCredentialCipher = cipher(),
    ) = TossCredentialProvider(props, store, cipher, clock)

    private fun logText() = logs.list.joinToString("\n") { it.formattedMessage }

    @Test
    fun encryptDecryptRoundTripWithRandomNonce() {
        val c = cipher()
        val a = c.encrypt("secret-value")
        val b = c.encrypt("secret-value")
        assertNotEquals(a, b)
        assertFalse(a.contains("secret-value"))
        assertEquals("secret-value", c.decrypt(a))
        assertEquals(32, Files.size(dir.resolve("master.key")).toInt())
    }

    @Test
    fun masterKeyFileIsOwnerOnlyWhereSupported() {
        cipher().encrypt("x")
        val perms = runCatching { Files.getPosixFilePermissions(dir.resolve("master.key")) }.getOrNull() ?: return
        assertEquals(
            setOf(java.nio.file.attribute.PosixFilePermission.OWNER_READ, java.nio.file.attribute.PosixFilePermission.OWNER_WRITE),
            perms,
        )
    }

    @Test
    fun wrongOrMissingMasterKeyMeansNotConfiguredWithOneWarn() {
        val store = InMemoryTossCredentialStore()
        provider(store = store).save("db-id-9999", "db-secret")
        val other = provider(store = store, cipher = cipher("other.key").also { it.encrypt("seed") })
        assertNull(other.current())
        other.invalidate()
        assertNull(other.current())
        val missing = provider(store = store, cipher = cipher("absent.key"))
        assertNull(missing.current())
        assertFailsWith<CredentialCryptoException> { cipher("absent2.key").decrypt("AAAA") }
        assertFalse(Files.exists(dir.resolve("absent.key")), "복호화만 할 때는 키 파일을 만들지 않는다")
        assertEquals(2, logs.list.count { it.level == ch.qos.logback.classic.Level.WARN })
        assertFalse(logText().contains("db-secret"))
    }

    @Test
    fun resolutionOrderIsDbThenEnvThenNone() {
        assertNull(provider().current())
        val p = provider(env)
        assertEquals(CredentialSource.ENV, p.current()!!.source)
        p.save("db-id-9999", "db-secret")
        val now = p.current()!!
        assertEquals(CredentialSource.DB, now.source)
        assertEquals("db-id-9999", now.clientId)
        assertEquals("9999", now.hint)
        p.delete()
        assertEquals(CredentialSource.ENV, p.current()!!.source)
    }

    @Test
    fun resolvedValueIsCachedForAbout30Seconds() {
        val store = InMemoryTossCredentialStore()
        val a = provider(store = store)
        val b = provider(store = store)
        assertNull(a.current())
        b.save("id-0001", "s")
        assertNull(a.current())
        clock.now = clock.now.plusSeconds(31)
        assertEquals("id-0001", a.current()!!.clientId)
    }

    @Test
    fun startupImportHappensOnce() {
        val store = InMemoryTossCredentialStore()
        val p = provider(env, store)
        p.importFromEnvIfEmpty()
        val first = store.load()!!
        assertFalse(first.clientIdEnc.contains("env-id"))
        assertEquals("1234", first.clientIdHint)
        p.importFromEnvIfEmpty()
        assertEquals(first, store.load())
        assertEquals(1, logs.list.count { it.formattedMessage.contains("가져왔다") })
        assertFalse(logText().contains("env-secret"))
        assertEquals(CredentialSource.DB, p.current()!!.source)
    }

    @Test
    fun blankEverythingMeansDisabledClientWithoutRequests() {
        val server = MockWebServer().also { it.start() }
        try {
            val p = provider(noEnv, null)
            val client =
                TossClient(TraidProperties.Toss("", "", server.baseUrl()), HttpClients.restClient(server.baseUrl()), clock, credentials = p)
            assertFalse(client.enabled)
            assertFailsWith<IllegalStateException> { client.accounts() }
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun serviceValidatesBeforeSavingAndNeverLeaksTheSecret() {
        val server = MockWebServer().also { it.start() }
        try {
            val creds = provider(noEnv)
            val tokens = InMemoryTossTokenStore()
            val svc = TossCredentialService(creds, HttpClients.restClient(server.baseUrl()), clock, tokens)

            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"client_secret":"new-secret"}"""))
            val e = assertFailsWith<IllegalStateException> { svc.replace("new-id-4321", "new-secret") }
            assertFalse(e.message!!.contains("new-secret"))
            assertNull(e.cause)
            assertNull(creds.current(), "검증에 실패한 키는 저장하지 않는다")
            assertNull(tokens.read(TossClientKey.of("new-id-4321")))

            server.enqueue(
                MockResponse()
                    .setHeader(
                        "Content-Type",
                        "application/json",
                    ).setBody("""{"access_token":"tok-new","token_type":"Bearer","expires_in":3600}"""),
            )
            svc.replace("new-id-4321", "new-secret")
            assertEquals("4321", creds.current()!!.hint)
            assertEquals("tok-new", tokens.read(TossClientKey.of("new-id-4321"))!!.accessToken)
            assertFalse(logText().contains("new-secret"))
            assertFalse(creds.current().toString().contains("new-secret"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun tokenKeyFollowsTheCredential() {
        assertTrue(TossClientKey.of("a") != TossClientKey.of("b"))
    }
}
