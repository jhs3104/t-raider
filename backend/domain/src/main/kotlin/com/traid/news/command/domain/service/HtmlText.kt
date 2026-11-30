package com.traid.news.command.domain.service

object HtmlText {
    private val TAG = Regex("<[^>]*>")
    private val ENTITY = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|quot|amp|lt|gt|apos);")
    private val SPACES = Regex("\\s+")

    fun clean(raw: String): String {
        val noTags = TAG.replace(raw, "")
        val decoded = ENTITY.replace(noTags) { decode(it.groupValues[1]) ?: it.value }
        return SPACES.replace(decoded, " ").trim()
    }

    private fun decode(entity: String): String? =
        when {
            entity == "quot" -> "\""
            entity == "amp" -> "&"
            entity == "lt" -> "<"
            entity == "gt" -> ">"
            entity == "apos" -> "'"
            entity.startsWith("#x") -> codePoint(entity.substring(2).toIntOrNull(16))
            else -> codePoint(entity.substring(1).toIntOrNull())
        }

    private fun codePoint(cp: Int?): String? = cp?.takeIf { Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) }
}
