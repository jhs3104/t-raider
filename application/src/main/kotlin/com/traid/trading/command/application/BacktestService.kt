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

/**
 * 백테스트를 요청 스레드 밖에서 돌린다. 한 번에 하나만 돌고, [timeout]이 지나면 중단한다.
 * [runner]는 규칙 파일을 읽지 못했거나 일봉을 줄 수 없으면 예외를 던진다.
 */
class BacktestService(
    private val runner: () -> BacktestRunner,
    private val timeout: Duration = DEFAULT_TIMEOUT,
) {
    private val running = AtomicBoolean(false)
    private val executor =
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "backtest").apply { isDaemon = true }
        }

    fun run(
        from: LocalDate,
        to: LocalDate,
        priceOnly: Boolean,
        symbols: List<String> = emptyList(),
        entryPaths: List<String>? = null,
        exitPolicy: String? = null,
        chartFilter: Boolean? = null,
    ): BacktestRecord {
        if (!running.compareAndSet(false, true)) throw BacktestBusy()
        val future =
            try {
                executor.submit(Callable { runner().run(from, to, priceOnly, symbols, entryPaths, exitPolicy, chartFilter) })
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
            // 취소한 작업이 아직 끝나지 않았어도 다음 요청을 받는다. 같은 스레드가 이어서 처리한다.
            running.set(false)
        }
    }

    companion object {
        /**
         * 지수 구성 종목 200개(시장마다 100개)의 일봉을 받는 데 걸리는 시간(요청 사이 간격 때문에 약 1.5~2분)에 여유를 둔 상한이다.
         * 무한정 기다리지 않는다: 넘기면 작업을 중단하고 503을 낸다.
         */
        val DEFAULT_TIMEOUT: Duration = Duration.ofMinutes(5)
    }
}
