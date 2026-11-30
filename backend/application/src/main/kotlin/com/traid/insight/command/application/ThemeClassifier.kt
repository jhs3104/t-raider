package com.traid.insight.command.application

import com.traid.insight.command.domain.vo.Theme
import com.traid.news.query.ArticleView

/** themeIds는 카탈로그 안의 id만. candidateName은 카탈로그에 없는 새 테마 제안(없으면 null). */
data class ThemeClassification(
    val themeIds: List<String>,
    val candidateName: String?,
)

interface ThemeClassifier {
    val enabled: Boolean
    val promptVersion: String

    fun classify(
        article: ArticleView,
        catalog: List<Theme>,
    ): ThemeClassification
}
