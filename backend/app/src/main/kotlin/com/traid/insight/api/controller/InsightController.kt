package com.traid.insight.api.controller

import com.traid.insight.api.dto.ThemeCandidateApproval
import com.traid.insight.api.dto.ThemeCandidateDto
import com.traid.insight.command.application.ApproveThemeCandidateUseCase
import com.traid.insight.query.InsightQuery
import com.traid.support.web.assembler.OverviewAssembler
import com.traid.support.web.error.NotFoundException
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class InsightController(
    private val assembler: OverviewAssembler,
    private val insight: InsightQuery,
    private val approve: ApproveThemeCandidateUseCase,
) {
    @GetMapping("/api/themes")
    fun themes() = assembler.themes()

    @GetMapping("/api/theme-candidates")
    fun candidates() = insight.candidates().map { ThemeCandidateDto(it.name, it.firstSeenAt, it.articleCount, it.status) }

    @PostMapping("/api/theme-candidates/{name}/approve")
    fun approve(
        @PathVariable name: String,
    ): ThemeCandidateApproval {
        if (!approve.approve(name)) throw NotFoundException("승인할 수 있는 테마 후보가 없습니다")
        return ThemeCandidateApproval(name, "APPROVED")
    }

    @GetMapping("/api/briefings")
    fun briefings() = assembler.briefings()
}
