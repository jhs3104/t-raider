package com.traid.insight.command.application

import com.traid.common.Symbol
import com.traid.judgment.query.JudgmentQuery
import com.traid.judgment.query.JudgmentView
import com.traid.judgment.query.VerdictView
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.assertEquals

class ThemeBoardServiceTest {
    private class FakeJudgments(
        val list: List<JudgmentView>,
    ) : JudgmentQuery {
        override fun forArticles(ids: Collection<UUID>) = list.filter { it.articleId in ids }.groupBy { it.articleId }

        override fun primaryModelId() = "jev"

        override fun byIds(ids: Collection<UUID>) = list.filter { it.id in ids }

        override fun all(
            from: Instant,
            to: Instant,
        ) = list
    }

    private fun judgment(
        articleId: UUID,
        verdict: VerdictView,
        model: String = "jev",
        withheld: Boolean = false,
    ) = JudgmentView(
        UUID.randomUUID(),
        articleId,
        null,
        com.traid.common.Market.KR,
        model,
        verdict,
        BigDecimal("0.8"),
        withheld,
        null,
        NOW,
        NOW,
        false,
        false,
        "v1",
    )

    @Test
    fun boardCountsGrowthRatioAndSymbols() {
        val d = Duration.ofDays(1)
        val last =
            (1..3).map {
                article(
                    "a$it",
                    publishedAt = NOW.minus(d),
                    symbols =
                        setOf(
                            "005930",
                            if (it ==
                                1
                            ) {
                                "000660"
                            } else {
                                "005930"
                            },
                        ),
                )
            }
        val prior = article("p", publishedAt = NOW.minus(d.multipliedBy(10)))
        val outside = article("o", publishedAt = NOW.minus(d.multipliedBy(20)))
        val assignments = FakeAssignments()
        (last + prior + outside).forEach { assignments.saveClassification(it.id, "v", it.publishedAt, listOf("battery"), NOW) }
        val js =
            FakeJudgments(
                listOf(
                    judgment(last[0].id, VerdictView.POSITIVE),
                    judgment(last[1].id, VerdictView.NEGATIVE),
                    judgment(last[2].id, VerdictView.POSITIVE, withheld = true),
                    judgment(last[2].id, VerdictView.NEGATIVE, model = "kev"),
                ),
            )
        val svc =
            ThemeBoardService(
                ThemeCatalog(CATALOG.map { if (it.id == "battery") it.copy(symbols = listOf(Symbol("373220"))) else it }, FakeCandidates()),
                assignments,
                FakeArticles(last + prior + outside),
                js,
                Clock.fixed(NOW, ZoneOffset.UTC),
            )
        val rows = svc.board(NOW)
        val battery = rows.single { it.themeId == "battery" }
        assertEquals("battery", rows.first().themeId)
        assertEquals(3, battery.articles7d)
        assertEquals(0, BigDecimal("2").compareTo(battery.growth))
        assertEquals(0, BigDecimal("0.5").compareTo(battery.positiveRatio))
        assertEquals(listOf("373220", "005930", "000660"), battery.symbols.map { it.value })
        val semi = rows.single { it.themeId == "ai-semiconductor" }
        assertEquals(0, semi.articles7d)
        assertEquals(null, semi.growth)
        assertEquals(null, semi.positiveRatio)
    }
}
