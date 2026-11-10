package com.traid.market.query

import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.Symbol

/** 상장 종목 한 줄. name은 한글 종목명(나스닥도 한글명). */
data class ListedStockView(
    val symbol: Symbol,
    val name: String,
    val market: Market,
    /** 상장 거래소. 아직 거래소를 받지 못한 옛 기록은 null. */
    val exchange: Exchange? = null,
)

/** 상장 종목 목록에도 계좌에도 없는 종목의 이름을 외부(토스)에서 찾는다. 못 찾은 종목은 결과에 넣지 않는다. */
fun interface StockNameLookup {
    fun lookup(symbols: Collection<Symbol>): Map<Symbol, String>

    companion object {
        /** 외부 출처가 없을 때. */
        val NONE = StockNameLookup { emptyMap() }
    }
}

/** 다른 영역과 화면에 내놓는 상장 종목 조회. */
interface ListedStockQuery {
    fun all(): List<ListedStockView>

    /** 코드 -> 종목명 한 장. 요청이나 실행마다 한 번만 만들어 쓴다. */
    fun names(): Map<Symbol, String> = all().associate { it.symbol to it.name }

    /** 종목의 거래소. 목록에 없거나 거래소를 모르면 null. */
    fun exchangeOf(
        symbol: Symbol,
        market: Market,
    ): Exchange? = all().firstOrNull { it.symbol == symbol && it.market == market }?.exchange

    /** 종목명이나 코드로 찾는다. 예: "하이닉스" → SK하이닉스, "nvda" → NVDA. */
    fun search(
        text: String,
        limit: Int,
    ): List<ListedStockView>
}

/**
 * 이름·코드 검색 순위. 공백과 대소문자는 무시한다.
 * 코드 일치 > 이름 일치 > 이름 앞부분 > 코드 앞부분 > 이름 포함. 같은 순위면 이름이 짧은 것, 국내 먼저.
 */
object ListedStockSearch {
    fun rank(
        stocks: List<ListedStockView>,
        text: String,
        limit: Int,
    ): List<ListedStockView> {
        val q = normalize(text)
        if (q.isEmpty() || limit <= 0) return emptyList()
        return stocks
            .mapNotNull { s -> score(s, q)?.let { s to it } }
            .sortedWith(compareBy({ it.second }, { it.first.name.length }, { it.first.market.ordinal }, { it.first.symbol.value }))
            .take(limit)
            .map { it.first }
    }

    private fun score(
        s: ListedStockView,
        q: String,
    ): Int? {
        val code = s.symbol.value.uppercase()
        val name = normalize(s.name)
        return when {
            code == q -> EXACT_CODE
            name == q -> EXACT_NAME
            name.startsWith(q) -> NAME_PREFIX
            code.startsWith(q) -> CODE_PREFIX
            name.contains(q) -> NAME_CONTAINS
            else -> null
        }
    }

    private fun normalize(raw: String) = raw.filterNot { it.isWhitespace() }.uppercase()

    private const val EXACT_CODE = 0
    private const val EXACT_NAME = 1
    private const val NAME_PREFIX = 2
    private const val CODE_PREFIX = 3
    private const val NAME_CONTAINS = 4
}

/** 종목명 규칙: 계좌(보유·관심·지수 구성)에 있는 이름이 먼저, 없으면 상장 종목 이름. 둘 다 없으면 호출한 쪽이 코드를 쓴다. */
fun ListedStockQuery.namesWithAccount(accountNames: Map<Symbol, String>): Map<Symbol, String> =
    names() + accountNames.filterValues { it.isNotBlank() }
