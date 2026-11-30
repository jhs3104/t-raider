package com.traid.support.web.controller

import com.traid.support.toss.TossCredentialProvider
import com.traid.support.toss.TossCredentialService
import com.traid.support.web.ApiTestBeans
import com.traid.support.web.config.LocalOnlyApiFilter
import io.mockk.every
import io.mockk.mockk
import jakarta.servlet.DispatcherType
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

@WebMvcTest(controllers = [TossCredentialController::class])
@Import(ApiTestBeans::class, TossCredentialControllerTest.Beans::class)
class TossCredentialControllerTest {
    @TestConfiguration
    class Beans {
        @Bean fun tossCredentialService(): TossCredentialService = mockk()
    }

    @Autowired lateinit var mvc: MockMvc

    @Autowired lateinit var service: TossCredentialService

    @Autowired lateinit var provider: TossCredentialProvider

    private val body = """{"clientId":"id-777","clientSecret":"super-secret"}"""

    private fun api(
        host: String = "localhost",
        remote: String = "127.0.0.1",
        headers: Map<String, String> = emptyMap(),
    ) = mvc.get("/api/settings/toss-credential") {
        with {
            it.apply {
                remoteAddr = remote
                addHeader("Host", host)
                headers.forEach { (k, v) -> addHeader(k, v) }
            }
        }
    }

    @Test
    fun normalLocalRequestsPassIncludingTheViteDevProxy() {
        api().andExpect { status { isOk() } }
        api(host = "localhost:5173", headers = mapOf("Origin" to "http://localhost:5173")).andExpect { status { isOk() } }
        api(host = "127.0.0.1:8080", remote = "0:0:0:0:0:0:0:1").andExpect { status { isOk() } }
        api(host = "[::1]:8080", headers = mapOf("Sec-Fetch-Site" to "same-origin")).andExpect { status { isOk() } }
    }

    @Test
    fun nonLoopbackCallersGet403() {
        for (r in listOf("10.0.0.5", "192.168.0.7", "2001:db8::1")) api(remote = r).andExpect { status { isForbidden() } }
    }

    @Test
    fun rebindingHostGets403() {
        api(host = "evil.example").andExpect { status { isForbidden() } }
        api(host = "evil.example:8080").andExpect { status { isForbidden() } }
        api(host = "localhost.evil.example").andExpect { status { isForbidden() } }
    }

    @Test
    fun foreignOriginAndCrossSiteGet403() {
        api(headers = mapOf("Origin" to "https://evil.example")).andExpect { status { isForbidden() } }
        api(headers = mapOf("Origin" to "null")).andExpect { status { isForbidden() } }
        api(headers = mapOf("Sec-Fetch-Site" to "cross-site")).andExpect { status { isForbidden() } }
    }

    private fun raw(path: String) =
        mvc.get(java.net.URI.create(path)) {
            with {
                it.apply {
                    remoteAddr = "127.0.0.1" // 주소와 Host는 정상. 경로 모양만으로 거절돼야 한다
                    addHeader("Host", "localhost")
                }
            }
        }

    @Test
    fun pathFormTricksDoNotSkipTheFilter() {
        for (p in listOf(
            "/api;x/settings/toss-credential",
            "/%61pi/settings/toss-credential",
            "/api/settings;a=b/toss-credential",
            "/api/settings%2ftoss-credential",
            "/api//settings/toss-credential",
            "/api/%2e%2e/api/settings/toss-credential",
            "/api/settings%5ctoss-credential",
            "/api/settings%5Ctoss-credential",
        )) {
            raw(p).andExpect { status { isForbidden() } }
        }
    }

    @Test
    fun rawBackslashInThePathGets403FromLoopback() {
        mvc
            .get("/api/settings/toss-credential") {
                with {
                    it.apply {
                        requestURI = "/api/settings\\toss-credential"
                        remoteAddr = "127.0.0.1"
                        addHeader("Host", "localhost")
                    }
                }
            }.andExpect { status { isForbidden() } }
    }

