package com.traid.support.toss

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.traid.news.infra.baseUrl
import com.traid.news.infra.fixture
import com.traid.news.infra.jsonResponse
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import com.traid.testsupport.MutableClock
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TossTokenSharingTest {
    private lateinit var server: MockWebServer
    private val clock = MutableClock(Instant.parse("2026-11-06T06:00:00Z"))
    private val store = InMemoryTossTokenStore()
    private val key = TossClientKey.of("my-id")

    @BeforeEach
    fun up() {
        server = MockWebServer().also { it.start() }
    }

    @AfterEach
    fun down() = server.shutdown()

    private fun client(
        store: TossTokenStore = this.store,
        props: TraidProperties.Toss = TraidProperties.Toss("my-id", "my-secret", server.baseUrl()),
    ) = TossClient(props, HttpClients.restClient(props.baseUrl), clock, tokenStore = store)

    private val posts = AtomicInteger()

    /** 토큰 요청마다 tok-N을 내주고, 조회는 accepted 토큰만 통과시킨다. */
    private fun dispatch(
        accepted: (String) -> Boolean,
        delayMs: Long = 0,
    ) {
        val issued = AtomicInteger()
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    if (request.path == "/oauth2/token") {
                        posts.incrementAndGet()
                        if (delayMs > 0) Thread.sleep(delayMs)
                        jsonResponse("""{"access_token":"tok-${issued.incrementAndGet()}","token_type":"Bearer","expires_in":3600}""")
                    } else if (accepted(request.getHeader("Authorization")!!.removePrefix("Bearer "))) {
                        jsonResponse(fixture("toss/accounts.json"))
                    } else {
                        MockResponse().setResponseCode(401)
                    }
            }
    }

    @Test
    fun clientKeyIsFirst16HexCharsOfSha256() {
        assertEquals(16, key.length)
        assertTrue(key.all { it in "0123456789abcdef" })
        assertFalse(key.contains("my-id"))
    }

    @Test
    fun twoClientsSharingOneStoreIssueOnlyOneToken() {
        dispatch({ true })
        client().accounts()
        client().accounts()
        assertEquals(1, posts.get())
    }

    @Test
    fun a401WithNewerStoredTokenReusesItWithoutReissuing() {
        dispatch({ it == "tok-other" })
        // 다른 프로세스(매매 엔진)가 저장소에 더 새 토큰을 넣었다. 이쪽 메모리에는 옛 토큰이 있다.
        store.locked(key) { StoredToken("tok-old", clock.instant().plusSeconds(3600), clock.instant()) }
        val c = client()
        // 이쪽 첫 사용 때는 저장소의 tok-old를 쓰고, 그 뒤 다른 프로세스가 덮어썼다고 가정한다.
        assertFailsWith<IllegalStateException> { c.accounts() } // tok-old는 401, 저장소도 같은 토큰이라 재발급(tok-1)도 거절
        val before = posts.get()
        store.locked(key) { StoredToken("tok-other", clock.instant().plusSeconds(3600), clock.instant()) }
        c.accounts() // 메모리 tok-1은 401 -> 저장소의 tok-other가 달라서 재발급 없이 사용
        assertEquals(before, posts.get())
    }

    @Test
    fun expiredStoredTokenIsReissuedAndSaved() {
        dispatch({ true })
        store.locked(key) { StoredToken("tok-stale", clock.instant().minusSeconds(10), clock.instant().minusSeconds(3610)) }
        client().accounts()
        assertEquals(1, posts.get())
        assertEquals("tok-1", store.read(key)!!.accessToken)
    }

    @Test
    fun concurrentFirstUseFromTwoClientsIssuesOnce() {
        dispatch({ true }, delayMs = 200)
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
    }

    @Test
    fun blankKeysTouchNeitherStoreNorHttp() {
        val touched = AtomicInteger()
        val spy =
            object : TossTokenStore {
                override fun read(clientKey: String): StoredToken? = null.also { touched.incrementAndGet() }

                override fun locked(
                    clientKey: String,
                    action: (StoredToken?) -> StoredToken,
                ): StoredToken = action(null).also { touched.incrementAndGet() }
            }
        val c = client(spy, TraidProperties.Toss("", "", server.baseUrl()))
        assertFailsWith<IllegalStateException> { c.accounts() }
        assertEquals(0, touched.get())
        assertEquals(0, server.requestCount)
    }

    @Test
    fun tokenNeverAppearsInLogsOrExceptionsOrToString() {
        val appender = ListAppender<ILoggingEvent>().also { it.start() }
        val root = LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME) as Logger
        root.addAppender(appender)
        try {
            dispatch({ false }) // 항상 401
            val e = assertFailsWith<IllegalStateException> { client().accounts() }
            assertFalse(e.message!!.contains("tok-"))
            assertFalse(e.message!!.contains("my-secret"))
            assertEquals(null, e.cause)
            val stored = store.read(key)!!
            assertFalse(stored.toString().contains(stored.accessToken))
            val logged = appender.list.joinToString("\n") { it.formattedMessage + (it.throwableProxy?.message ?: "") }
            assertFalse(logged.contains("tok-"))
            assertFalse(logged.contains("my-secret"))
        } finally {
            root.detachAppender(appender)
        }
    }

    @Test
    fun tokenRejectedRightAfterIssueIsNotReissued() {
        dispatch({ false }) // 항상 401
        val e = assertFailsWith<IllegalStateException> { client().accounts() }
        assertEquals(1, posts.get(), "발급은 한 번뿐이고 401 뒤 재발급은 거절한다")
        assertTrue(e.message!!.contains("발급 직후"))
        assertFalse(e.message!!.contains("tok-"))
    }

    @Test
    fun tokenRejectedAfterTheFloorIsReissuedOnce() {
        dispatch({ it == "tok-1" }) // 서버가 처음 발급하는 토큰만 통과
        store.locked(key) { StoredToken("tok-old", clock.instant().plusSeconds(3600), clock.instant()) }
        clock.now = clock.now.plusSeconds(61)
        client().accounts() // tok-old는 401이고 발급한 지 60초가 지났으니 재발급한다
        assertEquals(1, posts.get())
        assertEquals("tok-1", store.read(key)!!.accessToken)
    }

    @Test
    fun floorHoldsEvenWhenTheTokenCannotBePersisted() {
        dispatch({ false })
        val cannotPersist =
            object : TossTokenStore {
                override fun read(clientKey: String): StoredToken? = null

                override fun locked(
                    clientKey: String,
                    action: (StoredToken?) -> StoredToken,
                ) = action(null) // 마스터 키가 없을 때처럼 저장하지 않는다
            }
        val e = assertFailsWith<IllegalStateException> { client(cannotPersist).accounts() }
        assertEquals(1, posts.get(), "저장하지 못해도 방금 받은 토큰의 401로 다시 발급하지 않는다")
        assertTrue(e.message!!.contains("발급 직후"))
    }

    @Test
    fun twoConsecutiveCallsIssueOnlyOnceEvenWhenNothingCanBePersisted() {
        dispatch({ false })
        val cannotPersist =
            object : TossTokenStore {
                override fun read(clientKey: String): StoredToken? = null

                override fun locked(
                    clientKey: String,
                    action: (StoredToken?) -> StoredToken,
                ) = action(null)
            }
        val c = client(cannotPersist)
        assertFailsWith<IllegalStateException> { c.accounts() }
        assertFailsWith<IllegalStateException> { c.accounts() }
        assertEquals(1, posts.get())
    }
}
