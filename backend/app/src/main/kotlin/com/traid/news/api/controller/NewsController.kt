package com.traid.news.api.controller

import com.traid.account.query.AccountQuery
import com.traid.common.Market
import com.traid.news.query.ArticleFilter
import com.traid.news.query.ArticleQuery
import com.traid.support.web.assembler.OverviewAssembler
import com.traid.support.web.dto.NewsItemDto
import com.traid.support.web.error.BadRequestException
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
class NewsController(
    private val articles: ArticleQuery,
    private val account: AccountQuery,
    private val assembler: OverviewAssembler,
) {
    @GetMapping("/api/news")
    fun news(
        @RequestParam(required = false) verdict: String?,
        @RequestParam(required = false) market: String?,
        @RequestParam(defaultValue = "false") owned: Boolean,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "30") size: Int,
    ): List<NewsItemDto> {
        if (verdict != null && verdict !in VERDICTS) throw BadRequestException("verdict는 POSITIVE, NEGATIVE, WITHHELD 중 하나여야 합니다")
        val m = market?.let { v -> Market.entries.firstOrNull { it.name == v } ?: throw BadRequestException("market은 KR 또는 US여야 합니다") }
        if (page < 0 || size !in 1..MAX_SIZE) throw BadRequestException("page는 0 이상, size는 1~$MAX_SIZE 이어야 합니다")
        val filter = ArticleFilter(market = m, symbols = if (owned) account.ownedSymbols() else null)
        if (verdict == null) return assembler.newsItems(articles.recent(filter, page, size))
        val lookups = assembler.newsLookups()

        // 판정은 news 밖에 있어 DB에서 못 거른다. 기사를 묶음으로 읽어 가며 맞는 것만 모은다.
        val matches = mutableListOf<NewsItemDto>()
        val needed = (page + 1) * size
        var scan = 0
        while (matches.size < needed && scan < MAX_SCAN_PAGES) {
            val batch = articles.recent(filter, scan, SCAN_SIZE)
            matches += assembler.newsItems(batch, lookups).filter { matches(it, verdict) }
            if (batch.size < SCAN_SIZE) break
            scan++
        }
        return matches.drop(page * size).take(size)
    }

    private fun matches(
        item: NewsItemDto,
        verdict: String,
    ): Boolean {
        val j = item.judgment ?: return false
        return if (verdict == "WITHHELD") j.withheld else !j.withheld && j.verdict == verdict
    }

    private companion object {
        val VERDICTS = setOf("POSITIVE", "NEGATIVE", "WITHHELD")
        const val MAX_SIZE = 100
        const val SCAN_SIZE = 100
        const val MAX_SCAN_PAGES = 20
    }
}
