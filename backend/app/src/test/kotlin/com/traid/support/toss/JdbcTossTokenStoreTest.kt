package com.traid.support.toss

import com.traid.support.DbTest
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import java.time.Clock
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class JdbcTossTokenStoreTest : DbTest() {
    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var txManager: PlatformTransactionManager

    private lateinit var server: MockWebServer
    private val posts = AtomicInteger()
    private val key = TossClientKey.of("my-id")
    private lateinit var store: JdbcTossTokenStore
    private lateinit var cipher: TossCredentialCipher

    @TempDir lateinit var dir: java.nio.file.Path

    @BeforeEach
    fun up() {
        jdbc.update("delete from toss_token")
        cipher = TossCredentialCipher(dir.resolve("master.key"))
        cipher.encrypt("seed") // 마스터 키 파일을 만든다
        store = JdbcTossTokenStore(jdbc, txManager, cipher)
        server = MockWebServer().also { it.start() }
    }

    @AfterEach
    fun down() = server.shutdown()

    private fun dispatch(
        accepted: (String) -> Boolean = { true },
        delayMs: Long = 0,
    ) {
        val issued = AtomicInteger()
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    if (request.path == "/oauth2/token") {
                        posts.incrementAndGet()
                        if (delayMs > 0) Thread.sleep(delayMs)
                        MockResponse()
                            .setHeader("Content-Type", "application/json")
                            .setBody("""{"access_token":"tok-${issued.incrementAndGet()}","token_type":"Bearer","expires_in":3600}""")
                    } else if (accepted(request.getHeader("Authorization")!!.removePrefix("Bearer "))) {
                        MockResponse().setHeader("Content-Type", "application/json").setBody("""{"result":[]}""")
                    } else {
                        MockResponse().setResponseCode(401)
                    }
            }
    }

    private fun client(): TossClient {
        val props = TraidProperties.Toss("my-id", "my-secret", server.url("/").toString().trimEnd('/'))
        return TossClient(props, HttpClients.restClient(props.baseUrl), Clock.systemUTC(), tokenStore = store)
    }

    private fun rawToken() = jdbc.queryForObject("select access_token from toss_token where client_key = ?", String::class.java, key)

    private fun storedToken() = cipher.decrypt(rawToken()!!)

    @Test
    fun twoClientsSharingTheDatabaseIssueOneToken() {
        dispatch()
        client().accounts()
        client().accounts() // 메모리가 비어 있어도 DB의 토큰을 쓴다
        assertEquals(1, posts.get())
        assertEquals("tok-1", storedToken())
        assertEquals(16, jdbc.queryForObject("select client_key from toss_token", String::class.java)!!.length)
    }

    @Test
    fun a401WithNewerDatabaseTokenDoesNotReissue() {
        dispatch({ it == "tok-other" })
        val c = client()
        assertFailsWith<IllegalStateException> { c.accounts() } // 첫 발급 tok-1은 서버가 거절
        val before = posts.get()
        store.locked(key) { StoredToken("tok-other", Instant.now().plusSeconds(3600), Instant.now()) }
        c.accounts()
        assertEquals(before, posts.get())
    }

    @Test
    fun expiredDatabaseTokenIsReissuedUnderLock() {
        dispatch()
        store.locked(key) { StoredToken("tok-stale", Instant.now().minusSeconds(5), Instant.now().minusSeconds(3600)) }
        client().accounts()
        assertEquals(1, posts.get())
        assertEquals("tok-1", storedToken())
    }

    @Test
    fun concurrentFirstUseIssuesOnce() {
        dispatch(delayMs = 300)
        val start = CountDownLatch(1)
        val clients = listOf(client(), client())
        val threads =
            clients.map { c ->
                Thread {
                    start.await()
                    c.accounts()
                }.also { it.start() }
            }
        start.countDown()
        threads.forEach { it.join() }
        assertEquals(1, posts.get())
        assertEquals(1, jdbc.queryForObject("select count(*) from toss_token", Int::class.java))
    }

    @Test
    fun clientIdAndSecretAreNeverStored() {
        dispatch()
        client().accounts()
        val all = jdbc.queryForList("select * from toss_token").toString()
        assertFalse(all.contains("my-id"))
        assertFalse(all.contains("my-secret"))
    }

    @Test
    fun tokenIsEncryptedAtRest() {
        dispatch()
        client().accounts()
        assertFalse(rawToken()!!.contains("tok-1"))
        assertEquals("tok-1", storedToken())
    }

    @Test
    fun withoutMasterKeyTheStoreIsEmptyAndSavesNothing() {
        val bare = JdbcTossTokenStore(jdbc, txManager, TossCredentialCipher(dir.resolve("absent.key")))
        val saved = bare.locked(key) { StoredToken("plain-token", Instant.now().plusSeconds(3600), Instant.now()) }
        assertEquals("plain-token", saved.accessToken)
        assertEquals(null, bare.read(key))
        assertEquals("", rawToken())
    }
}
