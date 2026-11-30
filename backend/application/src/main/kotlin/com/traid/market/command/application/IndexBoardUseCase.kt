package com.traid.market.command.application

import com.traid.market.command.domain.entity.IndicatorObservation
import com.traid.market.command.domain.vo.IndexId
import com.traid.market.command.domain.vo.IndexQuote
import java.time.Clock
import java.time.Duration

class IndexBoardUseCase(
    private val providers: List<IndexQuoteProvider>,
    private val clock: Clock,
    private val recorder: IndicatorObservationRecorder = IndicatorObservationRecorder.NONE,
) {
    private val cache =
        CachedBoard(clock, TTL) {
            IndexId.entries.map(::load).also { board ->
                val now = clock.instant()
                recorder.recordSafely(
                    board.mapNotNull { q ->
                        q.value?.let { IndicatorObservation(q.id.name, q.asOf ?: now, it, q.changeRate, q.source) }
                    },
                )
            }
        }

    /** IndexId 선언 순서로 5줄. 60초 동안 캐시한다. 실패한 지수는 configured=true, value=null이다. */
    fun board(): List<IndexQuote> = cache.get()

    private fun load(id: IndexId): IndexQuote {
        val provider = providers.firstOrNull { it.supports(id) } ?: return IndexQuote.unconfigured(id, "출처 미설정")
        return try {
            provider.quote(id)
        } catch (e: Exception) {
            IndexQuote.failed(id, "조회 실패")
        }
    }

    private companion object {
        val TTL: Duration = Duration.ofSeconds(60)
    }
}
