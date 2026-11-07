package com.traid.support.config

import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TraidPropertiesTest {
    @Test
    fun toStringHidesSecrets() {
        val secrets =
            listOf(
                "toss-id-1",
                "toss-secret-1",
                "naver-id-1",
                "naver-secret-1",
                "dart-key-1",
                "fred-key-1",
                "kis-key-1",
                "kis-secret-1",
                "jev-key-1",
            )
        val props =
            TraidProperties(
                toss = TraidProperties.Toss("toss-id-1", "toss-secret-1"),
                naver = TraidProperties.Naver("naver-id-1", "naver-secret-1"),
                dart = TraidProperties.Dart("dart-key-1"),
                fred = TraidProperties.Fred("fred-key-1"),
                kis = TraidProperties.Kis("kis-key-1", "kis-secret-1"),
                judgment =
                    TraidProperties.Judgment(
                        models =
                            mapOf(
                                "jev" to TraidProperties.ModelProps(baseUrl = "http://jev", apiKey = "jev-key-1"),
                            ),
                    ),
            )
        val text = props.toString()
        secrets.forEach { assertFalse(text.contains(it), it) }
        assertTrue(text.contains("***"))
        assertTrue(text.contains("http://jev"))
        assertTrue(TraidProperties().toString().contains("appKey=,"))
    }
}
