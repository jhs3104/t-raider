package com.traid.account.infra.file

import com.traid.common.Market
import com.traid.common.Symbol
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IndexMembersFileLoaderTest {
    private val loader = IndexMembersFileLoader()

    @Test
    fun indexMembersLoaderSkipsCommentAndBlankLines() {
        val lines =
            listOf("# 사용자가 채운다", "symbol,name", "", "  ", "005930,삼성전자", "bad symbol!,이상함", "000660,SK하이닉스", "noname")
        val result = loader.parse(lines, Market.KR)
        assertEquals(listOf(Symbol("005930"), Symbol("000660")), result.map { it.symbol })
        assertTrue(result.all { it.market == Market.KR })
        assertEquals("삼성전자", result[0].name)
    }

    @Test
    fun shippedFilesAreEmptyTemplates() {
        assertEquals(emptyList(), loader.members())
    }
}
