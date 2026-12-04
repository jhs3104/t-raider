package com.traid.engine

import com.traid.trading.infra.file.TradingRulesLoader
import java.nio.file.Files
import java.nio.file.Path

/** 출고 규칙 파일에서 지정한 최상위 절의 `enabled: false`만 true로 바꾼 사본. 출고 파일이 끈 경로(ADR-0035)의 동작을 시험할 때 쓴다. */
object TestRulesFiles {
    fun shippedWithEnabled(vararg sections: String): Path {
        val text =
            TradingRulesLoader::class.java.classLoader
                .getResourceAsStream(TradingRulesLoader.DEFAULT_RESOURCE)!!
                .use { String(it.readAllBytes(), Charsets.UTF_8) }
        var section = ""
        val turnedOn = mutableSetOf<String>()
        val lines =
            text.lines().map { line ->
                Regex("^([A-Za-z]+):").find(line)?.let { section = it.groupValues[1] }
                if (section in sections && line.startsWith("  enabled: false")) {
                    turnedOn += section
                    "  enabled: true"
                } else {
                    line
                }
            }
        check(turnedOn == sections.toSet()) { "sections not turned on: ${sections.toSet() - turnedOn}" }
        return Files.createTempFile("trading-rules-", ".yml").also {
            it.toFile().deleteOnExit()
            Files.writeString(it, lines.joinToString("\n"))
        }
    }
}
