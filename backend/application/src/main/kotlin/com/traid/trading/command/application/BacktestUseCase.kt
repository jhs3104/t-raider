package com.traid.trading.command.application

import java.time.Duration
import java.time.LocalDate
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

class BacktestBusy : RuntimeException("a backtest is already running")

class BacktestTimedOut(
    val limit: Duration,
) : RuntimeException("the backtest did not finish within ${limit.seconds}s")

/** 백테스트와 두 측정(ADR-0033)은 토스 일봉 호출 속도를 같이 쓰므로, 같은 실행기를 쓰는 것 가운데 한 번에 하나만 돈다. */
class BacktestExecutor {
    private val running = AtomicBoolean(false)
    private val executor =
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "backtest").apply { isDaemon = true }
        }

    fun <T> run(
        timeout: Duration,
        work: () -> T,
    ): T {
        if (!running.compareAndSet(false, true)) throw BacktestBusy()
        val future =
            try {
                executor.submit(Callable { work() })
            } catch (e: Exception) {
                running.set(false)
                throw e
            }
        try {
            return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            future.cancel(true)
            throw BacktestTimedOut(timeout)
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        } finally {
            running.set(false)
        }
    }
}

class BacktestUseCase(
    private val runner: () -> BacktestRunner,
    private val timeout: Duration = DEFAULT_TIMEOUT,
    private val executor: BacktestExecutor = BacktestExecutor(),
) {
    fun run(
        from: LocalDate,
        to: LocalDate,
        priceOnly: Boolean,
        symbols: List<String> = emptyList(),
        entryPaths: List<String>? = null,
        exitPolicy: String? = null,
        chartFilter: Boolean? = null,
    ): BacktestRecord = executor.run(timeout) { runner().run(from, to, priceOnly, symbols, entryPaths, exitPolicy, chartFilter) }

    companion object {
        /** 지수 구성 종목 200개의 일봉을 받는 데 약 1.5~2분 걸리는 것에 여유를 둔 상한. 넘기면 중단하고 503을 낸다. */
        val DEFAULT_TIMEOUT: Duration = Duration.ofMinutes(5)
    }
}
