package com.traid.judgment.command.domain.service

import java.time.Duration
import java.time.Instant

object LatePolicyService {
    /** 발행 후 lateAfter를 초과했을 때만 true. */
    fun isLate(
        publishedAt: Instant,
        judgedAt: Instant,
        lateAfter: Duration,
    ): Boolean = Duration.between(publishedAt, judgedAt) > lateAfter
}
