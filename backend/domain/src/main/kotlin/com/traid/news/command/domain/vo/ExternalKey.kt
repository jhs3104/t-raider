package com.traid.news.command.domain.vo

import com.traid.common.sha256Hex
import java.net.URI

/** 출처가 준 기사 키를 정규화한 값. 같은 키면 같은 기사다(수집 중복 제거). */
@JvmInline
value class ExternalKey(
    val value: String,
) {
    companion object {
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

        /** 한투 뉴스. scope는 kr·us. */
        fun ofKis(
            scope: String,
            key: String,
        ): ExternalKey = bounded("kis-$scope:${key.trim()}")

        fun ofEdgar(accessionNumber: String): ExternalKey = bounded("edgar:${accessionNumber.trim()}")

        private fun bounded(normalized: String): ExternalKey {
            if (normalized.length <= MAX_LENGTH) return ExternalKey(normalized)
            return ExternalKey(HASHED_PREFIX + sha256Hex(normalized))
        }
    }
}
