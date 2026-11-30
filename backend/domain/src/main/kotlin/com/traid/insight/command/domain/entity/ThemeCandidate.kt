package com.traid.insight.command.domain.entity

import java.time.Instant

/** 분류 모델이 카탈로그 밖에서 제안한 테마 이름. 사람이 승인하면 카탈로그에 들어간다. */
data class ThemeCandidate(
    val name: String,
    val firstSeenAt: Instant,
    val articleCount: Int,
    val status: Status,
) {
    enum class Status { PROPOSED, APPROVED, REJECTED }
}
