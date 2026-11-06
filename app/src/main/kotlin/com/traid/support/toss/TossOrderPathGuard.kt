package com.traid.support.toss

import java.net.URI

/**
 * 1단계에서는 토스 주문 API를 호출하지 않는다. 금지 경로는 이 파일에만 선언한다(훅이 다른 코드 파일의 사용을 막는다).
 */
object TossOrderPathGuard {
    private val FORBIDDEN_PREFIXES = listOf("/api/v1/orders", "/api/v1/conditional-orders")

    fun check(path: String) {
        val normalized = normalize(path)
        check(FORBIDDEN_PREFIXES.none { normalized.startsWith(it) }) { "토스 주문 API는 1단계에서 호출하지 않는다" }
    }

    /** 대소문자, 중복 슬래시, `..` 로 우회하지 못하게 정규화한다. 해석할 수 없는 경로는 거부한다. */
    private fun normalize(path: String): String {
        val raw = path.substringBefore('?').lowercase()
        val normalized =
            try {
                URI(raw.replace(Regex("/{2,}"), "/")).normalize().path ?: raw
            } catch (e: Exception) {
                error("토스 주문 API는 1단계에서 호출하지 않는다")
            }
        return normalized
    }
}
