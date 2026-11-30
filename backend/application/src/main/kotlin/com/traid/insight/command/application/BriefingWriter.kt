package com.traid.insight.command.application

import com.traid.insight.command.domain.entity.GeopoliticsBriefing
import com.traid.insight.command.domain.vo.GeopoliticsCategory
import com.traid.news.query.ArticleView

interface BriefingWriter {
    val enabled: Boolean

    fun write(
        category: GeopoliticsCategory,
        articles: List<ArticleView>,
    ): GeopoliticsBriefing?
}
