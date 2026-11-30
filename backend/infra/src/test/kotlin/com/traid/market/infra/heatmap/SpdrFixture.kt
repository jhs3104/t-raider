package com.traid.market.infra.heatmap

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * SPDR 보유 종목 xlsx와 같은 구조(공유 문자열 + 1번 시트, 3행 날짜, 5행 머리글, 6행부터 종목)로 만든 작은 파일.
 * 실제 파일(2026-11-10 내려받음)의 셀 모양을 그대로 따른다. 종목 줄은 (이름, 티커, 비중).
 */
fun spdrXlsx(
    asOf: String,
    rows: List<Triple<String, String, String>>,
): ByteArray {
    val strings = mutableListOf<String>()

    fun s(text: String): Int = strings.indexOf(text).takeIf { it >= 0 } ?: strings.size.also { strings += text }

    fun esc(t: String) = t.replace("&", "&amp;").replace("<", "&lt;")

    val sheet =
        StringBuilder(
            """<?xml version="1.0" encoding="UTF-8"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""",
        )
    sheet.append("""<row r="1"><c r="A1" t="s"><v>${s("Fund Name:")}</v></c><c r="B1" t="s"><v>${s("Test ETF")}</v></c></row>""")
    sheet.append("""<row r="3"><c r="A3" t="s"><v>${s("Holdings:")}</v></c><c r="B3" t="s"><v>${s("As of $asOf")}</v></c></row>""")
    sheet.append("""<row r="5">""")
    listOf("Name", "Ticker", "Identifier", "SEDOL", "Weight", "Sector", "Shares Held", "Local Currency").forEachIndexed { i, h ->
        sheet.append("""<c r="${'A' + i}5" t="s"><v>${s(h)}</v></c>""")
    }
    sheet.append("</row>")
    rows.forEachIndexed { i, (name, ticker, weight) ->
        val r = 6 + i
        sheet.append(
            """<row r="$r"><c r="A$r" t="s"><v>${s(name)}</v></c><c r="B$r" t="s"><v>${s(ticker)}</v></c>""" +
                """<c r="C$r" t="s"><v>${s("037833100")}</v></c><c r="E$r" t="n"><v>$weight</v></c>""" +
                """<c r="F$r" t="s"><v>${s("-")}</v></c><c r="G$r" t="n"><v>1.78391502E8</v></c></row>""",
        )
    }
    sheet.append("</sheetData></worksheet>")
    val sst =
        strings.joinToString(
            "",
            """<?xml version="1.0" encoding="UTF-8"?><sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""",
            "</sst>",
        ) {
            "<si><t>${esc(it)}</t></si>"
        }
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        zip.putNextEntry(ZipEntry("xl/sharedStrings.xml"))
        zip.write(sst.toByteArray())
        zip.closeEntry()
        zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
        zip.write(sheet.toString().toByteArray())
        zip.closeEntry()
    }
    return out.toByteArray()
}
