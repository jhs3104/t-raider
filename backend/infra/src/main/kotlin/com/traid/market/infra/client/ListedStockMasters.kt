package com.traid.market.infra.client

import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.market.command.domain.entity.ListedStock
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/**
 * 한투 코스피 종목 마스터(`kospi_code.mst.zip`, cp949, 고정 폭)에서 주식만 꺼낸다.
 * 줄 = 앞부분(단축코드 0~9 | 표준코드 9~21 | 한글 종목명) + 뒷부분 고정 227자. 뒷부분 첫 2자가 증권 그룹 코드다.
 * 형식 근거는 docs/reference/external-apis.md "국내 종목 마스터".
 */
object KospiStockMaster {
    fun parse(zipBytes: ByteArray): List<ListedStock> = KrStockMaster.parse(zipBytes, rearLength = 227, exchange = Exchange.KOSPI)
}

/** 한투 코스닥 종목 마스터(`kosdaq_code.mst.zip`). 코스피와 같은 모양이고 뒷부분만 221자다. */
object KosdaqStockMaster {
    fun parse(zipBytes: ByteArray): List<ListedStock> = KrStockMaster.parse(zipBytes, rearLength = 221, exchange = Exchange.KOSDAQ)
}

private object KrStockMaster {
    private const val SHORT_CODE_END = 9
    private const val STANDARD_CODE_END = 21
    private const val GROUP_LENGTH = 2

    /** 주식(ST), 외국주식(FS), 주식예탁증서(DR). ETF(EF)·ETN(EN)·수익증권(BC)·리츠(RT)·워런트(SW, SR) 등은 뺀다. */
    private val STOCK_GROUPS = setOf("ST", "FS", "DR")
    private const val SPAC = "스팩"

    fun parse(
        zipBytes: ByteArray,
        rearLength: Int,
        exchange: Exchange,
    ): List<ListedStock> {
        val text = unzip(zipBytes) ?: return emptyList()
        return text
            .lineSequence()
            .mapNotNull { parseLine(it, rearLength, exchange) }
            .distinctBy { it.symbol }
            .toList()
    }

    private fun parseLine(
        line: String,
        rearLength: Int,
        exchange: Exchange,
    ): ListedStock? {
        if (line.length <= rearLength + STANDARD_CODE_END) return null
        val front = line.substring(0, line.length - rearLength)
        val group = line.substring(line.length - rearLength, line.length - rearLength + GROUP_LENGTH)
        if (group !in STOCK_GROUPS) return null
        val code = front.substring(0, SHORT_CODE_END).trim()
        val name = front.substring(STANDARD_CODE_END).trim()
        if (code.isEmpty() || name.isEmpty() || SPAC in name) return null
        val symbol = runCatching { Symbol(code) }.getOrNull() ?: return null
        return ListedStock(symbol, name, Market.KR, exchange)
    }
}

/**
 * 한투 해외 종목 마스터(`nasmst.cod.zip`, `nysmst.cod.zip`, `amsmst.cod.zip`; cp949, 탭 구분 24열)에서 주식만 꺼낸다.
 * 세 파일의 열 배치가 같다. 열: 4 티커, 6 한글명, 7 영문명, 8 종류(2 주식, 3 ETF). 형식 근거는 docs/reference/external-apis.md "해외 종목 마스터".
 */
private class UsStockMaster(
    private val exchange: Exchange,
) {
    fun parse(zipBytes: ByteArray): List<ListedStock> {
        val text = unzip(zipBytes) ?: return emptyList()
        return text
            .lineSequence()
            .mapNotNull(::parseLine)
            .distinctBy { it.symbol }
            .toList()
    }

    private fun parseLine(line: String): ListedStock? {
        val cols = line.split('\t')
        if (cols.size < COLUMNS || cols[COL_KIND].trim() != KIND_STOCK) return null
        val name = cols[COL_KOREAN_NAME].trim()
        if (name.isEmpty()) return null
        val symbol = runCatching { Symbol(cols[COL_TICKER].trim()) }.getOrNull() ?: return null
        return ListedStock(symbol, name, Market.US, exchange)
    }

    private companion object {
        const val COLUMNS = 24
        const val COL_TICKER = 4
        const val COL_KOREAN_NAME = 6
        const val COL_KIND = 8
        const val KIND_STOCK = "2"
    }
}

object NasdaqStockMaster {
    private val master = UsStockMaster(Exchange.NASDAQ)

    fun parse(zipBytes: ByteArray): List<ListedStock> = master.parse(zipBytes)
}

object NyseStockMaster {
    private val master = UsStockMaster(Exchange.NYSE)

    fun parse(zipBytes: ByteArray): List<ListedStock> = master.parse(zipBytes)
}

object AmexStockMaster {
    private val master = UsStockMaster(Exchange.AMEX)

    fun parse(zipBytes: ByteArray): List<ListedStock> = master.parse(zipBytes)
}

private fun unzip(zipBytes: ByteArray): String? =
    ZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
        generateSequence { zip.nextEntry }
            .firstOrNull { !it.isDirectory }
            ?.let { String(zip.readBytes(), charset("MS949")) }
    }
