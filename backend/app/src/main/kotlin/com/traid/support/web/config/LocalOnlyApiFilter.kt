package com.traid.support.web.config

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import java.net.InetAddress

/**
 * /api 전체를 이 기계의 브라우저 요청으로만 좁힌다. 이 앱은 혼자 쓰는 로컬 앱이고, 비상 정지나 토스 키처럼
 * 쓰기 요청이 있어 원격 주소 검사만으로는 DNS 리바인딩이나 같은 기계의 프록시를 막지 못한다. 그래서 다섯 가지를 모두 본다.
 * 원격 주소가 루프백, Host가 localhost/127.0.0.1/[::1](포트는 무관), Origin이 있으면 같은 호스트 집합,
 * Sec-Fetch-Site가 cross-site가 아님, X-Forwarded-For/Forwarded 없음. 어느 하나라도 어기면 이유를 밝히지 않고 403이다.
 */
@Component
class LocalOnlyApiFilter(
    @Value("\${traid.web.allowed-origins:}") configuredOrigins: List<String>,
    @Value("\${server.port:8080}") port: Int,
) : OncePerRequestFilter() {
    /** 이 앱 자신의 출처(서버 포트)와 Vite 개발 서버. traid.web.allowed-origins로 바꿀 수 있다. */
    private val allowedOrigins: Set<String> =
        configuredOrigins
            .map { it.trim().trimEnd('/').lowercase() }
            .filter { it.isNotEmpty() }
            .ifEmpty {
                listOf("localhost", "127.0.0.1").flatMap { h -> listOf("http://$h:$port", "http://$h:5173") }
            }.toSet()

    /** 어떤 경로도 건너뛰지 않는다. 정적 파일과 actuator도 이 기계의 요청만 받는다. */
    override fun shouldNotFilter(request: HttpServletRequest) = false

    /** 오류 디스패치(/error)도 같은 검사를 거친다. */
    public override fun shouldNotFilterErrorDispatch() = false

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        chain: FilterChain,
    ) {
        if (!isLocal(request) || oddPath(request.requestURI)) {
            response.status = HttpServletResponse.SC_FORBIDDEN
            response.contentType = "application/json;charset=UTF-8"
            response.writer.write("""{"error":"허용되지 않은 요청입니다"}""")
            return
        }
        chain.doFilter(request, response)
    }

    private fun isLocal(r: HttpServletRequest): Boolean {
        if (!loopback(r.remoteAddr)) return false
        if (hostOf(r) !in LOCAL_HOSTS) return false
        r.getHeader("Origin")?.let { if (it.trim().trimEnd('/').lowercase() !in allowedOrigins) return false }
        if (r.getHeader("Sec-Fetch-Site")?.trim()?.equals("cross-site", ignoreCase = true) == true) return false
        return r.getHeader("X-Forwarded-For") == null && r.getHeader("Forwarded") == null
    }

    private fun loopback(addr: String?) = addr != null && runCatching { InetAddress.getByName(addr).isLoopbackAddress }.getOrDefault(false)

    /** Host 헤더의 호스트 부분("localhost:5173", "[::1]:8080"). 헤더가 없으면 컨테이너가 정한 서버 이름을 쓴다. */
    private fun hostOf(r: HttpServletRequest): String? {
        val h = r.getHeader("Host")?.trim()?.lowercase()
        if (h == null) return r.serverName?.lowercase()?.let { if (it.contains(':') && !it.startsWith("[")) "[$it]" else it }
        return if (h.startsWith("[")) h.substringBefore(']', "") + "]" else h.substringBefore(':')
    }

    /**
     * 경로를 다르게 적어 /api 검사를 피하는 시도를 막는다. 원래 문자열 그대로 보고, 세미콜론(경로 매개변수),
     * 첫 구간의 퍼센트 인코딩, 인코딩된 슬래시·역슬래시·점, 겹친 슬래시가 있으면 거절한다.
     */
    private fun oddPath(rawUri: String?): Boolean {
        val u = rawUri ?: return true
        val lower = u.lowercase()
        val firstSegment = u.removePrefix("/").substringBefore('/')
        return ';' in u || '%' in firstSegment || "//" in u || "%2f" in lower || "%5c" in lower || "%2e" in lower || '\\' in u
    }

    private companion object {
        val LOCAL_HOSTS = setOf("localhost", "127.0.0.1", "[::1]")
    }
}
