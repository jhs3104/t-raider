package com.traid.market.infra.heatmap

import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 파일은 시험 안에서 바이트로 만든다. 실제로 내려받지 않는다. */
class KisOverseasIndexMasterTest {
    private val cp949 = charset("MS949")

    /** 104바이트 한 줄: 종류 1, 종목 10, 이름 79(영문명과 한글명, cp949로 채움), 업종 4, 다우30 1, 나스닥100 1, S&P500 1, 거래소 4, 국가 3. */
    private fun row(
        kind: Char = 'Q',
        symbol: String,
        name: String = "Name $symbol 이름",
        industry: String = "CPR ",
        dow: Char = '0',
        nasdaq: Char = '1',
        sp: Char = '1',
        exchange: String = "NASD",
        country: String = "501",
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(kind.code)
        out.write(symbol.padEnd(10).toByteArray(Charsets.US_ASCII))
        val nameBytes = name.toByteArray(cp949)
        out.write(nameBytes)
        repeat(79 - nameBytes.size) { out.write(' '.code) }
        out.write((industry + dow + nasdaq + sp + exchange + country).toByteArray(Charsets.US_ASCII))
        return out.toByteArray().also { assertEquals(104, it.size) }
    }

    private fun zip(
        content: ByteArray,
        entry: String = "frgn_code.mst",
    ): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use {
            it.putNextEntry(ZipEntry(entry))
            it.write(content)
            it.closeEntry()
        }
        return bos.toByteArray()
    }

    private fun file(
        rows: List<ByteArray>,
        sep: String = "\r\n",
    ): ByteArray = rows.fold(ByteArray(0)) { a, r -> a + r + sep.toByteArray() }

    private fun nasdaqRows(n: Int) = (1..n).map { row(symbol = "T%03d".format(it)) }

    @Test
    fun readsTheNasdaq100FlagAndNormalizesTheClassSuffix() {
        val rows =
            nasdaqRows(100) +
                listOf(
                    row(symbol = "AAPL", dow = '1'),
                    row(symbol = "BRKb", nasdaq = '0', exchange = "NYSE"), // S&P500만: 나스닥100이 아니다
                    row(symbol = "GOOGL"),
                    row(kind = 'N', symbol = "XXXX"), // 미국 주식이 아닌 종류
                    row(symbol = "MSFT", name = "마이크로소프트"),
                )
        val snap = KisOverseasIndexMaster.parseNasdaq100(zip(file(rows)))
        val symbols = snap.items.map { it.symbol.value }
        assertEquals(103, symbols.size)
        assertTrue("AAPL" in symbols && "GOOGL" in symbols && "MSFT" in symbols)
        assertTrue("BRK.B" !in symbols && "BRKB" !in symbols && "XXXX" !in symbols)
        assertEquals("마이크로소프트", snap.items.single { it.symbol.value == "MSFT" }.name)
        assertTrue(snap.items.all { it.weight == null })
        assertEquals("KIS frgn_code.mst", snap.source)
    }

    @Test
    fun theClassSuffixBecomesTheSpyForm() {
        assertEquals("BRK.B", KisOverseasIndexMaster.symbolOf("BRKb")?.value)
        assertEquals("BF.B", KisOverseasIndexMaster.symbolOf("BFb")?.value)
        assertEquals("AAPL", KisOverseasIndexMaster.symbolOf("AAPL")?.value)
        assertNull(KisOverseasIndexMaster.symbolOf("bad symbol!"))
    }

    @Test
    fun aFileWithoutNewlinesIsReadInFixedChunks() {
        val bytes = nasdaqRows(101).fold(ByteArray(0)) { a, r -> a + r }
        assertEquals(101, KisOverseasIndexMaster.parseNasdaq100(zip(bytes)).items.size)
    }

    @Test
    fun aCountOutsideNinetyFiveToOneHundredTenIsRefused() {
        assertFailsWith<IllegalStateException> { KisOverseasIndexMaster.parseNasdaq100(zip(file(nasdaqRows(94)))) }
        assertFailsWith<IllegalStateException> { KisOverseasIndexMaster.parseNasdaq100(zip(file(nasdaqRows(111)))) }
        assertEquals(95, KisOverseasIndexMaster.parseNasdaq100(zip(file(nasdaqRows(95)))).items.size)
        assertEquals(110, KisOverseasIndexMaster.parseNasdaq100(zip(file(nasdaqRows(110)))).items.size)
    }

    @Test
    fun aRowThatIsNotOneHundredFourBytesIsRefused() {
        val short = nasdaqRows(100) + row(symbol = "AAPL").copyOf(103)
        assertFailsWith<IllegalStateException> { KisOverseasIndexMaster.parseNasdaq100(zip(file(short))) }
        val lopsided = (nasdaqRows(100).fold(ByteArray(0)) { a, r -> a + r }) + ByteArray(5)
        assertFailsWith<IllegalStateException> { KisOverseasIndexMaster.parseNasdaq100(zip(lopsided)) }
    }

    @Test
    fun aFlagThatIsNotZeroOrOneIsRefused() {
        val bad = nasdaqRows(100) + row(symbol = "ZZZZ", nasdaq = 'X')
        assertFailsWith<IllegalStateException> { KisOverseasIndexMaster.parseNasdaq100(zip(file(bad))) }
    }

    @Test
    fun rowsOfOtherKindsAreIgnoredEvenWhenTheirTextRunsIntoTheFlagColumns() {
        // 실제 파일의 홍콩·중국 줄은 이름이 길어 편입 표시 자리까지 글자가 찬다(예: "...Closed" + "SHSECH ").
        val other =
            row(kind = 'H', symbol = "HK:7777", industry = "nnov", dow = 'a', nasdaq = 't', sp = 'i', exchange = "SHSE", country = "CH ")
        val snap = KisOverseasIndexMaster.parseNasdaq100(zip(file(nasdaqRows(100) + other)))
        assertEquals(100, snap.items.size)
    }

    @Test
    fun aUsStockRowWithBlankFlagsIsNotAMember() {
        // 실제 파일의 미국 주식 줄 중 일부(대부분 AMEX)는 업종과 세 편입 표시가 모두 빈칸이다.
        val blank = row(symbol = "AMEXONLY", industry = "    ", dow = ' ', nasdaq = ' ', sp = ' ', exchange = "AMEX")
        val snap = KisOverseasIndexMaster.parseNasdaq100(zip(file(nasdaqRows(100) + blank)))
        assertEquals(100, snap.items.size)
        assertTrue(snap.items.none { it.symbol.value == "AMEXONLY" })
    }

    @Test
    fun aUsStockRowWithAPartlyBlankOrOddFlagIsRefused() {
        val odd = row(symbol = "ODD", dow = '0', nasdaq = ' ', sp = '1')
        assertFailsWith<IllegalStateException> { KisOverseasIndexMaster.parseNasdaq100(zip(file(nasdaqRows(100) + odd))) }
    }

    @Test
    fun theNameRightAfterATenByteCodeDoesNotLeakIntoTheSymbol() {
        // 실제 파일: "QAAPL      Apple ..." 처럼 종목 코드 10바이트 바로 뒤에 영문명이 붙는다.
        val rows =
            nasdaqRows(99) + row(symbol = "GOOGL", name = "Alphabet Inc Class A 알파벳 A") + row(symbol = "ABCDEFGHIJ", name = "Ten Char Code")
        val symbols = KisOverseasIndexMaster.parseNasdaq100(zip(file(rows, sep = "\n"))).items.map { it.symbol.value }
        assertTrue("GOOGL" in symbols && "ABCDEFGHIJ" in symbols, symbols.toString())
    }

    @Test
    fun anEmptyZipIsRefused() {
        assertFailsWith<IllegalStateException> { KisOverseasIndexMaster.parseNasdaq100(zip(ByteArray(0))) }
        assertFailsWith<IllegalStateException> {
            KisOverseasIndexMaster.parseNasdaq100(ByteArrayOutputStream().also { ZipOutputStream(it).close() }.toByteArray())
        }
    }
}
