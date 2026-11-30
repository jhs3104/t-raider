package com.traid.judgment.infra.scheduler

import com.traid.judgment.command.domain.vo.ThresholdPolicy
import com.traid.judgment.infra.persistence.JudgmentThresholdStore
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JudgmentThresholdPublisherTest {
    private val store = mockk<JudgmentThresholdStore>()
    private val policy = ThresholdPolicy(BigDecimal("0.6"), mapOf("jev" to BigDecimal("0.7")))
    private val clock = Clock.fixed(Instant.parse("2026-11-23T00:00:00Z"), ZoneOffset.UTC)
    private val publisher = JudgmentThresholdPublisher({ listOf("jev", "kev") }, policy, store, clock)

    @Test
    fun aFailedPublishIsRetriedUntilItSucceeds() {
        every { store.publish(any(), any()) } throws IllegalStateException("db down")
        assertFalse(publisher.publish())
        assertFalse(publisher.published)

        val retry = JudgmentThresholdRetry(publisher)
        retry.retry() // 여전히 실패
        assertFalse(publisher.published)

        every { store.publish(any(), any()) } returns Unit
        retry.retry()
        assertTrue(publisher.published)
        verify(exactly = 3) { store.publish(mapOf("jev" to BigDecimal("0.7"), "kev" to BigDecimal("0.6")), clock.instant()) }

        retry.retry() // 발행했으면 더 하지 않는다
        verify(exactly = 3) { store.publish(any(), any()) } // 성공한 뒤에는 더 부르지 않았다
        assertEquals(true, publisher.published)
    }
}
