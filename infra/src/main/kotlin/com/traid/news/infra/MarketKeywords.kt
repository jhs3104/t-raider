package com.traid.news.infra

import org.springframework.beans.factory.config.YamlMapFactoryBean
import org.springframework.core.io.ClassPathResource

/** market-keywords.yml의 keywords 목록. */
object MarketKeywords {
    fun load(path: String = "market-keywords.yml"): List<String> {
        val factory = YamlMapFactoryBean()
        factory.setResources(ClassPathResource(path))
        val map = factory.getObject() ?: return emptyList()
        return (map["keywords"] as? List<*>).orEmpty().mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
    }
}
