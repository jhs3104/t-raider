package com.traid.market.infra.heatmap

import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals

class Kospi200MasterTest {
    /** 실제 kospi_code.mst와 같은 모양의 줄: 단축코드 9 | 표준코드 12 | 이름, 그리고 고정 227자 뒷부분(그룹 2, 섹터업종 18번째, 시가총액 9자는 끝에서 6번째부터). */
    private fun line(
        code: String,
        name: String,
        group: String,
        sector: Char,
        capEok: Long,
    ): String {
        val rear = CharArray(227) { '0' }
        group.forEachIndexed { i, c -> rear[i] = c }
        rear[18] = sector
        val cap = capEok.toString().padStart(9, ' ')
        cap.forEachIndexed { i, c -> rear[212 + i] = c }
        for (i in 221 until 227) rear[i] = ' '
        return code.padEnd(9) + "KR7${code}003".padEnd(12) + name + rear.concatToString()
    }

    private fun zip(vararg lines: String): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use {
            it.putNextEntry(ZipEntry("kospi_code.mst"))
            it.write((lines.joinToString("\r\n") + "\r\n").toByteArray(charset("MS949")))
            it.closeEntry()
        }
        return out.toByteArray()
    }

    @Test
    fun picksStocksFlaggedKospi200WithSectorNameAndMarketCapWeights() {
        val snapshot =
            Kospi200Master.parse(
                zip(
                    line("005930", "삼성전자", "ST", '5', 300),
                    line("207940", "삼성바이오로직스", "ST", 'A', 100),
                    line("000020", "동화약품", "ST", '0', 50),
                    line("069500", "KODEX 200", "EF", '0', 900),
                    line("123456", "ETF가 아닌 이상한 줄", "EF", '5', 900),
                ),
            )

        assertEquals(listOf("005930", "207940"), snapshot.items.map { it.symbol.value })
        assertEquals(listOf("삼성전자", "삼성바이오로직스"), snapshot.items.map { it.name })
        assertEquals(listOf("정보통신", "건강관리"), snapshot.items.map { it.sector })
        assertEquals(75.0, snapshot.items[0].weight!!, 1e-9)
        assertEquals(25.0, snapshot.items[1].weight!!, 1e-9)
        assertEquals(100.0, snapshot.items.sumOf { it.weight!! }, 1e-9)
    }
}
