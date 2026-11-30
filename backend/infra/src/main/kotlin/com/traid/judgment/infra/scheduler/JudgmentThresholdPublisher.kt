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

/**
 * 모델마다 지금 적용하는 기준값을 DB(`judgment_threshold`)에 남긴다. 매매 엔진은 설정 파일이 아니라 이 값(과 판정에 저장된 기준값)만 본다.
 * 시작할 때 한 번 시도하고, 실패하면 성공할 때까지 [JudgmentThresholdRetry]가 다시 시도한다. 실패해도 앱은 뜬다.
 */
class JudgmentThresholdPublisher(
    private val models: () -> Collection<String>,
    private val policy: ThresholdPolicy,
    private val store: JudgmentThresholdStore,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(JudgmentThresholdPublisher::class.java)

    @Volatile var published: Boolean = false
        private set

    /** 한 번 시도한다. 성공하면 true. 실패는 로그만 남긴다. */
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

/** 시작할 때 발행하지 못했다면 30초마다 성공할 때까지 다시 발행한다. 스케줄러가 꺼져 있으면 없다. */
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
