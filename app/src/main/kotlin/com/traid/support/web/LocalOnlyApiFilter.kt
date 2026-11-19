package com.traid.support.web

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import java.net.InetAddress
import java.net.URI

/**
 * /api 전체를 이 기계의 브라우저 요청으로만 좁힌다. 이 앱은 혼자 쓰는 로컬 앱이고, 비상 정지나 토스 키처럼
 * 쓰기 요청이 있어 원격 주소 검사만으로는 DNS 리바인딩이나 같은 기계의 프록시를 막지 못한다. 그래서 다섯 가지를 모두 본다.
 * 원격 주소가 루프백, Host가 localhost/127.0.0.1/[::1](포트는 무관), Origin이 있으면 같은 호스트 집합,
 * Sec-Fetch-Site가 cross-site가 아님, X-Forwarded-For/Forwarded 없음. 어느 하나라도 어기면 이유를 밝히지 않고 403이다.
 */
@Component
class LocalOnlyApiFilter : OncePerRequestFilter() {
    override fun shouldNotFilter(request: HttpServletRequest) = !request.requestURI.startsWith("/api/") && request.requestURI != "/api"

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        chain: FilterChain,
    ) {
        if (!isLocal(request)) {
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
        r.getHeader("Origin")?.let { if (originHost(it) !in LOCAL_HOSTS) return false }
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

    private fun originHost(origin: String): String? = runCatching { URI(origin).host?.lowercase() }.getOrNull()

    private companion object {
        val LOCAL_HOSTS = setOf("localhost", "127.0.0.1", "[::1]")
    }
}
