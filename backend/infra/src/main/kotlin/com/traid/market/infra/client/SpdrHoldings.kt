package com.traid.market.infra.client

import com.traid.common.Symbol
import com.traid.market.command.application.ConstituentSnapshot
import com.traid.market.command.domain.entity.IndexConstituent
import java.io.ByteArrayInputStream
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.ZipInputStream
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants
import javax.xml.stream.XMLStreamReader

data class HoldingRow(
    val ticker: String,
    val name: String,
    val weight: Double,
)

data class HoldingsFile(
    val asOf: LocalDate?,
    val rows: List<HoldingRow>,
)

/**
 * State Street(SPDR) 일별 보유 종목 xlsx를 읽는다. 외부 라이브러리 없이 JDK의 zip과 StAX만 쓴다.
 * 형식(2026-11-10 확인): 1번 시트. 3행 B열 "As of 09-Nov-2026", 5행이 머리글(Name, Ticker, Identifier, SEDOL, Weight, Sector, ...),
 * 6행부터 종목. Weight는 퍼센트 숫자이고 Sector 열은 "-"라서 업종은 이 파일에서 알 수 없다.
 */
object SpdrHoldingsParser {
    private val DATE = DateTimeFormatter.ofPattern("dd-MMM-yyyy", Locale.ENGLISH)
    private const val NAME_COL = "A"
    private const val TICKER_COL = "B"
    private const val WEIGHT_COL = "E"
    private const val FIRST_ROW = 6
    private const val DATE_ROW = 3

    fun parse(xlsx: ByteArray): HoldingsFile {
        val entries = unzip(xlsx)
        val strings = entries["xl/sharedStrings.xml"]?.let(::sharedStrings).orEmpty()
        val sheet = entries["xl/worksheets/sheet1.xml"] ?: error("시트를 찾지 못했다")
        val cells = mutableMapOf<Int, MutableMap<String, String>>()
        val reader = reader(sheet)
        var ref: String? = null
        var type: String? = null
        while (reader.hasNext()) {
            when (reader.next()) {
                XMLStreamConstants.START_ELEMENT ->
                    when (reader.localName) {
                        "c" -> {
                            ref = reader.getAttributeValue(null, "r")
                            type = reader.getAttributeValue(null, "t")
                        }
                        "v" ->
                            if (ref != null) {
                                val raw = reader.elementText
                                val value = if (type == "s") strings.getOrNull(raw.toInt()) ?: "" else raw
                                val row = ref.dropWhile { it.isLetter() }.toInt()
                                cells.getOrPut(row) { mutableMapOf() }[ref.takeWhile { it.isLetter() }] = value
                            }
                    }
            }
        }
        val asOf =
            cells[DATE_ROW]
                ?.get("B")
                ?.removePrefix("As of")
                ?.trim()
                ?.let { runCatching { LocalDate.parse(it, DATE) }.getOrNull() }
        val rows =
            cells.entries
                .filter { it.key >= FIRST_ROW }
                .sortedBy { it.key }
                .mapNotNull { (_, c) ->
                    val ticker = c[TICKER_COL]?.trim().orEmpty()
                    val weight = c[WEIGHT_COL]?.toDoubleOrNull()
                    val name = c[NAME_COL]?.trim().orEmpty()
                    if (ticker.isEmpty() || ticker == "-" || weight == null || weight <= 0.0) null else HoldingRow(ticker, name, weight)
                }
        return HoldingsFile(asOf, rows)
    }

    private fun sharedStrings(xml: ByteArray): List<String> {
        val reader = reader(xml)
        val out = mutableListOf<String>()
        var current: StringBuilder? = null
        while (reader.hasNext()) {
            when (reader.next()) {
                XMLStreamConstants.START_ELEMENT ->
                    when (reader.localName) {
                        "si" -> current = StringBuilder()
                        "t" -> current?.append(reader.elementText)
                    }
                XMLStreamConstants.END_ELEMENT ->
                    if (reader.localName ==
                        "si"
                    ) {
                        current?.let { out += it.toString() }.also { current = null }
                    }
            }
        }
        return out
    }

