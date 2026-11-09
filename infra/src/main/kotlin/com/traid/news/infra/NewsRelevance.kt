package com.traid.news.infra

import org.springframework.beans.factory.config.YamlMapFactoryBean
import org.springframework.core.io.ClassPathResource

/**
 * 시장과 관련 없는 기사를 거르는 규칙(news-relevance.yml). 종목 코드가 있으면 남기고,
 * 없으면 제목에 시장 용어가 있고 비시장 용어가 없을 때만 남긴다.
 */
class NewsRelevance(
    marketTerms: List<String>,
    excludeTerms: List<String>,
) {
    private val market = marketTerms.map { it.lowercase() }
    private val exclude = excludeTerms.map { it.lowercase() }

    fun keep(
        title: String,
        hasStockCode: Boolean,
    ): Boolean {
        if (hasStockCode) return true
        val t = title.lowercase()
        if (exclude.any(t::contains)) return false
        return market.any(t::contains)
    }

    companion object {
        fun load(path: String = "news-relevance.yml"): NewsRelevance {
            val factory = YamlMapFactoryBean()
            factory.setResources(ClassPathResource(path))
            val map = factory.getObject().orEmpty()
            return NewsRelevance(strings(map["marketTerms"]), strings(map["excludeTerms"]))
        }

        fun default(): NewsRelevance = load()

        private fun strings(v: Any?) = (v as? List<*>).orEmpty().mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
    }
}
