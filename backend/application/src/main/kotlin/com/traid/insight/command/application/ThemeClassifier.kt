package com.traid.insight.command.application

import com.traid.insight.command.domain.vo.Theme
import com.traid.news.query.ArticleView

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
