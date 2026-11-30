package com.traid.judgment.command.domain.service

import java.time.Duration
import java.time.Instant

object LatePolicyService {
    fun isLate(
        publishedAt: Instant,
        judgedAt: Instant,
        lateAfter: Duration,
    ): Boolean = Duration.between(publishedAt, judgedAt) > lateAfter
}