    private fun reader(xml: ByteArray): XMLStreamReader {
        val factory = XMLInputFactory.newInstance()
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false)
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
        return factory.createXMLStreamReader(ByteArrayInputStream(xml))
    }

    private fun unzip(bytes: ByteArray): Map<String, ByteArray> {
        val out = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            generateSequence { zip.nextEntry }.forEach { if (!it.isDirectory) out[it.name] = zip.readBytes() }
        }
        return out
    }
}

/** 업종 영문명 -> 한글명. 리소스 `heatmap/sector-ko.csv`. 모르는 이름은 그대로 둔다. */
class SectorNames(
    private val map: Map<String, String>,
) {
    fun korean(english: String): String = map[english] ?: english

    companion object {
        fun load(): SectorNames =
            SectorNames(
                resource("heatmap/sector-ko.csv")
                    .lineSequence()
                    .drop(1)
                    .map { it.split(',', limit = 2) }
                    .filter { it.size == 2 }
                    .associate { it[0].trim() to it[1].trim() },
            )

        fun resource(path: String): String =
            checkNotNull(SectorNames::class.java.classLoader.getResourceAsStream(path)) { "리소스가 없다: $path" }
                .use { String(it.readBytes(), Charsets.UTF_8) }
    }
}

/**
 * S&P500 구성: SPY 파일이 종목과 비중을 주고, 업종은 SPDR 업종 ETF 11개(XLK 등)의 보유 종목 파일에서 구한다.
 * 업종 ETF 파일에 없는 종목은 "기타"로 두되 비중이 아주 작은 줄은 뺀다.
 */
class SpdrSp500Source(
    private val download: (String) -> ByteArray,
    private val sectors: SectorNames = SectorNames.load(),
    private val baseUrl: String = BASE_URL,
) {
    fun fetch(): ConstituentSnapshot {
        val spy = SpdrHoldingsParser.parse(download("$baseUrl/holdings-daily-us-en-spy.xlsx"))
        val sectorOf = mutableMapOf<String, String>()
        for ((etf, sector) in SECTOR_ETFS) {
            val file = SpdrHoldingsParser.parse(download("$baseUrl/holdings-daily-us-en-$etf.xlsx"))
            file.rows.forEach { sectorOf.putIfAbsent(it.ticker, sector) }
        }
        val items =
            spy.rows.mapNotNull { r ->
                val sector = sectorOf[r.ticker]
                if (sector == null && r.weight < MIN_UNKNOWN_WEIGHT) return@mapNotNull null
                val symbol = runCatching { Symbol(r.ticker) }.getOrNull() ?: return@mapNotNull null
                IndexConstituent(symbol, tidy(r.name), sectors.korean(sector ?: "Other"), r.weight)
            }
        return ConstituentSnapshot(items, "SPDR S&P 500 ETF(SPY) 보유 종목, State Street", spy.asOf)
    }

    private fun tidy(name: String) =
        name
            .lowercase()
            .split(' ')
            .filter {
                it.isNotEmpty()
            }.joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }

    companion object {
        const val BASE_URL = "https://www.ssga.com/library-content/products/fund-data/etfs/us"
        private const val MIN_UNKNOWN_WEIGHT = 0.01
        val SECTOR_ETFS =
            listOf(
                "xlk" to "Information Technology",
                "xlv" to "Health Care",
                "xlf" to "Financials",
                "xly" to "Consumer Discretionary",
                "xlp" to "Consumer Staples",
                "xle" to "Energy",
                "xli" to "Industrials",
                "xlb" to "Materials",
                "xlre" to "Real Estate",
                "xlu" to "Utilities",
                "xlc" to "Communication Services",
            )
    }
}
