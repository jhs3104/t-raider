package com.traid.support.web.config

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import java.net.InetAddress

/**
 * 이 기계의 브라우저 요청만 받는다. 원격 주소 검사만으로는 DNS 리바인딩과 같은 기계의 프록시를 막지 못해서
 * 루프백 주소, Host, Origin, Sec-Fetch-Site, X-Forwarded-For/Forwarded를 모두 본다. 하나라도 어기면 이유 없이 403이다.
 */
@Component
class LocalOnlyApiFilter(
    @Value("\${traid.web.allowed-origins:}") configuredOrigins: List<String>,
    @Value("\${server.port:8080}") port: Int,
) : OncePerRequestFilter() {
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

    private fun hostOf(r: HttpServletRequest): String? {
        val h = r.getHeader("Host")?.trim()?.lowercase()
        if (h == null) return r.serverName?.lowercase()?.let { if (it.contains(':') && !it.startsWith("[")) "[$it]" else it }
        return if (h.startsWith("[")) h.substringBefore(']', "") + "]" else h.substringBefore(':')
    }

    /** /api 검사를 피하려고 경로를 다르게 적은 요청(세미콜론, 퍼센트 인코딩, 겹친 슬래시 등)을 거절한다. */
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
