package com.traid.news.command.domain

import java.net.URI
import java.security.MessageDigest

@JvmInline
value class ExternalKey(
    val value: String,
)

object ExternalKeys {
    /** 이보다 긴 키는 저장소 인덱스에 넣기 어려우므로 정규화한 키의 SHA-256으로 바꾼다. */
    const val MAX_LENGTH = 1000
    private const val HASHED_PREFIX = "h:"

    fun ofUrl(url: String): ExternalKey {
        val trimmed = url.trim()
        val uri = runCatching { URI(trimmed) }.getOrNull()
        val host = uri?.host
        if (uri == null || host == null) return bounded(trimmed.trimEnd('/'))
        val query =
            uri.rawQuery
                ?.split('&')
                ?.filter { it.isNotEmpty() && !it.substringBefore('=').lowercase().startsWith("utm_") }
                ?.joinToString("&")
                ?.ifEmpty { null }
        val port = if (uri.port >= 0) ":${uri.port}" else ""
        val path = (uri.rawPath ?: "").trimEnd('/')
        val key = "${uri.scheme.lowercase()}://${host.lowercase()}$port$path" + (query?.let { "?$it" } ?: "")
        return bounded(key)
    }

    fun ofDart(rceptNo: String): ExternalKey = bounded("dart:${rceptNo.trim()}")

    fun ofEdgar(accessionNumber: String): ExternalKey = bounded("edgar:${accessionNumber.trim()}")

    private fun bounded(normalized: String): ExternalKey {
        if (normalized.length <= MAX_LENGTH) return ExternalKey(normalized)
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        return ExternalKey(HASHED_PREFIX + digest.joinToString("") { "%02x".format(it) })
    }
}
