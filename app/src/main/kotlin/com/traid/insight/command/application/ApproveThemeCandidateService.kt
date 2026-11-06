package com.traid.insight.command.application

import com.traid.insight.command.domain.ThemeCandidate
import com.traid.insight.command.domain.ThemeCandidateRepository

/** 제안된 후보를 승인(카탈로그에 합류)하거나 거절한다. themes.yml은 고치지 않는다. */
class ApproveThemeCandidateService(
    private val candidates: ThemeCandidateRepository,
) {
    fun approve(name: String): Boolean = candidates.setStatus(name, ThemeCandidate.Status.PROPOSED, ThemeCandidate.Status.APPROVED)

    fun reject(name: String): Boolean = candidates.setStatus(name, ThemeCandidate.Status.PROPOSED, ThemeCandidate.Status.REJECTED)
}
