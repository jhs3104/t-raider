package com.traid.market.infra.client

import com.traid.common.Symbol
import com.traid.market.command.application.ConstituentSnapshot
import com.traid.market.command.domain.entity.IndexConstituent
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/**
 * 한투 해외 지수 구성 마스터(`frgn_code.mst.zip`)에서 나스닥100 편입 종목을 뽑는다 (2026-11-23 확인, docs/reference/external-apis.md).
 * 키 없이 받는 공개 파일이고 매일 갱신된다. zip에는 `frgn_code.mst` 하나가 있고, cp949 텍스트에 한 줄이 고정 104바이트다.
 * - 0번 바이트: 종류 코드(`Q` = 미국 주식).
 * - 1~10번 바이트(10바이트): 종목 코드, 공백으로 채움. 클래스 구분은 소문자 접미어다(`BRKb` = BRK.B).
 * - 11번 바이트부터 끝 14바이트 앞까지: 영문명과 한글명.
 * - 끝 14바이트: 종목업종코드 4, 다우30 편입 1, 나스닥100 편입 1, S&P500 편입 1, 거래소 4(`NASD`, `NYSE`), 국가구분 3. 편입 표시는 0 또는 1이다.
 * 공식 파서 `stocks_info/overseas_index_code.py`(koreainvestment/open-trading-api)의 열 이름과 같다.
 * 비중 열이 없으므로 비중은 null이다(히트맵으로 그리지 않는다).
 *
 * 편입 표시는 미국 주식 줄(`Q`)에서만 읽는다. 다른 나라 줄은 이름이 길어 그 자리까지 글자가 차 있고, 미국 주식 줄도
 * 일부(대부분 AMEX)는 세 칸이 모두 비어 있다(2026-11-23 실제 파일: 13,021줄 중 Q 744줄, 그중 빈칸 100줄). 빈칸은 편입 아님으로 본다.
 * 보수적으로 읽는다(fail closed): 줄 길이가 104바이트가 아니거나 미국 주식 줄의 편입 표시가 0/1도 빈칸도 아니면, 또는 나스닥100 종목 수가
 * [MIN_COUNT]~[MAX_COUNT]를 벗어나면 예외를 던진다. 갱신 서비스가 예외를 받으면 마지막 정상 데이터를 그대로 두고 경고를 남긴다.
 */
object KisOverseasIndexMaster {
    const val SOURCE = "KIS frgn_code.mst"
    const val ROW_BYTES = 104
    const val MIN_COUNT = 95
    const val MAX_COUNT = 110
    private const val REAR = 14
    private const val SYMBOL_FROM = 1
    private const val SYMBOL_TO = 11 // 1..10 (10바이트). 2026-11-23 실제 파일에서 11번 바이트는 영문명의 첫 글자였다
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

    /** 줄바꿈이 있으면 줄 단위로, 없으면 104바이트씩 자른다. 모든 줄이 104바이트여야 한다. */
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
        val flagAt = ROW_BYTES - REAR + 5 // 업종 4 + 다우30 1 다음이 나스닥100 표시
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

    /** `BRKb`는 `BRK.B`로 바꿔 SPY의 모양(S&P500 구성 종목)과 맞춘다. */
    fun symbolOf(code: String): Symbol? {
        val m = CLASS_SUFFIX.matchEntire(code)
        val form = if (m != null) "${m.groupValues[1]}.${m.groupValues[2].uppercase()}" else code.uppercase()
        return runCatching { Symbol(form) }.getOrNull()
    }
}
