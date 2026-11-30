package com.traid.engine

import com.traid.trading.command.application.EngineStartup
import com.traid.trading.command.application.ReconciliationReport
import com.traid.trading.command.application.RunTradingCycle
import com.traid.trading.command.domain.vo.TradingMode
import com.traid.trading.infra.file.LoadedRules
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.DisposableBean
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import java.time.Duration

/**
 * 배선과 스케줄만 한다. 시작 정책(대사 차이는 전체 정지, 정지 파일 대비책, 진입 기준값 확인)은 [EngineStartup]이 정한다.
 * 시작 정책이 전체 정지를 어디에도 남기지 못하면 예외가 나서 순환을 예약하기 전에 엔진이 멈춘다.
 * 순환 하나가 실패해도 기록하고 다음 순환으로 이어 간다. 순환마다 심장박동을 쓴다.
 */
class EngineRunner(
    private val cycle: RunTradingCycle,
    private val startup: EngineStartup,
    private val rules: LoadedRules,
    private val mode: TradingMode,
    private val delay: Duration,
    private val autostart: Boolean = true,
) : ApplicationRunner,
    DisposableBean {
    private val log = LoggerFactory.getLogger(EngineRunner::class.java)
    private val scheduler =
        ThreadPoolTaskScheduler().apply {
            poolSize = 1
            setThreadNamePrefix("engine-cycle-")
            initialize()
        }

    override fun run(args: ApplicationArguments) {
        startup() // 전체 정지를 남기지 못하면 여기서 예외가 나고 순환은 예약되지 않는다.
        if (autostart) {
            scheduler.scheduleWithFixedDelay({ tick() }, delay)
            log.info("engine started: mode={} rules={} ({}) cycle delay={}", mode, rules.version, rules.hash.take(12), delay)
        }
    }

    fun startup(): ReconciliationReport = startup.start()

    /** 순환 한 번. 실패는 가두고 심장박동은 늘 쓴다. */
    fun tick() {
        startup.tick()
        try {
            cycle.run()
        } catch (e: Exception) {
            log.error("trading cycle failed: {}", e.javaClass.simpleName, e)
        }
        startup.heartbeat()
    }

    override fun destroy() {
        scheduler.shutdown()
    }
}
