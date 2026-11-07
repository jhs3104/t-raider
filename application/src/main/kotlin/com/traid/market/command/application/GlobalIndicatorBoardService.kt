package com.traid.market.command.application

import com.traid.market.command.domain.GlobalIndicatorId
import com.traid.market.command.domain.GlobalIndicatorSnapshot
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration

class GlobalIndicatorBoardService(
    private val providers: List<GlobalIndicatorProvider>,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(GlobalIndicatorBoardService::class.java)
    private val cache = CachedBoard(clock, TTL) { GlobalIndicatorId.entries.map(::load) }

    /** GlobalIndicatorId 선언 순서로 전부. 60초 동안 캐시한다. 실패한 지표는 configured=true, value=null이다. */
    fun board(): List<GlobalIndicatorSnapshot> = cache.get()

    private fun load(id: GlobalIndicatorId): GlobalIndicatorSnapshot {
        val provider = providers.firstOrNull { it.supports(id) } ?: return GlobalIndicatorSnapshot.unconfigured(id)
        return try {
            provider.snapshot(id)
        } catch (e: Exception) {
            // 메시지에는 URL이나 키가 들어갈 수 있어 예외 클래스만 남긴다.
            log.warn("글로벌 지표 조회 실패: {} ({})", id, e.javaClass.simpleName)
            GlobalIndicatorSnapshot.failed(id)
        }
    }

    private companion object {
        val TTL: Duration = Duration.ofSeconds(60)
    }
}
