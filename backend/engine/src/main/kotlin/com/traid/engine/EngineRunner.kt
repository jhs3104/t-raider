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

/** EngineStartup이 전체 정지를 어디에도 남기지 못하면 예외로 멈추고 순환을 예약하지 않는다(fail closed). */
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
        startup()
        if (autostart) {
            scheduler.scheduleWithFixedDelay({ tick() }, delay)
            log.info("engine started: mode={} rules={} ({}) cycle delay={}", mode, rules.version, rules.hash.take(12), delay)
        }
    }

    fun startup(): ReconciliationReport = startup.start()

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
