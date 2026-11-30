package com.traid.account.infra.file

import com.traid.account.command.domain.repository.IndexMembers
import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.Symbol
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/** 클래스패스의 index-members 폴더 CSV를 읽는다. 주석(#)과 빈 줄, 헤더는 건너뛰고 잘못된 줄은 경고만 남기고 버린다. */
@Component
class IndexMembersFileLoader : IndexMembers {
    private val log = LoggerFactory.getLogger(javaClass)

    private val loaded: List<Instrument> by lazy {
        load("index-members/kospi200.csv", Market.KR) + load("index-members/nasdaq100.csv", Market.US)
    }

    override fun members(): List<Instrument> = loaded

    private fun load(
        path: String,
        market: Market,
    ): List<Instrument> {
        val stream = javaClass.classLoader.getResourceAsStream(path)
        if (stream == null) {
            log.warn("지수 구성 종목 파일이 없다: {}", path)
            return emptyList()
        }
        return stream.bufferedReader(Charsets.UTF_8).use { parse(it.readLines(), market, path) }
    }

    fun parse(
        lines: List<String>,
        market: Market,
        source: String = "",
    ): List<Instrument> =
        lines.withIndex().mapNotNull { (i, raw) ->
            val line = raw.trim().removePrefix("")
            when {
                line.isEmpty() || line.startsWith("#") -> null
                line.equals(HEADER, ignoreCase = true) -> null
                else ->
                    toInstrument(line, market) ?: run {
                        log.warn("지수 구성 종목 {} {}번째 줄을 건너뛴다", source, i + 1)
                        null
                    }
            }
        }

    private fun toInstrument(
        line: String,
        market: Market,
    ): Instrument? {
        val parts = line.split(',', limit = 2)
        if (parts.size != 2) return null
        val name = parts[1].trim()
        if (name.isEmpty()) return null
        val symbol = runCatching { Symbol(parts[0].trim()) }.getOrNull() ?: return null
        return Instrument(symbol, market, name)
    }

    private companion object {
        const val HEADER = "symbol,name"
    }
}
