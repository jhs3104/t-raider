package com.traid.judgment.infra.scheduler

import com.traid.judgment.command.domain.vo.ThresholdPolicy
import com.traid.judgment.infra.persistence.JudgmentThresholdStore
import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationRunner
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.time.Clock

/** 매매 엔진은 설정 파일이 아니라 judgment_threshold와 판정에 저장된 기준값만 본다. */
class JudgmentThresholdPublisher(
    private val models: () -> Collection<String>,
    private val policy: ThresholdPolicy,
    private val store: JudgmentThresholdStore,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(JudgmentThresholdPublisher::class.java)

    @Volatile var published: Boolean = false
        private set

    fun publish(): Boolean {
        published =
            try {
                val values: Map<String, BigDecimal> = models().associateWith { policy.thresholdFor(it) }
                store.publish(values, clock.instant())
                true
            } catch (e: Exception) {
                log.warn("could not publish judgment thresholds (will retry): {}", e.javaClass.simpleName)
                false
            }
        return published
    }

    fun runner() = ApplicationRunner { publish() }
}

@Component
@ConditionalOnProperty("traid.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class JudgmentThresholdRetry(
    private val publisher: JudgmentThresholdPublisher,
) {
    @Scheduled(initialDelayString = "PT30S", fixedDelayString = "PT30S")
    fun retry() {
        if (!publisher.published) publisher.publish()
    }
}
