package com.traid.support.web

import com.traid.support.toss.TossCredentialProvider
import com.traid.support.toss.TossCredentialService
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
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

    @Test
    fun nonLoopbackCallersGet403() {
        for (r in listOf("10.0.0.5", "192.168.0.7", "2001:db8::1")) {
            mvc.get("/api/settings/toss-credential") { with { it.apply { remoteAddr = r } } }.andExpect { status { isForbidden() } }
            mvc
                .put("/api/settings/toss-credential") {
                    contentType = MediaType.APPLICATION_JSON
                    content = body
                    with { it.apply { remoteAddr = r } }
                }.andExpect { status { isForbidden() } }
            mvc.delete("/api/settings/toss-credential") { with { it.apply { remoteAddr = r } } }.andExpect { status { isForbidden() } }
        }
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
