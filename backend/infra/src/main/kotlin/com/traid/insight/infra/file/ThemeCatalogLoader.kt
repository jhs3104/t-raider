package com.traid.insight.infra.file

import com.traid.common.Symbol
import com.traid.insight.command.domain.vo.Theme
import org.springframework.beans.factory.config.YamlMapFactoryBean
import org.springframework.core.io.ClassPathResource

/** themes.yml의 themes 목록. */
object ThemeCatalogLoader {
    fun load(path: String = "themes.yml"): List<Theme> {
        val factory = YamlMapFactoryBean()
        factory.setResources(ClassPathResource(path))
        val map = factory.getObject() ?: return emptyList()
        return (map["themes"] as? List<*>).orEmpty().mapNotNull { entry ->
            val m = entry as? Map<*, *> ?: return@mapNotNull null
            val id = m["id"]?.toString()?.trim().orEmpty()
            val name = m["name"]?.toString()?.trim().orEmpty()
            if (id.isEmpty() || name.isEmpty()) return@mapNotNull null
            Theme(id, name, strings(m["keywords"]), strings(m["symbols"]).map { Symbol(it) })
        }
    }

    private fun strings(v: Any?) = (v as? List<*>).orEmpty().mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
}
