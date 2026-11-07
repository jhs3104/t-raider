package com.traid.support.kis

import com.traid.support.config.TraidProperties
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KisFuturesMasterTest {
    private fun zip(
        text: String,
        name: String = "fo_idx_code_mts.mst",
    ): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use {
            it.putNextEntry(ZipEntry(name))
            it.write(text.toByteArray(charset("MS949")))
            it.closeEntry()
        }
        return out.toByteArray()
    }

    private val master =
        listOf(
            "1|A01612|KR4A016C0004|F 202612| |00000.00|1|2001|KOSPI200",
            "1|A01703|KR4A017C0003|F 202703| |00000.00|2|2001|KOSPI200",
            "1|A06612|KR4A066C0009|코스닥150 F 202612| |00000.00|1|2003|KOSDAQ150",
            "2|B01612|KR4B016C0004|C 202612 400| |00400.00|1|2001|KOSPI200",
            "1|A09612|KR4A096C0000|한글 선물| |00000.00|1|2009|코스피 미니",
        ).joinToString("\n")

    @Test
    fun picksNearestKospi200FuturesFromMaster() {
        assertEquals("A01612", KisFuturesMaster.nearestKospi200(zip(master)))
    }

    @Test
    fun nullWhenNoMatchOrEmpty() {
        assertNull(KisFuturesMaster.nearestKospi200(zip("1|A06612|KR4A066C0009|x| |0|1|2003|KOSDAQ150")))
        assertNull(KisFuturesMaster.nearestKospi200(zip("")))
    }

    @Test
    fun configuredCodeWinsOverMaster() {
        val resolver = KisFuturesCodeResolver(TraidProperties.Kis("k", "s", nightFuturesCode = " A99999 ")) { error("마스터를 받으면 안 된다") }
        assertEquals("A99999", resolver.resolve())
    }

    @Test
    fun refreshesCodeDaily() {
        // 최근월이 만기되면 마스터의 다음 날 내용이 다른 코드를 가리킨다. 해석은 캐시하지 않고 매번 마스터를 본다.
        var current = zip(master)
        val resolver = KisFuturesCodeResolver(TraidProperties.Kis("k", "s")) { current }
        assertEquals("A01612", resolver.resolve())
        current = zip(master.replace("A01612", "A01703").replace("|2|2001", "|1|2001"))
        assertEquals("A01703", resolver.resolve())
    }
}
