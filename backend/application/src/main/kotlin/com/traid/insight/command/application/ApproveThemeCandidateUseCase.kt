package com.traid.insight.command.application

import com.traid.insight.command.domain.entity.ThemeCandidate
import com.traid.insight.command.domain.repository.ThemeCandidateRepository

/** themes.yml은 고치지 않는다. */
class ApproveThemeCandidateUseCase(
    private val candidates: ThemeCandidateRepository,
) {
    fun approve(name: String): Boolean = candidates.setStatus(name, ThemeCandidate.Status.PROPOSED, ThemeCandidate.Status.APPROVED)
}
