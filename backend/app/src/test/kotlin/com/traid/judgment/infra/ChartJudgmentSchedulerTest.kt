package com.traid.judgment.infra

import com.traid.judgment.command.application.JudgeChartService
import com.traid.judgment.infra.chart.ChartJudgmentScheduler
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.scheduling.annotation.Scheduled
import kotlin.test.assertEquals

class ChartJudgmentSchedulerTest {
    private val runner =
        ApplicationContextRunner()
            .withBean(JudgeChartService::class.java, { mockk<JudgeChartService>() })
            .withUserConfiguration(ChartJudgmentScheduler::class.java)

    @Test
    fun isNotCreatedWhenSchedulingIsOff() {
        runner.withPropertyValues("traid.scheduling.enabled=false").run { ctx ->
            assertEquals(0, ctx.getBeansOfType(ChartJudgmentScheduler::class.java).size)
        }
    }

    @Test
    fun isCreatedByDefaultAndWhenOn() {
        runner.run { ctx -> assertEquals(1, ctx.getBeansOfType(ChartJudgmentScheduler::class.java).size) }
        runner.withPropertyValues("traid.scheduling.enabled=true").run { ctx ->
            assertEquals(1, ctx.getBeansOfType(ChartJudgmentScheduler::class.java).size)
        }
    }

    @Test
    fun runsAfterEachCloseInKoreanTime() {
        val kr = ChartJudgmentScheduler::class.java.getMethod("runKr").getAnnotation(Scheduled::class.java)
        val us = ChartJudgmentScheduler::class.java.getMethod("runUs").getAnnotation(Scheduled::class.java)
        assertEquals("0 10 16 * * MON-FRI", kr.cron)
        assertEquals("Asia/Seoul", kr.zone)
        assertEquals("0 30 6 * * TUE-SAT", us.cron)
        assertEquals("Asia/Seoul", us.zone)
    }
}
