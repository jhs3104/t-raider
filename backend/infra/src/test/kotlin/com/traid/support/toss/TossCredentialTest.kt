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
    fun unreadableRowMeansNotConfiguredAndNeverFallsBackToEnv() {
        val store = InMemoryTossCredentialStore()
        provider(store = store).save("db-id-9999", "db-secret")
        val other = provider(env, store, cipher("other.key").also { it.encrypt("seed") })
        assertNull(other.current())
        assertEquals(CredentialSource.DB_UNREADABLE, other.source())
        other.invalidate()
        assertNull(other.current())
        val missing = provider(env, store, cipher("absent.key"))
        assertNull(missing.current())
        assertEquals(CredentialSource.DB_UNREADABLE, missing.source())
        assertFalse(Files.exists(dir.resolve("absent.key")), "복호화만 할 때는 키 파일을 만들지 않는다")
        assertEquals(
            2,
            logs.list.count {
                it.level == ch.qos.logback.classic.Level.WARN && it.formattedMessage.contains("풀 수 없다")
            },
            "인스턴스(other, missing)마다 한 번",
        )
        assertFalse(logText().contains("db-secret"))
    }

    @Test
    fun envIsUsedOnlyWhenThereIsNoRow() {
        val store = InMemoryTossCredentialStore()
        val p = provider(env, store)
        assertEquals(CredentialSource.ENV, p.source())
        p.save("db-id-9999", "s")
        assertEquals(CredentialSource.DB, p.source())
    }

    @Test
    fun saveNeverCreatesAMasterKeyWhenARowExistsUnlessReplacing() {
        val store = InMemoryTossCredentialStore()
        provider(store = store).save("db-id-9999", "db-secret")
        val lost = provider(store = store, cipher = cipher("lost.key"))
        val e = assertFailsWith<IllegalStateException> { lost.save("new-id-1111", "new-secret") }
        assertFalse(e.message!!.contains("new-secret"))
        assertFalse(Files.exists(dir.resolve("lost.key")))
        lost.save("new-id-1111", "new-secret", replaceUnreadable = true)
        assertTrue(Files.exists(dir.resolve("lost.key")))
        assertEquals("new-id-1111", lost.current()!!.clientId)
    }

    @Test
    fun firstSaveWithNoRowCreatesTheMasterKey() {
        provider(store = InMemoryTossCredentialStore(), cipher = cipher("fresh.key")).save("id-1", "s")
        assertTrue(Files.exists(dir.resolve("fresh.key")))
    }

    @Test
    fun emptyOrWrongLengthMasterKeyIsAnErrorAndNotOverwritten() {
        Files.write(dir.resolve("empty.key"), ByteArray(0))
        val e = assertFailsWith<CredentialCryptoException> { cipher("empty.key").encrypt("x") }
        assertTrue(e.message!!.contains("길이"))
        assertEquals(0, Files.size(dir.resolve("empty.key")))
        Files.write(dir.resolve("short.key"), ByteArray(5))
        assertFailsWith<CredentialCryptoException> { cipher("short.key").decrypt("AAAA") }
        assertEquals(5, Files.size(dir.resolve("short.key")))
    }

    @Test
    fun fallbackWithoutHardLinkCreatesTheFileOnceAndNeverReplacesAnExistingOne() {
        val noLink = { _: Path, _: Path -> throw java.io.IOException("links unsupported") }
        val c = TossCredentialCipher(dir.resolve("nolink.key"), noLink)
        val enc = c.encrypt("v")
        assertEquals("v", TossCredentialCipher(dir.resolve("nolink.key")).decrypt(enc))

        // 대비책이 돌기 직전에 다른 프로세스가 파일을 만든 경우: 그 내용을 그대로 쓰고 덮어쓰지 않는다.
        val existing = dir.resolve("raced.key")
        val racing =
            TossCredentialCipher(
                existing,
                link = { _, _ -> throw java.io.IOException("links unsupported") },
                afterExistsCheck = { Files.write(existing, ByteArray(32) { 7 }) }, // 존재 확인 뒤, 만들기 전에 다른 프로세스가 만든다
            )
        racing.encrypt("w")
        assertEquals(ByteArray(32) { 7 }.toList(), Files.readAllBytes(existing).toList())
        assertEquals(0, Files.list(dir).use { it.filter { f -> f.fileName.toString().endsWith(".tmp") }.count() }.toInt())
    }

    @Test
    fun concurrentFirstCreationEndsWithOneSharedKey() {
        val start = java.util.concurrent.CountDownLatch(1)
        val results = java.util.concurrent.ConcurrentHashMap<Int, String>()
        val threads =
            (1..6).map { n ->
                Thread {
                    start.await()
                    results[n] = cipher("race.key").encrypt("v$n")
                }.also { it.start() }
            }
        start.countDown()
        threads.forEach { it.join() }
        val reader = cipher("race.key")
        results.forEach { (n, enc) -> assertEquals("v$n", reader.decrypt(enc)) }
        assertEquals(1, Files.list(dir).use { it.filter { f -> f.fileName.toString().endsWith(".key") }.count() }.toInt())
        assertEquals(0, Files.list(dir).use { it.filter { f -> f.fileName.toString().endsWith(".tmp") }.count() }.toInt())
    }

    @Test
    fun serviceIssuesAndSavesInsideTheTokenRowLock() {
        val server = MockWebServer().also { it.start() }
        try {
            val creds = provider(noEnv)
            val inner = InMemoryTossTokenStore()
            val inLock =
                java.util.concurrent.atomic
                    .AtomicBoolean(false)
            val seenInLock =
                java.util.concurrent.atomic
                    .AtomicBoolean(false)
            val tokens =
                object : TossTokenStore by inner {
                    override fun locked(
                        clientKey: String,
                        action: (StoredToken?) -> StoredToken,
                    ) = inner.locked(clientKey) { cur ->
                        inLock.set(true)
                        try {
                            action(cur)
                        } finally {
                            inLock.set(false)
                        }
                    }
                }
            server.dispatcher =
                object : okhttp3.mockwebserver.Dispatcher() {
                    override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                        seenInLock.set(inLock.get())
                        return MockResponse()
                            .setHeader(
                                "Content-Type",
                                "application/json",
                            ).setBody("""{"access_token":"t","token_type":"Bearer","expires_in":3600}""")
                    }
                }
            TossCredentialService(creds, HttpClients.restClient(server.baseUrl()), clock, tokens).replace("lock-id-1", "s")
            assertTrue(seenInLock.get(), "발급 요청은 행 잠금 안에서 나간다")
            assertEquals("lock-id-1", creds.current()!!.clientId)
        } finally {
            server.shutdown()
        }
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
