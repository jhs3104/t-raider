package com.traid.news.infra.file

import org.springframework.beans.factory.config.YamlMapFactoryBean
import org.springframework.core.io.ClassPathResource

/**
 * 시장과 관련 없는 기사를 거르는 규칙(news-relevance.yml). 한투의 종목 코드는 느슨해서 코드만으로는 남기지 않는다.
 * 종목 코드가 있고 그 종목명(또는 짧은 형태)이 제목에 있으면 남긴다. 아니면 제목에 시장 용어가 있고
 * 비시장 용어가 없을 때만 남긴다. 종목명 표를 얻지 못하면(비어 있으면) 코드가 있으면 남기는 옛 규칙으로 돌아간다.
 */
class NewsRelevance(
    marketTerms: List<String>,
    excludeTerms: List<String>,
    private val nameSource: () -> Map<String, String> = { emptyMap() },
) {
    private val market = marketTerms.map { it.lowercase() }
    private val exclude = excludeTerms.map { it.lowercase() }

    /** 코드 -> 종목명 한 장. 요청이나 수집마다 한 번만 만들어 keep에 넘긴다. */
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
