package com.traid.news.infra.file

import org.springframework.beans.factory.config.YamlMapFactoryBean
import org.springframework.core.io.ClassPathResource

/** 한투 뉴스의 종목 코드는 느슨해서 코드만으로는 기사를 남기지 않는다. */
class NewsRelevance(
    marketTerms: List<String>,
    excludeTerms: List<String>,
    private val nameSource: () -> Map<String, String> = { emptyMap() },
) {
    private val market = marketTerms.map { it.lowercase() }
    private val exclude = excludeTerms.map { it.lowercase() }

    fun names(): Map<String, String> = nameSource()

    fun keep(
        title: String,
        codes: Collection<String>,
        names: Map<String, String>,
    ): Boolean {
        if (names.isEmpty()) return keep(title, codes.isNotEmpty())
        val squeezed = squeeze(title)
        if (codes.any { code -> names[code]?.let { nameForms(it).any(squeezed::contains) } == true }) return true
        return keep(title, false)
    }

    fun keep(
        title: String,
        hasStockCode: Boolean,
    ): Boolean {
        if (hasStockCode) return true
        val t = title.lowercase()
        if (exclude.any(t::contains)) return false
        return market.any(t::contains)
    }

    private fun squeeze(text: String) = text.lowercase().filterNot(Char::isWhitespace)

    private fun nameForms(name: String): List<String> {
        val bare = squeeze(name.replace("(주)", "").replace("㈜", ""))
        return listOf(squeeze(name), bare).filter { it.length >= 2 }.distinct()
    }

    companion object {
        fun load(
            path: String = "news-relevance.yml",
            names: () -> Map<String, String> = { emptyMap() },
        ): NewsRelevance {
            val factory = YamlMapFactoryBean()
            factory.setResources(ClassPathResource(path))
            val map = factory.getObject().orEmpty()
            return NewsRelevance(strings(map["marketTerms"]), strings(map["excludeTerms"]), names)
        }

        fun default(): NewsRelevance = load()

        private fun strings(v: Any?) = (v as? List<*>).orEmpty().mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
    }
}
