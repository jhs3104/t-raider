package com.traid.market.infra.client

import com.traid.common.Symbol
import com.traid.market.command.application.ConstituentSnapshot
import com.traid.market.command.domain.entity.IndexConstituent
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/**
 * 한투 `frgn_code.mst.zip` 형식(2026-11-23 확인, docs/reference/external-apis.md): cp949, 한 줄 104바이트.
 * 0: 종류(`Q` = 미국 주식), 1~10: 종목 코드(클래스는 소문자 접미어, `BRKb` = BRK.B),
 * 끝 14바이트: 업종 4, 다우30 1, 나스닥100 1, S&P500 1, 거래소 4, 국가 3.
 * 편입 표시는 `Q` 줄에서만 읽는다. 일부 `Q` 줄(대부분 AMEX)은 편입 칸이 비어 있고, 빈칸은 편입 아님으로 본다.
 * fail closed: 줄 길이, 편입 표시, 나스닥100 종목 수가 어긋나면 예외를 던진다. 갱신 쪽은 마지막 정상 데이터를 둔다.
 */
object KisOverseasIndexMaster {
    const val SOURCE = "KIS frgn_code.mst"
    const val ROW_BYTES = 104
    const val MIN_COUNT = 95
    const val MAX_COUNT = 110
    private const val REAR = 14
    private const val SYMBOL_FROM = 1
    private const val SYMBOL_TO = 11 // 2026-11-23 실제 파일에서 11번 바이트는 영문명의 첫 글자였다
    private const val NAME_FROM = 11
    private const val US_STOCK = 'Q'.code
    private val CLASS_SUFFIX = Regex("^([A-Z0-9]+)([a-z]+)$")
    private const val SECTOR_PLACEHOLDER = "-"

    fun parseNasdaq100(zipBytes: ByteArray): ConstituentSnapshot {
        val raw =
            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
                generateSequence { zip.nextEntry }.firstOrNull { !it.isDirectory }?.let { zip.readBytes() }
            } ?: error("해외 지수 마스터 zip이 비어 있다")
        val items = rows(raw).mapNotNull(::parseRow).distinctBy { it.symbol }
        if (items.size !in MIN_COUNT..MAX_COUNT) {
            error("나스닥100 종목 수가 정상 범위(${MIN_COUNT}~$MAX_COUNT)를 벗어났다: ${items.size}")
        }
        return ConstituentSnapshot(items, SOURCE, null)
    }

    private fun rows(bytes: ByteArray): List<ByteArray> {
        val lines = mutableListOf<ByteArray>()
        if (bytes.none { it == '\n'.code.toByte() }) {
            if (bytes.isEmpty() || bytes.size % ROW_BYTES != 0) error("해외 지수 마스터의 길이가 ${ROW_BYTES}바이트 단위가 아니다")
            for (i in bytes.indices step ROW_BYTES) lines += bytes.copyOfRange(i, i + ROW_BYTES)
        } else {
            var start = 0
            for (i in bytes.indices) {
                if (bytes[i] == '\n'.code.toByte()) {
                    lines += bytes.copyOfRange(start, if (i > start && bytes[i - 1] == '\r'.code.toByte()) i - 1 else i)
                    start = i + 1
                }
            }
            if (start < bytes.size) lines += bytes.copyOfRange(start, bytes.size)
        }
        val rows = lines.filter { it.isNotEmpty() }
        if (rows.isEmpty()) error("해외 지수 마스터가 비어 있다")
        rows.firstOrNull { it.size != ROW_BYTES }?.let { error("해외 지수 마스터 줄 길이가 ${ROW_BYTES}바이트가 아니다: ${it.size}") }
        return rows
    }

    private fun parseRow(row: ByteArray): IndexConstituent? {
        val flagAt = ROW_BYTES - REAR + 5
        val dow = row[flagAt - 1].toInt().toChar()
        val nasdaq = row[flagAt].toInt().toChar()
        val sp = row[flagAt + 1].toInt().toChar()
        if (row[0].toInt() != US_STOCK) return null
        val flags = "$dow$nasdaq$sp"
        if (flags == "   ") return null
        if (flags.any { it !in "01" }) error("해외 지수 마스터의 미국 주식 편입 표시가 0/1이 아니다: '$flags'")
        if (nasdaq != '1') return null
        val code = String(row, SYMBOL_FROM, SYMBOL_TO - SYMBOL_FROM, Charsets.US_ASCII).trim()
        val symbol = symbolOf(code) ?: return null
        val name =
            String(row, NAME_FROM, ROW_BYTES - REAR - NAME_FROM, charset("MS949"))
                .replace(Regex("\\s+"), " ")
                .trim()
                .ifEmpty { symbol.value }
        return IndexConstituent(symbol, name, SECTOR_PLACEHOLDER, null)
    }

    fun symbolOf(code: String): Symbol? {
        val m = CLASS_SUFFIX.matchEntire(code)
        val form = if (m != null) "${m.groupValues[1]}.${m.groupValues[2].uppercase()}" else code.uppercase()
        return runCatching { Symbol(form) }.getOrNull()
    }
}
