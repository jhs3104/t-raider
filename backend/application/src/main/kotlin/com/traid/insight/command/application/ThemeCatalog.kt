package com.traid.insight.command.application

import com.traid.common.sha256Hex
import com.traid.insight.command.domain.entity.ThemeCandidate
import com.traid.insight.command.domain.repository.ThemeCandidateRepository
import com.traid.insight.command.domain.vo.Theme

class ThemeCatalog(
    private val base: List<Theme>,
    private val candidates: ThemeCandidateRepository,
) {
    fun themes(): List<Theme> {
        val approved =
            candidates
                .findByStatus(setOf(ThemeCandidate.Status.APPROVED))
                .map { Theme(userThemeId(it.name), it.name, listOf(it.name)) }
        return (base + approved).distinctBy { it.id }
    }

    companion object {
        private const val HASH_HEX = 8

        fun userThemeId(name: String): String {
            val slug = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
            val plain = slug.isNotEmpty() && name.all { it.code < 128 }
            return "user-" +
                if (plain) {
                    slug
                } else {
                    sha256Hex(name).take(HASH_HEX)
                }
        }
    }
}
