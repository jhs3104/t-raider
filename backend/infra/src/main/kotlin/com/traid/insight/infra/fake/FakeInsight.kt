package com.traid.insight.infra.fake

import com.traid.insight.command.application.BriefingWriter
import com.traid.insight.command.application.ThemeClassification
import com.traid.insight.command.application.ThemeClassifier
import com.traid.insight.command.domain.entity.GeopoliticsBriefing
import com.traid.insight.command.domain.vo.GeopoliticsCategory
import com.traid.insight.command.domain.vo.ImpactDirection
import com.traid.insight.command.domain.vo.Theme
import com.traid.news.query.ArticleView
import java.time.Clock

/** fake 프로필용. 제목·요약에 테마 키워드가 있으면 그 테마에 배정한다. */
class FakeThemeClassifier : ThemeClassifier {
    override val enabled: Boolean = true
    override val promptVersion: String = "fake-theme-v1"

    override fun classify(
        article: ArticleView,
        catalog: List<Theme>,
    ): ThemeClassification {
        val text = "${article.title} ${article.summary}".lowercase()
        val ids = catalog.filter { t -> t.keywords.any { text.contains(it.lowercase()) } }.map { it.id }
        return ThemeClassification(ids, null)
    }
}

/** fake 프로필용. 카테고리마다 고정된 한국어 요약을 낸다. */
class FakeBriefingWriter(
    private val clock: Clock,
) : BriefingWriter {
    override val enabled: Boolean = true

    override fun write(
        category: GeopoliticsCategory,
        articles: List<ArticleView>,
    ): GeopoliticsBriefing? {
        if (articles.isEmpty()) return null
        val (kr, us) = IMPACTS.getValue(category)
        return GeopoliticsBriefing(
            category,
            SUMMARIES.getValue(category),
            kr,
            us,
            articles.map { it.id },
            clock.instant(),
            "fake",
            "fake-briefing-v1",
        )
    }

    private companion object {
        val SUMMARIES =
            mapOf(
                GeopoliticsCategory.RATES to "주요국 중앙은행이 금리 동결 기조를 이어가며 인하 시점을 저울질하고 있다.",
                GeopoliticsCategory.FX to "달러 강세가 이어지며 원화 약세 압력이 커지고 있다.",
                GeopoliticsCategory.CONFLICT to "중동과 동유럽의 긴장이 이어지며 안전자산 선호가 강해지고 있다.",
                GeopoliticsCategory.TRADE to "주요국 간 관세 협상이 진행 중이며 수출 업종의 불확실성이 남아 있다.",
                GeopoliticsCategory.OIL to "산유국 감산 기조 속에 국제 유가가 등락을 거듭하고 있다.",
                GeopoliticsCategory.OTHER to "특이 사항이 없다.",
            )
        val IMPACTS =
            mapOf(
                GeopoliticsCategory.RATES to (ImpactDirection.NEUTRAL to ImpactDirection.NEUTRAL),
                GeopoliticsCategory.FX to (ImpactDirection.NEGATIVE to ImpactDirection.POSITIVE),
                GeopoliticsCategory.CONFLICT to (ImpactDirection.NEGATIVE to ImpactDirection.NEUTRAL),
                GeopoliticsCategory.TRADE to (ImpactDirection.NEGATIVE to ImpactDirection.NEGATIVE),
                GeopoliticsCategory.OIL to (ImpactDirection.NEGATIVE to ImpactDirection.NEUTRAL),
                GeopoliticsCategory.OTHER to (ImpactDirection.NEUTRAL to ImpactDirection.NEUTRAL),
            )
    }
}
