package com.traid.market.infra.scheduler

import com.traid.market.command.application.GlobalIndicatorBoardService
import com.traid.market.command.application.IndexBoardService
import com.traid.market.infra.adapter.TossRefreshGate
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * 지수판과 글로벌 지표판을 1분마다 스스로 새로 읽어 지표 이력을 쌓는다.
 * 이력은 보드가 새로 읽을 때만 기록되는데 새로 읽기는 화면 요청이 있어야 일어났다. 요청이 없는 시간에도 이력이 이어지게 한다.
 * 보드의 캐시와 호출 한도를 그대로 쓰므로 화면이 막 읽은 값이면 다시 부르지 않는다.
 * 토스 토큰을 남길 수 없으면 건너뛴다([TossRefreshGate]). 이전 실행이 끝난 시점부터 센다(겹치지 않는다). 읽기가 느려도 다른 스케줄러 작업이 막히지 않도록 전용 스레드(marketRefreshScheduler)에서 돈다.
 */
@Component
@ConditionalOnProperty("traid.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class MarketBoardRefreshScheduler(
    private val indexBoard: IndexBoardService,
    private val globalBoard: GlobalIndicatorBoardService,
    private val tossGate: TossRefreshGate,
) {
    private val log = LoggerFactory.getLogger(MarketBoardRefreshScheduler::class.java)

    @Volatile private var warned = false

    @Scheduled(initialDelayString = "PT15S", fixedDelayString = "PT1M", scheduler = "marketRefreshScheduler")
    fun run() {
        // 토큰을 남길 수 없으면 주기 갱신이 앱과 엔진의 토큰을 1분마다 서로 무효로 만들 수 있어서 건너뛴다(경고는 한 번만).
        if (!tossGate.allowed()) {
            if (!warned) {
                warned = true
                log.warn("지표판 주기 갱신을 건너뜁니다: 토스 토큰을 저장소에 남길 수 없어 앱과 엔진이 서로의 토큰을 무효로 만들 수 있습니다(마스터 키 확인)")
            }
            return
        }
        warned = false
        refresh("지수판") { indexBoard.board() }
        refresh("글로벌 지표판") { globalBoard.board() }
    }

    private fun refresh(
        name: String,
        load: () -> Unit,
    ) {
        try {
            load()
        } catch (e: Exception) {
            log.warn("{} 주기 갱신 실패 ({})", name, e.javaClass.simpleName)
        }
    }
}
