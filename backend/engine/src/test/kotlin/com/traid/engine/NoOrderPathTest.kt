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
            "backend/engine/src/main",
            "backend/infra/src/main/kotlin/com/traid/trading",
            "backend/application/src/main/kotlin/com/traid/trading",
            "backend/domain/src/main/kotlin/com/traid/trading",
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
    }

    /** support.toss 안의 HTTP 호출 형태를 직접 훑는다. 허용 목록 밖의 메서드가 생기면 실패한다. */
    @Test
    fun theTossClientPackageUsesOnlyGetAndTheTokenIssuingPost() {
        val tossDir = root.resolve("backend/infra/src/main/kotlin/com/traid/support/toss")
        val files = Files.list(tossDir).use { s -> s.filter { it.toString().endsWith(".kt") }.toList() }
        val builders = Regex("""\bhttp\s*\.(get|post|put|delete|patch|head|options|method)\(""")
        val found =
            files
                .flatMap { f ->
                    builders.findAll(Files.readString(f)).map { f.fileName.toString() to it.groupValues[1] }.toList()
                }.toSet()
        assertEquals(setOf("TossClient.kt" to "get", "TossTokenCache.kt" to "post"), found)
    }

    /** TossClient의 공개 메서드는 읽기 전용이다. */
    @Test
    fun theTossClientPublicSurfaceIsReadOnly() {
        val allowed =
            setOf(
                "prices",
                "candles",
                "stocks",
                "indicatorPrices",
                "indicatorCandles",
                "accounts",
                "holdings",
                "exchangeRate",
                "usCalendar",
                "krCalendar",
                "getEnabled",
            )
        val publicMethods =
            com.traid.support.toss.TossClient::class.java.declaredMethods
                .filter {
                    java.lang.reflect.Modifier
                        .isPublic(it.modifiers) &&
                        !it.isSynthetic
                }.map { it.name.substringBefore('-') } // 값 클래스 인자가 있는 메서드는 이름 뒤에 표시가 붙는다
                // internal 메서드는 이름에 모듈 표시가 붙는다(get$infra). 공개 읽기 메서드 이름 앞부분으로 본다.
                .filter { name -> allowed.none { name == it || name.startsWith("$it\$") } && !name.startsWith("get\$") }
        assertEquals(emptyList(), publicMethods, "unexpected public TossClient methods")
    }

    /** trading과 engine 코드에서 TossClient 타입 변수(이름이 무엇이든)에 호출하는 메서드는 읽기 메서드뿐이다. */
    @Test
    fun anyReceiverTypedAsTossClientIsOnlyUsedForReadCalls() {
        val reads =
            setOf(
                "prices",
                "candles",
                "stocks",
                "indicatorPrices",
                "indicatorCandles",
                "accounts",
                "holdings",
                "exchangeRate",
                "usCalendar",
                "krCalendar",
                "enabled",
            )
        val tossTypes = Regex("""(\w+)\s*:\s*TossClient\??""")
        val violations = mutableListOf<String>()
        for (f in sources()) {
            val text = Files.readString(f)
            val receivers = tossTypes.findAll(text).map { it.groupValues[1] }.toMutableSet()
            // 이름을 바꿔 받는 경우(람다 인자, takeIf 결과, ifAvailable 결과)도 TossClient를 쓰는 파일에서는 모두 본다.
            if ("TossClient" in text) receivers += listOf("toss", "client", "c", "it")
            for (r in receivers) {
                Regex("""\b$r\??(?:!!)?\.(\w+)\(""").findAll(text).forEach { m ->
                    val name = m.groupValues[1]
                    if (name !in reads &&
                        name !in
                        setOf(
                            "let",
                            "takeIf",
                            "also",
                            "run",
                            "ifAvailable",
                            "map",
                            "filter",
                            "forEach",
                            "toList",
                            "value",
                            "symbol",
                            "price",
                            "at",
                            "copy",
                            "get",
                            "getOrNull",
                        )
                    ) {
                        violations += "${f.fileName}: $r.$name("
                    }
                }
            }
        }
        assertEquals(emptyList(), violations.distinct())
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
