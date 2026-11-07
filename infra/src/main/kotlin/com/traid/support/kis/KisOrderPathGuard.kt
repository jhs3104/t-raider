package com.traid.support.kis

import java.net.URI

/**
 * 한국투자증권도 읽기 전용이다. 허용하는 호출은 접속키·접근 토큰 발급, 해외지수 시세 조회(GET), 마스터 파일 내려받기뿐이고,
 * 주문·잔고 계열(`/uapi/.../trading/...`)은 호출하지 않는다. 금지 경로는 이 파일에만 선언한다.
 */
object KisOrderPathGuard {
    private const val FORBIDDEN_SEGMENT = "trading"
    private const val MESSAGE = "한투 주문·잔고 API는 1단계에서 호출하지 않는다"

    fun check(path: String) {
        val segments = normalize(path).split('/')
        check(FORBIDDEN_SEGMENT !in segments) { MESSAGE }
    }

    /** 대소문자, 중복 슬래시, `..` 로 우회하지 못하게 정규화한다. 해석할 수 없는 경로는 거부한다. */
    private fun normalize(path: String): String {
        val raw = path.substringBefore('?').lowercase()
        return try {
            URI(raw.replace(Regex("/{2,}"), "/")).normalize().path ?: raw
        } catch (e: Exception) {
            error(MESSAGE)
        }
    }
}
