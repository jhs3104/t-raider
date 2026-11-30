package com.traid.support.kis

import com.traid.common.Market
import com.traid.common.zone
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import org.slf4j.LoggerFactory
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.nio.ByteBuffer
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.CompletionStage
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

fun interface NightFuturesTickSink {
    fun accept(
        tick: NightFuturesTick,
        receivedAt: Instant,
    )
}

/** 접속키·키는 로그에 남기지 않는다(예외는 클래스 이름만). */
class KisNightFuturesStream(
    private val props: TraidProperties.Kis,
    private val approval: KisApprovalClient,
    private val codes: KisFuturesCodeResolver,
    private val sink: NightFuturesTickSink,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(KisNightFuturesStream::class.java)
    private val http = HttpClient.newHttpClient()
    private val executor: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "kis-night-futures").apply { isDaemon = true } }
    private val socket = AtomicReference<WebSocket?>()
    private val attempt = AtomicInteger()
    private val reconnectPending = AtomicBoolean()

    @Volatile private var running = false

    @Synchronized
    fun start() {
        if (running) return
        running = true
        executor.execute(::connect)
        scheduleDailyRefresh()
    }

    @Synchronized
    fun stop() {
        if (!running) return
        running = false
        socket.getAndSet(null)?.abort()
        executor.shutdownNow()
    }

    private fun connect() {
        if (!running) return
        reconnectPending.set(false)
        try {
            val key = approval.approvalKey()
            val code = codes.resolve() ?: throw IllegalStateException("야간선물 종목코드를 찾지 못했다")
            val listener = Listener(subscribeMessage(key, code))
            val ws =
                http
                    .newWebSocketBuilder()
                    .connectTimeout(HttpClients.TIMEOUT)
                    .buildAsync(URI(props.wsUrl), listener)
                    .get(CONNECT_WAIT_SECONDS, TimeUnit.SECONDS)
            listener.owner = ws
            socket.getAndSet(ws)?.abort()
            log.info("한투 야간선물 구독 시작: {}", code)
        } catch (e: Exception) {
            if (e is InterruptedException) Thread.currentThread().interrupt()
            log.warn("한투 야간선물 연결 실패: {}", e.javaClass.simpleName)
            scheduleReconnect()
        }
    }

    private fun scheduleReconnect() {
        if (!running || !reconnectPending.compareAndSet(false, true)) return
        val delay = reconnectDelay(attempt.getAndIncrement())
        log.info("한투 야간선물 {}초 뒤 다시 연결", delay.seconds)
        runCatching { executor.schedule(::connect, delay.toMillis(), TimeUnit.MILLISECONDS) }
    }

    private fun scheduleDailyRefresh() {
        val delay = Duration.between(clock.instant(), nextRefreshAt(clock.instant()))
        runCatching {
            executor.schedule(
                {
                    if (running) {
                        socket.getAndSet(null)?.abort()
                        attempt.set(0)
                        connect()
                        scheduleDailyRefresh()
                    }
                },
                delay.toMillis(),
                TimeUnit.MILLISECONDS,
            )
        }
    }

    private fun subscribeMessage(
        approvalKey: String,
        code: String,
    ): String =
        HttpClients.json.writeValueAsString(
            mapOf(
                "header" to mapOf("approval_key" to approvalKey, "custtype" to "P", "tr_type" to "1", "content-type" to "utf-8"),
                "body" to mapOf("input" to mapOf("tr_id" to KisMessages.TR_ID, "tr_key" to code)),
            ),
        )

    private inner class Listener(
        private val subscribe: String,
    ) : WebSocket.Listener {
        @Volatile var owner: WebSocket? = null
        private val buffer = StringBuilder()

        override fun onOpen(webSocket: WebSocket) {
            webSocket.sendText(subscribe, true).thenRun { attempt.set(0) }
            webSocket.request(1)
        }

        override fun onText(
            webSocket: WebSocket,
            data: CharSequence,
            last: Boolean,
        ): CompletionStage<*>? {
            buffer.append(data)
            if (last) {
                val raw = buffer.toString()
                buffer.setLength(0)
                handle(webSocket, raw)
            }
            webSocket.request(1)
            return null
        }

        override fun onClose(
            webSocket: WebSocket,
            statusCode: Int,
            reason: String?,
        ): CompletionStage<*>? {
            if (isCurrent(webSocket)) {
                log.warn("한투 야간선물 연결이 닫혔다: {}", statusCode)
                socket.compareAndSet(webSocket, null)
                scheduleReconnect()
            }
            return null
        }

        override fun onError(
            webSocket: WebSocket,
            error: Throwable,
        ) {
            if (isCurrent(webSocket)) {
                log.warn("한투 야간선물 연결 오류: {}", error.javaClass.simpleName)
                socket.compareAndSet(webSocket, null)
                scheduleReconnect()
            }
        }

        private fun isCurrent(webSocket: WebSocket) = running && (socket.get() === webSocket || owner == null)
    }

    private fun handle(
        webSocket: WebSocket,
        raw: String,
    ) {
        if (KisMessages.isPingPong(raw)) {
            runCatching { webSocket.sendPong(ByteBuffer.wrap(raw.toByteArray())) }
                .onFailure { log.warn("한투 야간선물 퐁 전송 실패: {}", it.javaClass.simpleName) }
            return
        }
        val ticks = KisMessages.parseTicks(raw)
        if (ticks.isEmpty()) return
        attempt.set(0)
        val now = clock.instant()
        ticks.forEach {
            try {
                sink.accept(it, now)
            } catch (e: Exception) {
                log.warn("한투 야간선물 체결 저장 실패: {}", e.javaClass.simpleName)
            }
        }
    }

    companion object {
        private const val CONNECT_WAIT_SECONDS = 15L
        private const val BASE_SECONDS = 5L
        private const val MAX_SECONDS = 300L
        private const val MAX_SHIFT = 10
        private val KST: ZoneId = Market.KR.zone()
        private val REFRESH_AT: LocalTime = LocalTime.of(17, 50)

        fun reconnectDelay(attempt: Int): Duration = Duration.ofSeconds(minOf(BASE_SECONDS shl attempt.coerceIn(0, MAX_SHIFT), MAX_SECONDS))

        fun nextRefreshAt(now: Instant): Instant {
            val today =
                now
                    .atZone(KST)
                    .toLocalDate()
                    .atTime(REFRESH_AT)
                    .atZone(KST)
                    .toInstant()
            return if (today.isAfter(now)) today else today.plus(Duration.ofDays(1))
        }
    }
}
