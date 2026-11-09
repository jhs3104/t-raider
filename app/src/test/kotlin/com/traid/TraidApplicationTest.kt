package com.traid

import com.traid.support.DbTest
import com.traid.support.config.TraidProperties
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TraidApplicationTest : DbTest() {
    @Autowired
    lateinit var props: TraidProperties

    @Test
    fun contextLoadsWithAllKeysBlank() {
        assertFalse(props.yonhap.enabled)
        assertFalse(props.toss.enabled)
        assertFalse(props.dart.enabled)
        assertFalse(props.sec.enabled)
        assertFalse(props.fred.enabled)
        assertFalse(props.ollama.enabled)
        assertTrue(props.judgment.models.isNotEmpty())
        props.judgment.models.forEach { (name, m) ->
            assertEquals("", m.baseUrl, "$name baseUrl")
            assertEquals("", m.apiKey, "$name apiKey")
        }
    }
}
