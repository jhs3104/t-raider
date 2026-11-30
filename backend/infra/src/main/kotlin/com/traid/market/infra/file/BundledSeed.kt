package com.traid.market.infra.file

import com.traid.common.Symbol
import com.traid.market.command.application.ConstituentSnapshot
import com.traid.market.command.application.IndexConstituentSeed
import com.traid.market.command.domain.entity.IndexConstituent
import com.traid.market.command.domain.vo.HeatmapIndex
import com.traid.market.infra.client.SectorNames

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

        val SEED_SOURCE = mapOf(HeatmapIndex.SP500 to "SPY 보유 종목(State Street) 2026-11-09 기준 스냅샷, 갱신 전")
    }
}
