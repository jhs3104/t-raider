package com.traid.insight.command.application

import com.traid.insight.command.domain.entity.ThemeCandidate
import com.traid.insight.command.domain.vo.Theme
import com.traid.news.query.ArticleView
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClassifyThemesServiceTest {
    private val clock = Clock.fixed(NOW, ZoneOffset.UTC)

    private class StubClassifier(
        override val enabled: Boolean = true,
        val answer: (String) -> ThemeClassification,
    ) : ThemeClassifier {
        override val promptVersion = "ollama-theme-v1"
        val calls = mutableListOf<String>()

        override fun classify(
            article: ArticleView,
            catalog: List<Theme>,
        ): ThemeClassification {
            calls += article.title
            return answer(article.title)
        }
    }

    private val assignments = FakeAssignments()
    private val candidates = FakeCandidates()

    private fun service(
        articles: FakeArticles,
        classifier: ThemeClassifier,
    ) = ClassifyThemesService(articles, classifier, ThemeCatalog(CATALOG, candidates), assignments, candidates, clock)

    @Test
    fun classifiesLast24hOnceAndMarksUnmatched() {
        val a = article("HBM 증산")
        val b = article("날씨")
        val old = article("오래된", publishedAt = NOW.minus(Duration.ofHours(30)))
        val classifier =
            StubClassifier {
                if (it == "HBM 증산") ThemeClassification(listOf("ai-semiconductor"), null) else ThemeClassification(emptyList(), null)
            }
        val svc = service(FakeArticles(listOf(a, b, old)), classifier)
        assertEquals(2, svc.classifyPending().classified)
        assertEquals(listOf("ai-semiconductor"), assignments.assignments.map { it.themeId })
        assertEquals(2, classifier.calls.size)
        assertEquals(0, svc.classifyPending().classified)
        assertEquals(2, classifier.calls.size)
    }

    @Test
    fun unknownThemeIdsFromClassifierAreDropped() {
        val a = article("x")
        service(FakeArticles(listOf(a)), StubClassifier { ThemeClassification(listOf("nope", "battery"), null) }).classifyPending()
        assertEquals(listOf("battery"), assignments.assignments.map { it.themeId })
    }

    @Test
    fun candidateNameStoredAsProposed() {
        val list = listOf(article("a"), article("b"), article("c"), article("d"))
        val names = mapOf("a" to " 우주항공 ", "b" to "우주항공", "c" to "2차전지", "d" to "가".repeat(31))
        service(FakeArticles(list), StubClassifier { ThemeClassification(emptyList(), names[it]) }).classifyPending()
        val stored = candidates.findByStatus()
        assertEquals(listOf("우주항공"), stored.map { it.name })
        assertEquals(2, stored.single().articleCount)
        assertEquals(ThemeCandidate.Status.PROPOSED, stored.single().status)
    }

    @Test
    fun failedClassificationIsRetriedAndDisabledDoesNothing() {
        val a = article("a")
        var fail = true
        val classifier = StubClassifier { if (fail) error("boom") else ThemeClassification(emptyList(), null) }
        val svc = service(FakeArticles(listOf(a)), classifier)
        assertEquals(1, svc.classifyPending().failed)
        assertTrue(assignments.marked.isEmpty())
        fail = false
        assertEquals(1, svc.classifyPending().classified)
        val off = StubClassifier(enabled = false) { error("no") }
        assertEquals(0, service(FakeArticles(listOf(article("z"))), off).classifyPending().classified)
        assertTrue(off.calls.isEmpty())
    }

    @Test
    fun runStopsAfterThreeConsecutiveFailures() {
        val list = (1..6).map { article("a$it", publishedAt = NOW.minusSeconds(it * 60L)) }
        val classifier = StubClassifier { error("connection refused") }
        val report = service(FakeArticles(list), classifier).classifyPending()
        assertEquals(3, classifier.calls.size)
        assertEquals(3, report.failed)
        assertTrue(report.stopped)
    }

    @Test
    fun successResetsTheFailureStreak() {
        val list = (1..6).map { article("a$it", publishedAt = NOW.minusSeconds(it * 60L)) }
        var n = 0
        val classifier =
            StubClassifier {
                n++
                if (n % 3 == 0) ThemeClassification(emptyList(), null) else error("boom")
            }
        val report = service(FakeArticles(list), classifier).classifyPending()
        assertEquals(6, classifier.calls.size)
        assertEquals(false, report.stopped)
    }
}
