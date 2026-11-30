package com.traid.insight.command.domain.entity

import java.time.Instant

data class ThemeCandidate(
    val name: String,
    val firstSeenAt: Instant,
    val articleCount: Int,
    val status: Status,
) {
    enum class Status { PROPOSED, APPROVED, REJECTED }
}
