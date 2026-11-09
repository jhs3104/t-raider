package com.traid.news.infra

import org.springframework.beans.factory.config.YamlMapFactoryBean
import org.springframework.core.io.ClassPathResource
import java.net.URI
import java.util.Locale

/** news-filters.yml: 연예·스포츠 호스트와 연예 용어. 수집할 때와 저장된 기사를 읽을 때 같은 규칙을 쓴다. */
class NewsFilters(
    blockedHosts: List<String>,
    entertainmentTerms: List<String>,
) {
    val blockedHosts: List<String> = blockedHosts.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }
    val entertainmentTerms: List<String> = entertainmentTerms.map { it.trim() }.filter { it.isNotEmpty() }

    /** 링크의 호스트가 막은 호스트이거나 그 하위 호스트인가. 파싱 못 하는 링크는 막지 않는다. */
    fun isBlockedUrl(url: String?): Boolean {
        val host = hostOf(url) ?: return false
        return blockedHosts.any { matches(host, it) }
    }

    fun hasEntertainmentTerm(title: String): Boolean = entertainmentTerms.any { title.contains(it) }

    /** SQL like 패턴(소문자 url 기준). [isBlockedUrl]과 같은 뜻이다. */
    fun blockedUrlPatterns(): List<String> =
        blockedHosts.flatMap { h ->
            if ('.' in h) listOf("%://$h/%", "%.$h/%", "%://$h", "%.$h") else listOf("%://$h.%", "%.$h.%")
        }

    private fun matches(
        host: String,
        blocked: String,
    ): Boolean =
        if ('.' in blocked) {
            host == blocked || host.endsWith(".$blocked")
        } else {
            host.startsWith("$blocked.") || host.contains(".$blocked.")
        }

    private fun hostOf(url: String?): String? =
        url
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { runCatching { URI(it).host }.getOrNull() }
            ?.lowercase(Locale.ROOT)

    companion object {
        fun load(path: String = "news-filters.yml"): NewsFilters {
            val factory = YamlMapFactoryBean()
            factory.setResources(ClassPathResource(path))
            val map = factory.getObject().orEmpty()

            fun list(key: String) = (map[key] as? List<*>).orEmpty().mapNotNull { it?.toString() }
            return NewsFilters(list("blocked-hosts"), list("entertainment-terms"))
        }
    }
}
