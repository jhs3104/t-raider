package com.traid.insight.infra.persistence

import com.traid.insight.command.domain.entity.GeopoliticsBriefing
import com.traid.insight.command.domain.entity.ThemeCandidate
import com.traid.insight.command.domain.repository.BriefingRepository
import com.traid.insight.command.domain.repository.ThemeAssignmentRepository
import com.traid.insight.command.domain.repository.ThemeCandidateRepository
import com.traid.insight.command.domain.vo.GeopoliticsCategory
import com.traid.insight.command.domain.vo.ImpactDirection
import com.traid.support.DbTest
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InsightRepositoryJdbcTest : DbTest() {
    @Autowired lateinit var assignments: ThemeAssignmentRepository

    @Autowired lateinit var candidates: ThemeCandidateRepository

    @Autowired lateinit var briefings: BriefingRepository

    private val t0 = Instant.parse("2026-11-07T00:00:00Z")

    @Test
    fun classificationMarkerAndAssignmentsReplace() {
        val id = UUID.randomUUID()
        assertTrue(assignments.classifiedIds(listOf(id), "v1").isEmpty())
        assignments.saveClassification(id, "v1", t0, emptyList(), t0)
        assertEquals(setOf(id), assignments.classifiedIds(listOf(id), "v1"))
        assertTrue(assignments.classifiedIds(listOf(id), "v2").isEmpty())
        assignments.saveClassification(id, "v2", t0, listOf("battery", "defense"), t0)
        assignments.saveClassification(id, "v3", t0, listOf("battery"), t0)
        assertEquals(listOf("battery"), assignments.assignmentsSince(t0.minusSeconds(1)).filter { it.articleId == id }.map { it.themeId })
        assertTrue(assignments.assignmentsSince(t0.plusSeconds(1)).none { it.articleId == id })
    }

    @Test
    fun candidateUpsertCountsAndStatusTransitions() {
        val name = "후보-" + UUID.randomUUID().toString().take(8)
        candidates.upsertProposed(name, t0)
        candidates.upsertProposed(name, t0.plusSeconds(60))
        val c = candidates.findByStatus().single { it.name == name }
        assertEquals(2, c.articleCount)
        assertEquals(t0, c.firstSeenAt)
        assertEquals(ThemeCandidate.Status.PROPOSED, c.status)
        assertTrue(candidates.setStatus(name, ThemeCandidate.Status.PROPOSED, ThemeCandidate.Status.APPROVED))
        assertFalse(candidates.setStatus(name, ThemeCandidate.Status.PROPOSED, ThemeCandidate.Status.REJECTED))
        assertEquals(ThemeCandidate.Status.APPROVED, candidates.findByStatus().single { it.name == name }.status)
    }

    @Test
    fun latestBriefingPerCategory() {
        val ids = listOf(UUID.randomUUID(), UUID.randomUUID())

        fun b(
            at: Instant,
            s: String,
        ) = GeopoliticsBriefing(
            GeopoliticsCategory.CONFLICT,
            s,
            ImpactDirection.NEGATIVE,
            ImpactDirection.NEUTRAL,
            ids,
            at,
            "ollama:m",
            "ollama-briefing-v1",
        )
        briefings.save(b(t0, "old"))
        briefings.save(b(t0.plusSeconds(10800), "new"))
        val latest = briefings.latestPerCategory().single { it.category == GeopoliticsCategory.CONFLICT }
        assertEquals("new", latest.summary)
        assertEquals(ids, latest.sourceArticleIds)
        assertEquals(ImpactDirection.NEGATIVE, latest.krImpact)
    }
}