    @Test
    fun filterAlsoCoversNonApiPathsAndLetsLocalAssetsThrough() {
        api(remote = "10.0.0.5").andExpect { status { isForbidden() } }
        mvc.get("/assets/index-abc123.js") { with { it.apply { remoteAddr = "10.0.0.5" } } }.andExpect { status { isForbidden() } }
        mvc.get("/actuator/health") { with { it.apply { remoteAddr = "10.0.0.5" } } }.andExpect { status { isForbidden() } }
        mvc.get("/assets/index-abc123.js").andExpect { status { isNotFound() } } // 로컬이면 필터를 지나 404(파일이 없을 뿐)
    }

    @Test
    fun originMustMatchAnAllowedOriginExactlyIncludingPort() {
        api(headers = mapOf("Origin" to "http://localhost:8080")).andExpect { status { isOk() } }
        api(headers = mapOf("Origin" to "http://127.0.0.1:5173")).andExpect { status { isOk() } }
        api(headers = mapOf("Origin" to "http://localhost:9999")).andExpect { status { isForbidden() } }
        api(headers = mapOf("Origin" to "https://localhost:5173")).andExpect { status { isForbidden() } }
    }

    @Test
    fun errorDispatchesAreFilteredToo() {
        val filter = LocalOnlyApiFilter(emptyList(), 8080)
        assertFalse(filter.shouldNotFilterErrorDispatch())
        val req =
            org.springframework.mock.web
                .MockHttpServletRequest("GET", "/error")
        req.dispatcherType = DispatcherType.ERROR
        req.setAttribute("jakarta.servlet.error.request_uri", "/api/settings/toss-credential")
        req.setAttribute("jakarta.servlet.error.status_code", 500)
        req.remoteAddr = "10.0.0.5"
        req.addHeader("Host", "localhost")
        val res =
            org.springframework.mock.web
                .MockHttpServletResponse()
        filter.doFilter(
            req,
            res,
            org.springframework.mock.web
                .MockFilterChain(),
        )
        assertEquals(403, res.status)
    }

    @Test
    fun forwardedHeadersGet403() {
        api(headers = mapOf("X-Forwarded-For" to "203.0.113.9")).andExpect { status { isForbidden() } }
        api(headers = mapOf("Forwarded" to "for=203.0.113.9")).andExpect { status { isForbidden() } }
    }

    @Test
    fun rejectionIsGenericAndWritesAreCoveredToo() {
        val res =
            mvc
                .put("/api/settings/toss-credential") {
                    contentType = MediaType.APPLICATION_JSON
                    content = body
                    with { it.apply { addHeader("Host", "evil.example") } }
                }.andExpect { status { isForbidden() } }
                .andReturn()
                .response.contentAsString
        assertFalse(res.contains("super-secret"))
        assertFalse(res.contains("Host"))
    }

    @Test
    fun badPairReturnsGeneric400WithoutSaving() {
        every { service.replace(any(), any()) } throws IllegalStateException("토스 토큰 발급 실패: super-secret")
        val res =
            mvc
                .put("/api/settings/toss-credential") {
                    contentType = MediaType.APPLICATION_JSON
                    content = body
                }.andExpect { status { isBadRequest() } }
                .andReturn()
                .response.contentAsString
        assertFalse(res.contains("super-secret"))
        assertFalse(res.contains("id-777"))
        assertNull(provider.current())
    }

    @Test
    fun goodPairReturnsStateWithoutTheSecret() {
        every { service.replace(any(), any()) } answers { provider.save(firstArg(), secondArg()) }
        val res =
            mvc
                .put("/api/settings/toss-credential") {
                    contentType = MediaType.APPLICATION_JSON
                    content = body
                }.andExpect {
                    status { isOk() }
                    jsonPath("$.configured") { value(true) }
                    jsonPath("$.source") { value("DB") }
                    jsonPath("$.clientIdHint") { value("-777") }
                }.andReturn()
                .response.contentAsString
        assertFalse(res.contains("super-secret"))
        mvc.delete("/api/settings/toss-credential").andExpect { jsonPath("$.configured") { value(false) } }
    }
}
