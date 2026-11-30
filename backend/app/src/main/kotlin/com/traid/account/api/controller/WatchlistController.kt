package com.traid.account.api.controller

import com.traid.account.api.dto.WatchlistItemDto
import com.traid.account.api.dto.WatchlistRequest
import com.traid.account.command.application.WatchlistService
import com.traid.account.query.AccountQuery
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.support.web.error.BadRequestException
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
class WatchlistController(
    private val service: WatchlistService,
    private val account: AccountQuery,
) {
    @GetMapping("/api/watchlist")
    fun list() = account.watchlist().map { WatchlistItemDto(it.symbol.value, it.market.name, it.name, it.addedAt) }

    @PostMapping("/api/watchlist")
    fun add(
        @RequestBody request: WatchlistRequest,
    ): List<WatchlistItemDto> {
        val symbol = parseSymbol(request.symbol.orEmpty())
        val market =
            Market.entries.firstOrNull { it.name == request.market }
                ?: throw BadRequestException("시장은 KR 또는 US여야 합니다")
        val name = request.name?.trim().orEmpty()
        if (name.isEmpty()) throw BadRequestException("종목 이름이 필요합니다")
        service.add(symbol, market, name)
        return list()
    }

    @DeleteMapping("/api/watchlist/{symbol}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun remove(
        @PathVariable symbol: String,
    ) = service.remove(parseSymbol(symbol))

    private fun parseSymbol(raw: String): Symbol =
        try {
            Symbol(raw.trim())
        } catch (_: IllegalArgumentException) {
            throw BadRequestException("종목 코드가 올바르지 않습니다")
        }
}
