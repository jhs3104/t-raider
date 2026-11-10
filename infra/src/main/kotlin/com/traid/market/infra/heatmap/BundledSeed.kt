package com.traid.market.infra.heatmap

import com.traid.common.Symbol
import com.traid.market.command.application.ConstituentSnapshot
import com.traid.market.command.application.IndexConstituentSeed
import com.traid.market.command.domain.HeatmapIndex
import com.traid.market.command.domain.IndexConstituent

/**
 * `heatmap/<slug>.csv`(symbol,name,sector,weight)에서 읽는 번들 시드. 이름에 쉼표가 있으면 큰따옴표로 감싼다.
 * sector가 영문 GICS 이름이면 한글로 바꾸고, 이미 한글이면 그대로 둔다.
 */
class BundledSeed(
    private val sectors: SectorNames = SectorNames.load(),
    private val read: (String) -> String? = { path ->
        BundledSeed::class.java.classLoader
            .getResourceAsStream(path)
            ?.use { String(it.readBytes(), Charsets.UTF_8) }
    },
) : IndexConstituentSeed {
    override fun load(index: HeatmapIndex): ConstituentSnapshot? {
        val text = read("heatmap/${index.slug}.csv") ?: return null
        val items =
            text
                .lineSequence()
                .drop(1)
                .filter { it.isNotBlank() }
                .mapNotNull { parseLine(it) }
                .toList()
        return ConstituentSnapshot(items, SEED_SOURCE[index] ?: "번들 시드", null)
    }

    private fun parseLine(line: String): IndexConstituent? {
        val cols = splitCsv(line)
        if (cols.size < COLUMNS) return null
        val symbol = runCatching { Symbol(cols[0].trim()) }.getOrNull() ?: return null
        val weight = cols[3].trim().toDoubleOrNull()?.takeIf { it > 0.0 } ?: return null
        return IndexConstituent(symbol, cols[1].trim(), sectors.korean(cols[2].trim()), weight)
    }

    private fun splitCsv(line: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var quoted = false
        for (ch in line) {
            when {
                ch == '"' -> quoted = !quoted
                ch == ',' && !quoted -> {
                    out += cur.toString()
                    cur.clear()
                }
                else -> cur.append(ch)
            }
        }
        out += cur.toString()
        return out
    }

    companion object {
        private const val COLUMNS = 4
        val SEED_SOURCE =
            mapOf(
                HeatmapIndex.SP500 to "번들 시드: SPY 보유 종목(State Street) 2026-11-09 기준 스냅샷",
                HeatmapIndex.NASDAQ100 to "번들 시드(근사): 나스닥100 일부 종목, S&P500 비중으로 환산",
                HeatmapIndex.KOSPI200 to "번들 시드(근사): 코스피200 시가총액 상위 일부, 비중은 대략값",
            )
    }
}
