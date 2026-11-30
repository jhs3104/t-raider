package com.traid.support.web.config

import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext
import org.springframework.web.servlet.config.annotation.EnableWebMvc

/** Spring Boot 컨텍스트 없이 정적 파일 처리와 LocalOnlyApiFilter만 본다. 화면은 src/test/resources/static/index.html. */
@SpringJUnitWebConfig(SpaWebConfigTest.Cfg::class)
class SpaWebConfigTest {
    @EnableWebMvc
    @Import(SpaWebConfig::class)
    class Cfg

    @Autowired lateinit var ctx: WebApplicationContext

    lateinit var mvc: MockMvc

    @BeforeEach
    fun setUp() {
        mvc =
            MockMvcBuilders
                .webAppContextSetup(
                    ctx,
                ).addFilters<org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder>(LocalOnlyApiFilter(emptyList(), 8080))
                .build()
    }

    @Test
    fun rootForwardsToIndexAndIndexIsServed() {
        // MockMvc는 forward를 따라가지 않으므로 두 번에 나눠 본다.
        mvc.get("/") { header("Host", "localhost:8080") }.andExpect { forwardedUrl("/index.html") }
        mvc.get("/index.html") { header("Host", "localhost:8080") }.andExpect {
            status { isOk() }
            content { string(containsString("t-raider test index")) }
        }
    }

    @Test
    fun spaRouteFallsBackToIndex() {
        mvc.get("/news/123") { header("Host", "localhost:8080") }.andExpect {
            status { isOk() }
            content { string(containsString("t-raider test index")) }
        }
    }

    @Test
    fun missingFileAndUnknownApiAre404() {
        mvc.get("/assets/missing.js") { header("Host", "localhost:8080") }.andExpect { status { isNotFound() } }
        mvc.get("/api/nope") { header("Host", "localhost:8080") }.andExpect { status { isNotFound() } }
    }

    @Test
    fun foreignHostIsRejectedEvenForStaticFiles() {
        mvc.get("/") { header("Host", "evil.example") }.andExpect { status { isForbidden() } }
    }
}
