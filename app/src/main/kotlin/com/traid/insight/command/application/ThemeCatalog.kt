package com.traid.insight.command.application

import com.traid.insight.command.domain.Theme
import com.traid.insight.command.domain.ThemeCandidate
import com.traid.insight.command.domain.ThemeCandidateRepository
import java.security.MessageDigest

/** themes.yml(base)에 DB에서 승인한 후보를 합친 테마 목록. */
class ThemeCatalog(
    private val base: List<Theme>,
    private val candidates: ThemeCandidateRepository,
) {
    fun themes(): List<Theme> {
        val approved =
            candidates
                .findAll()
                .filter { it.status == ThemeCandidate.Status.APPROVED }
                .map { Theme(userThemeId(it.name), it.name, listOf(it.name)) }
        return (base + approved).distinctBy { it.id }
    }

    companion object {
        private const val HASH_HEX = 8

        /** 영문·숫자 이름은 슬러그, 그 밖(한글 등)은 이름의 SHA-256 앞 8자리. */
        fun userThemeId(name: String): String {
            val slug = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
            val plain = slug.isNotEmpty() && name.all { it.code < 128 }
            return "user-" +
                if (plain) {
                    slug
                } else {
                    MessageDigest
                        .getInstance("SHA-256")
                        .digest(name.toByteArray())
                        .joinToString("") { "%02x".format(it) }
                        .take(HASH_HEX)
                }
        }
    }
}
