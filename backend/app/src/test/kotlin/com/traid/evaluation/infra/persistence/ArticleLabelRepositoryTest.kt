package com.traid.evaluation.infra.persistence

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.evaluation.command.domain.entity.ArticleLabel
import com.traid.evaluation.command.domain.repository.ArticleLabelRepository
import com.traid.evaluation.command.domain.vo.LabelTarget
import com.traid.evaluation.command.domain.vo.LabelValue
import com.traid.support.DbTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ArticleLabelRepositoryTest : DbTest() {
    @Autowired lateinit var repo: ArticleLabelRepository

    @Autowired lateinit var jdbc: JdbcTemplate

    private val t0 = Instant.parse("2026-11-19T00:00:00Z")
    private val stock = LabelTarget(Symbol("005930"), Market.KR)
    private val wide = LabelTarget(null, Market.KR)

    @BeforeEach
    fun clean() {
        jdbc.update("delete from article_label")
    }

    @Test
    fun savesAndFindsStockAndMarketWideTargetsSeparately() {
        val id = UUID.randomUUID()
        repo.save(ArticleLabel(id, stock, LabelValue.POSITIVE, t0, "메모"))
        repo.save(ArticleLabel(id, wide, LabelValue.NEUTRAL, t0))
        assertEquals(LabelValue.POSITIVE, repo.find(id, stock)?.label)
        assertEquals("메모", repo.find(id, stock)?.note)
        assertEquals(LabelValue.NEUTRAL, repo.find(id, wide)?.label)
        assertNull(repo.find(id, LabelTarget(Symbol("000660"), Market.KR)))
    }

    @Test
    fun editingOverwritesTheCurrentLabelAndKeepsRevision() {
        val id = UUID.randomUUID()
        repo.save(ArticleLabel(id, stock, LabelValue.POSITIVE, t0))
        val l = assertNotNull(repo.find(id, stock))
        l.relabel(LabelValue.NEGATIVE, t0.plusSeconds(60))
        repo.save(l)
        val back = assertNotNull(repo.find(id, stock))
        assertEquals(LabelValue.NEGATIVE, back.label)
        assertEquals(2, back.revision)
        assertEquals(t0.plusSeconds(60), back.labeledAt)
        assertEquals(1, repo.all().size)
    }

    @Test
    fun deleteReportsWhetherARowWasRemoved() {
        val id = UUID.randomUUID()
        repo.save(ArticleLabel(id, stock, LabelValue.POSITIVE, t0))
        assertTrue(repo.delete(id, stock))
        assertFalse(repo.delete(id, stock))
        assertNull(repo.find(id, stock))
    }

    @Test
    fun recentIsNewestFirstAndLimited() {
        val ids = (0..2).map { UUID.randomUUID() }
        ids.forEachIndexed { i, id -> repo.save(ArticleLabel(id, stock, LabelValue.NEUTRAL, t0.plusSeconds(i * 10L))) }
        assertEquals(listOf(ids[2], ids[1]), repo.recent(2).map { it.articleId })
    }

    @Test
    fun labeledPairsAndCountsByMarket() {
        val a = UUID.randomUUID()
        val b = UUID.randomUUID()
        repo.save(ArticleLabel(a, stock, LabelValue.POSITIVE, t0))
        repo.save(ArticleLabel(a, wide, LabelValue.NEUTRAL, t0))
        repo.save(ArticleLabel(b, LabelTarget(Symbol("NVDA"), Market.US), LabelValue.NEGATIVE, t0))
        assertEquals(setOf(a to stock, a to wide), repo.labeledPairs(listOf(a, UUID.randomUUID())))
        assertEquals(mapOf(Market.KR to 2, Market.US to 1), repo.countByMarket())
    }
}
