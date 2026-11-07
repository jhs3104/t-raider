package com.traid.support.kis

import com.traid.news.infra.baseUrl
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class KisApprovalClientTest {
    private lateinit var server: MockWebServer

    @BeforeEach
    fun up() {
        server = MockWebServer().also { it.start() }
    }

    @AfterEach
    fun down() = server.shutdown()

    private fun client(): KisApprovalClient {
        val props = TraidProperties.Kis("my-app-key", "my-app-secret", restBaseUrl = server.baseUrl())
        return KisApprovalClient(props, HttpClients.restClient(props.restBaseUrl))
    }

    @Test
    fun approvalRequestUsesSecretkeyField() {
        server.enqueue(MockResponse().setBody("""{"approval_key":"approval-123"}""").addHeader("Content-Type", "application/json"))
        assertEquals("approval-123", client().approvalKey())
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/oauth2/Approval", req.path)
        val body = HttpClients.json.readTree(req.body.readUtf8())
        assertEquals("client_credentials", body.path("grant_type").asString())
        assertEquals("my-app-key", body.path("appkey").asString())
        assertEquals("my-app-secret", body.path("secretkey").asString())
        assertFalse(body.has("appsecret"))
    }

    @Test
    fun approvalErrorsHideSecret() {
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"echo":"my-app-key my-app-secret"}"""))
        val e = assertFailsWith<IllegalStateException> { client().approvalKey() }
        assertFalse(e.message!!.contains("my-app-secret"))
        assertFalse(e.message!!.contains("my-app-key"))
        assertFalse(e.cause != null)
        server.enqueue(MockResponse().setBody("""{"nothing":"here"}""").addHeader("Content-Type", "application/json"))
        val e2 = assertFailsWith<IllegalStateException> { client().approvalKey() }
        assertFalse(e2.message!!.contains("my-app-secret"))
    }
}
