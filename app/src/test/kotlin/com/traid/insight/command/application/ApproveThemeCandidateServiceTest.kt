package com.traid.insight.command.application

import com.traid.insight.command.domain.ThemeCandidate
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ApproveThemeCandidateServiceTest {
    private val candidates = FakeCandidates()
    private val catalog = ThemeCatalog(CATALOG, candidates)

    @Test
    fun approvedCandidateJoinsCatalog() {
        candidates.upsertProposed("우주항공", NOW)
        assertEquals(CATALOG, catalog.themes())
        assertTrue(ApproveThemeCandidateService(candidates).approve("우주항공"))
        assertEquals(ThemeCandidate.Status.APPROVED, candidates.findAll().single().status)
        val added = catalog.themes().last()
        assertEquals("우주항공", added.name)
        assertEquals(listOf("우주항공"), added.keywords)
        assertTrue(added.id.startsWith("user-"))
        assertEquals(added.id, catalog.themes().last().id)
    }

    @Test
    fun asciiNameBecomesSlugAndOnlyProposedCanBeApprovedOrRejected() {
        candidates.upsertProposed("Space X", NOW)
        val svc = ApproveThemeCandidateService(candidates)
        assertTrue(svc.approve("Space X"))
        assertEquals("user-space-x", catalog.themes().last().id)
        assertFalse(svc.approve("Space X"))
        assertFalse(svc.reject("없는후보"))
        candidates.upsertProposed("로봇청소기", NOW)
        assertTrue(svc.reject("로봇청소기"))
        assertEquals(CATALOG.size + 1, catalog.themes().size)
    }
}
