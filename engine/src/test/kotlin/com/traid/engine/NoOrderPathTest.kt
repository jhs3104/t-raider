package com.traid.engine

import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.streams.toList
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 엔진과 trading 코드에 토스 주문 경로 문자열이 없고, GET과 토큰 발급 말고는 HTTP를 쓰지 않는다는 것을 소스에서 확인한다.
 * 금지 경로 문자열은 `support/toss/TossOrderPathGuard.kt` 한 곳에만 있어야 한다. 이 테스트도 문자열을 이어 붙여서 쓴다.
 */
class NoOrderPathTest {
    private val root: Path =
        generateSequence(Path.of("").toAbsolutePath()) {
            it.parent
        }.first { Files.exists(it.resolve("settings.gradle.kts")) }

    private val tradingDirs =
        listOf(
            "engine/src/main",
            "infra/src/main/kotlin/com/traid/trading",
            "application/src/main/kotlin/com/traid/trading",
            "domain/src/main/kotlin/com/traid/trading",
        )

    private fun sources(): List<Path> =
        tradingDirs.flatMap { d ->
            val dir = root.resolve(d)
            check(Files.isDirectory(dir)) { "missing $dir" }
            Files.walk(dir).use { s -> s.filter { Files.isRegularFile(it) && it.toString().endsWith(".kt") }.toList() }
        }

    @Test
    fun noOrderPathStringAppearsInEngineOrTradingSources() {
        val forbidden = listOf("/api/v1/" + "orders", "/api/v1/" + "conditional-orders", "conditional" + "-orders")
        val hits = sources().filter { f -> Files.readString(f).let { text -> forbidden.any { it in text } } }
        assertEquals(emptyList(), hits.map { root.relativize(it).toString() })
        assertTrue(sources().size > 20, "the scan must actually find the sources")
    }

    @Test
    fun noHttpClientCallsOtherThanGetAreUsedByEngineOrTradingCode() {
        val clientCalls = listOf(".po" + "st(", ".pu" + "t(", ".dele" + "te(", ".pat" + "ch(")
        val httpTypes = listOf("RestClient", "HttpClient", "WebClient", "HttpURLConnection", "RestTemplate", "okhttp")
        val methodConstants = listOf("HttpMethod." + "POST", "HttpMethod." + "PUT", "HttpMethod." + "DELETE", "HttpMethod." + "PATCH")
        val hits =
            sources().filter { f ->
                val text = Files.readString(f)
                methodConstants.any { it in text } || (httpTypes.any { it in text } && clientCalls.any { it in text })
            }
        assertEquals(emptyList(), hits.map { root.relativize(it).toString() })
        // 토스를 부르는 trading 코드는 TossClient의 읽기 메서드만 쓴다.
        val tossCalls =
            sources()
                .flatMap { f ->
                    Regex("""toss\??\.(\w+)\(""").findAll(Files.readString(f)).map { it.groupValues[1] }.toList()
                }.toSet()
        assertTrue(
            tossCalls.all {
                it in setOf("prices", "candles", "exchangeRate", "krCalendar", "usCalendar", "enabled")
            },
            "unexpected toss calls: $tossCalls",
        )
    }

    @Test
    fun theOnlyBrokerImplementationInTheTradingSourcesIsThePaperBroker() {
        val implementers =
            sources().filter { f ->
                Files.readString(f).lines().any {
                    Regex("""\)\s*:\s*Broker\s*\{|:\s*Broker\s*by\s""").containsMatchIn(it) ||
                        Regex("""^\s*(private |internal )?class \w+.*:\s*Broker\b""").containsMatchIn(it)
                }
            }
        assertEquals(listOf("PaperBroker.kt"), implementers.map { it.fileName.toString() })
    }
}
