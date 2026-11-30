package com.traid.market.infra.client

import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KisOverseasIndexMasterTest {
    private val cp949 = charset("MS949")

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
                    row(symbol = "BRKb", nasdaq = '0', exchange = "NYSE"),
                    row(symbol = "GOOGL"),
                    row(kind = 'N', symbol = "XXXX"),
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
        val other =
            row(kind = 'H', symbol = "HK:7777", industry = "nnov", dow = 'a', nasdaq = 't', sp = 'i', exchange = "SHSE", country = "CH ")
        val snap = KisOverseasIndexMaster.parseNasdaq100(zip(file(nasdaqRows(100) + other)))
        assertEquals(100, snap.items.size)
    }

    @Test
    fun aUsStockRowWithBlankFlagsIsNotAMember() {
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
