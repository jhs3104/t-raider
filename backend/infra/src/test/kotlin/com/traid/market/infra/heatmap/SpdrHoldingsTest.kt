package com.traid.market.infra.heatmap

import com.traid.market.infra.client.SpdrHoldingsParser
import com.traid.market.infra.client.SpdrSp500Source
import org.junit.jupiter.api.Test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpdrHoldingsTest {
    private val spy =
        spdrXlsx(
            "09-Nov-2026",
            listOf(
                Triple("APPLE INC", "AAPL", "7.857311"),
                Triple("NVIDIA CORP", "NVDA", "6.638015"),
                Triple("BROWN FORMAN CORP CLASS B", "BF.B", "0.00826"),
                Triple("US DOLLAR", "-", "0.5"),
                Triple("CONTRA HOLOGIC INCORPO", "2602335D", "3.0E-6"),
            ),
        )

    @Test
    fun parsesAsOfAndHoldingRows() {
        val file = SpdrHoldingsParser.parse(spy)

        assertEquals(LocalDate.of(2026, 11, 9), file.asOf)
        assertEquals(listOf("AAPL", "NVDA", "BF.B", "2602335D"), file.rows.map { it.ticker })
        assertEquals(7.857311, file.rows[0].weight)
        assertEquals("APPLE INC", file.rows[0].name)
        assertEquals(3.0e-6, file.rows.last().weight)
    }

    @Test
    fun sp500SourceTakesSectorsFromSectorEtfFilesAndDropsTinyUnknowns() {
        val sector =
            mapOf(
                "xlk" to listOf(Triple("APPLE INC", "AAPL", "16.3"), Triple("NVIDIA CORP", "NVDA", "13.8")),
                "xlp" to listOf(Triple("BROWN FORMAN CORP CLASS B", "BF.B", "1.0")),
            )
        val requested = mutableListOf<String>()
        val source =
            SpdrSp500Source(
                download = { url ->
                    requested += url
                    val code = url.substringAfterLast("us-en-").substringBefore(".xlsx")
                    if (code == "spy") spy else spdrXlsx("09-Nov-2026", sector[code].orEmpty())
                },
            )
        val snapshot = source.fetch()

        assertEquals(12, requested.size)
        assertTrue(requested.all { it.startsWith("https://www.ssga.com/library-content/products/fund-data/etfs/us/holdings-daily-us-en-") })
        assertEquals(LocalDate.of(2026, 11, 9), snapshot.asOf)
        assertEquals(listOf("AAPL", "NVDA", "BF.B"), snapshot.items.map { it.symbol.value })
        assertEquals(listOf("정보기술", "정보기술", "필수소비재"), snapshot.items.map { it.sector })
        assertEquals("Apple Inc", snapshot.items[0].name)
    }
}
