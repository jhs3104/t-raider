package com.traid.insight.command.application

import com.traid.insight.command.domain.entity.GeopoliticsBriefing
import com.traid.insight.command.domain.vo.GeopoliticsCategory
import com.traid.news.query.ArticleView

interface BriefingWriter {
    val enabled: Boolean

    /** 근거 기사가 없으면 null. 호출하는 쪽도 기사가 0건이면 부르지 않는다. */
    fun write(
        category: GeopoliticsCategory,
        articles: List<ArticleView>,
    ): GeopoliticsBriefing?
}
