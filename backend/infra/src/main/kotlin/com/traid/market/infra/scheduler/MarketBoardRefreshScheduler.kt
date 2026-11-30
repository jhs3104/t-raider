package com.traid.market.infra.scheduler

import com.traid.market.command.application.GlobalIndicatorBoardUseCase
import com.traid.market.command.application.IndexBoardUseCase
import com.traid.market.infra.adapter.TossRefreshGate
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
@ConditionalOnProperty("traid.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class MarketBoardRefreshScheduler(
    private val indexBoard: IndexBoardUseCase,
    private val globalBoard: GlobalIndicatorBoardUseCase,
    private val tossGate: TossRefreshGate,
) {
    private val log = LoggerFactory.getLogger(MarketBoardRefreshScheduler::class.java)

    @Volatile private var warned = false

    @Scheduled(initialDelayString = "PT15S", fixedDelayString = "PT1M", scheduler = "marketRefreshScheduler")
    fun run() {
        // 토스는 발급할 때마다 이전 토큰을 무효로 만든다. 토큰을 저장할 수 없으면 건너뛴다.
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
