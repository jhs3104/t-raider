package com.traid.news.command.domain

import java.net.URI

@JvmInline
value class ExternalKey(
    val value: String,
)

object ExternalKeys {
    fun ofUrl(url: String): ExternalKey {
        val trimmed = url.trim()
        val uri = runCatching { URI(trimmed) }.getOrNull()
        val host = uri?.host
        if (uri == null || host == null) return ExternalKey(trimmed.trimEnd('/'))
        val query =
            uri.rawQuery
                ?.split('&')
                ?.filter { it.isNotEmpty() && !it.substringBefore('=').lowercase().startsWith("utm_") }
                ?.joinToString("&")
                ?.ifEmpty { null }
        val port = if (uri.port >= 0) ":${uri.port}" else ""
        val path = (uri.rawPath ?: "").trimEnd('/')
        val key = "${uri.scheme.lowercase()}://${host.lowercase()}$port$path" + (query?.let { "?$it" } ?: "")
        return ExternalKey(key)
    }

    fun ofDart(rceptNo: String): ExternalKey = ExternalKey("dart:${rceptNo.trim()}")

    fun ofEdgar(accessionNumber: String): ExternalKey = ExternalKey("edgar:${accessionNumber.trim()}")
}
