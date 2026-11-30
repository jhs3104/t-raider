package com.traid.market.command.application

import com.traid.market.command.domain.entity.IndicatorObservation
import com.traid.market.command.domain.vo.GlobalIndicatorId
import com.traid.market.command.domain.vo.GlobalIndicatorSnapshot
import com.traid.market.command.domain.vo.Granularity
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** 장중 값은 60초, 일별 값은 15분 캐시한다. 읽기가 실패하면 마지막 성공 값을 쓴다. */
class GlobalIndicatorBoardUseCase(
    private val providers: List<GlobalIndicatorProvider>,
    private val clock: Clock,
    private val perIndicatorTimeout: Duration = Duration.ofSeconds(8),
    private val recorder: IndicatorObservationRecorder = IndicatorObservationRecorder.NONE,
) {
    private val log = LoggerFactory.getLogger(GlobalIndicatorBoardUseCase::class.java)
    private val pool: ExecutorService =
        Executors.newCachedThreadPool { r -> Thread(r, "global-indicator").apply { isDaemon = true } }
    private val entries = HashMap<GlobalIndicatorId, Entry>()

    private class Entry(
        val snapshot: GlobalIndicatorSnapshot,
        val loadedAt: Instant,
        val good: Boolean,
    )

    @Synchronized
    fun board(): List<GlobalIndicatorSnapshot> {
        val now = clock.instant()
        val stale = GlobalIndicatorId.entries.filter { isStale(entries[it], now) }
        val fresh = ArrayList<IndicatorObservation>()
        val started = stale.map { it to CompletableFuture.supplyAsync({ load(it) }, pool) }
        for ((id, future) in started) {
            val previous = entries[id]
            val snapshot =
                try {
                    future.get(perIndicatorTimeout.toMillis(), TimeUnit.MILLISECONDS)
                } catch (e: TimeoutException) {
                    future.cancel(true)
                    log.warn("글로벌 지표 시간 초과: {}", id)
                    null
                } catch (e: Exception) {
                    log.warn("글로벌 지표 조회 실패: {} ({})", id, e.javaClass.simpleName)
                    null
                }
            val merged = merge(id, snapshot, previous, now)
            entries[id] = merged
            if (snapshot != null && merged.snapshot === snapshot) observationOf(snapshot, now)?.let { fresh += it }
        }
        recorder.recordSafely(fresh)
        return GlobalIndicatorId.entries.map { entries.getValue(it).snapshot }
    }

    private fun observationOf(
        s: GlobalIndicatorSnapshot,
        now: Instant,
    ): IndicatorObservation? = s.value?.let { IndicatorObservation(HISTORY_PREFIX + s.id.name, s.asOf ?: now, it, s.changeRate, s.source) }

    private fun merge(
        id: GlobalIndicatorId,
        loaded: GlobalIndicatorSnapshot?,
        previous: Entry?,
        now: Instant,
    ): Entry {
        if (loaded != null && (loaded.value != null || !loaded.configured)) return Entry(loaded, now, loaded.configured)
        val retryAt = now.minus(RETRY_BACKOFF)
        if (previous != null && previous.snapshot.value != null) return Entry(previous.snapshot, retryAt, false)
        return Entry(loaded ?: GlobalIndicatorSnapshot.failed(id), retryAt, false)
    }

    private fun isStale(
        entry: Entry?,
        now: Instant,
    ): Boolean {
        if (entry == null) return true
        val ttl = if (entry.good && entry.snapshot.granularity == Granularity.DAILY) DAILY_TTL else INTRADAY_TTL
        return Duration.between(entry.loadedAt, now) >= ttl
    }

    private fun load(id: GlobalIndicatorId): GlobalIndicatorSnapshot {
        val provider = providers.firstOrNull { it.supports(id) } ?: return GlobalIndicatorSnapshot.unconfigured(id)
        return try {
            provider.snapshot(id)
        } catch (e: Exception) {
            // 메시지에 URL이나 키가 들어갈 수 있어 예외 클래스만 남긴다.
            log.warn("글로벌 지표 조회 실패: {} ({})", id, e.javaClass.simpleName)
            GlobalIndicatorSnapshot.failed(id)
        }
    }

    companion object {
        /** 지수판과 이름이 겹치는 지표(NASDAQ100, KOSPI)를 이력에서 가른다. */
        const val HISTORY_PREFIX = "global:"

        val INTRADAY_TTL: Duration = Duration.ofSeconds(60)
        val DAILY_TTL: Duration = Duration.ofMinutes(15)

        /** loadedAt을 이만큼 당겨 두어 약 10초 뒤 다시 시도한다. */
        val RETRY_BACKOFF: Duration = Duration.ofSeconds(50)
    }
}
