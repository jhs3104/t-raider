package com.traid.market.infra.client

import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.market.command.domain.entity.ListedStock
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ListedStockMastersTest {
    /** 실제 마스터와 같은 모양의 줄: 단축코드 9자 | 표준코드 12자 | 종목명(공백 채움) | 그룹 코드로 시작하는 뒷부분 227자. */
    private fun line(
        code: String,
        name: String,
        group: String,
        rear: Int = 227,
    ) = code.padEnd(9) + "KR7" + code.padEnd(9, '0') + name.padEnd(40) + (group + "1002700130000 NN5YYY").padEnd(rear, ' ')

    private fun zip(vararg lines: String): ByteArray = zipNamed("kospi_code.mst", *lines)

    private fun zipNamed(
        entry: String,
        vararg lines: String,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry(entry))
            z.write(lines.joinToString("\n").toByteArray(charset("MS949")))
            z.closeEntry()
        }
        return out.toByteArray()
    }

    @Test
    fun keepsStocksOnly() {
        val stocks =
            KospiStockMaster.parse(
                zip(
                    line("000660", "SK하이닉스", "ST"),
                    line("005930", "삼성전자", "ST"),
                    line("005935", "삼성전자우", "ST"),
                    line("0000H0", "KODEX 인도Nifty미드캡100", "EF"),
                    line("Q500067", "신한 레버리지 ETN", "EN"),
                    line("F70100034", "수익증권", "BC"),
                    line("088260", "이리츠코크렙", "RT"),
                    line("900140", "엘브이엠씨홀딩스", "FS"),
                ),
            )
        assertEquals(
            listOf(
                ListedStock(Symbol("000660"), "SK하이닉스", Market.KR, Exchange.KOSPI),
                ListedStock(Symbol("005930"), "삼성전자", Market.KR, Exchange.KOSPI),
                ListedStock(Symbol("005935"), "삼성전자우", Market.KR, Exchange.KOSPI),
                ListedStock(Symbol("900140"), "엘브이엠씨홀딩스", Market.KR, Exchange.KOSPI),
            ),
            stocks,
        )
    }

    @Test
    fun dropsSpacsShortLinesAndDuplicates() {
        val stocks =
            KospiStockMaster.parse(
                zip(
                    line("123450", "미래스팩1호", "ST"),
                    "짧은 줄",
                    line("005930", "삼성전자", "ST"),
                    line("005930", "삼성전자", "ST"),
                ),
            )
        assertEquals(listOf(ListedStock(Symbol("005930"), "삼성전자", Market.KR, Exchange.KOSPI)), stocks)
    }

    @Test
    fun kosdaqUsesTheShorterRearPart() {
        val stocks =
            KosdaqStockMaster.parse(
                zipNamed(
                    "kosdaq_code.mst",
                    line("247540", "에코프로비엠", "ST", rear = 221),
                    line("900110", "딥커머스", "FS", rear = 221),
                    line("069500", "KODEX 200", "EF", rear = 221),
                ),
            )
        assertEquals(
            listOf(
                ListedStock(Symbol("247540"), "에코프로비엠", Market.KR, Exchange.KOSDAQ),
                ListedStock(Symbol("900110"), "딥커머스", Market.KR, Exchange.KOSDAQ),
            ),
            stocks,
        )
    }

    @Test
    fun emptyZipGivesEmptyList() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { }
        assertTrue(KospiStockMaster.parse(out.toByteArray()).isEmpty())
    }

    /** 나스닥 마스터와 같은 모양의 줄: 탭 구분 24열. 4 티커, 6 한글명, 7 영문명, 8 종류. */
    private fun nasdaq(
        ticker: String,
        korean: String,
        english: String,
        kind: String,
    ) = listOf("US", "22", "NAS", "나스닥", ticker, "NAS$ticker", korean, english, kind, "USD", "4", "", "1.0")
        .plus(List(11) { "" })
        .joinToString("	")

    @Test
    fun nasdaqKeepsStocksWithKoreanNames() {
        val stocks =
            NasdaqStockMaster.parse(
                zipNamed(
                    "NASMST.COD",
                    nasdaq("NVDA", "엔비디아", "NVIDIA CORP", "2"),
                    nasdaq("AAPL", "애플", "APPLE INC", "2"),
                    nasdaq("SOXX", "ISHARES SEMICONDUCTOR", "ISHARES TRUST ISHARES SEMICONDUCTOR ETF", "3"),
                    nasdaq("ZZZZ", "", "NO KOREAN NAME", "2"),
                    "US	22	짧은 줄",
                ),
            )
        assertEquals(
            listOf(
                ListedStock(Symbol("NVDA"), "엔비디아", Market.US, Exchange.NASDAQ),
                ListedStock(Symbol("AAPL"), "애플", Market.US, Exchange.NASDAQ),
            ),
            stocks,
        )
    }

    @Test
    fun kosdaqUsesShorterRearAndKosdaqExchange() {
        val stocks =
            KosdaqStockMaster.parse(
                zipNamed(
                    "kosdaq_code.mst",
                    line("247540", "에코프로비엠", "ST", rear = 221),
                    line("091990", "셀트리온헬스케어", "ST", rear = 221),
                    line("900110", "딥커머스", "FS", rear = 221),
                    line("123450", "미래스팩1호", "ST", rear = 221),
                    line("0000H0", "KODEX 코스닥150", "EF", rear = 221),
                ),
            )
        assertEquals(
            listOf(
                ListedStock(Symbol("247540"), "에코프로비엠", Market.KR, Exchange.KOSDAQ),
                ListedStock(Symbol("091990"), "셀트리온헬스케어", Market.KR, Exchange.KOSDAQ),
                ListedStock(Symbol("900110"), "딥커머스", Market.KR, Exchange.KOSDAQ),
            ),
            stocks,
        )
    }

    @Test
    fun nyseAndAmexUseTheNasdaqLayoutWithTheirOwnExchange() {
        val nyse =
            NyseStockMaster.parse(
                zipNamed(
                    "NYSMST.COD",
                    nasdaq("A", "애질런트 테크놀로지스", "AGILENT TECHNOLOGIES INC", "2"),
                    nasdaq("SPY", "SPDR S&P500", "SPDR S&P 500 ETF", "3"),
                ),
            )
        val amex =
            AmexStockMaster.parse(
                zipNamed(
                    "AMSMST.COD",
                    nasdaq("BTG", "B2골드", "B2GOLD CORP", "2"),
                    nasdaq("GLD", "SPDR 골드", "SPDR GOLD SHARES", "3"),
                ),
            )
        assertEquals(listOf(ListedStock(Symbol("A"), "애질런트 테크놀로지스", Market.US, Exchange.NYSE)), nyse)
        assertEquals(listOf(ListedStock(Symbol("BTG"), "B2골드", Market.US, Exchange.AMEX)), amex)
    }

    @Test
    fun exchangeMustBelongToTheMarket() {
        org.junit.jupiter.api
            .assertThrows<IllegalArgumentException> { ListedStock(Symbol("NVDA"), "엔비디아", Market.US, Exchange.KOSPI) }
    }
}
