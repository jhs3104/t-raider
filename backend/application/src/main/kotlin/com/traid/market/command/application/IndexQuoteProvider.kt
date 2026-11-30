package com.traid.market.command.application

import com.traid.market.command.domain.vo.IndexId
import com.traid.market.command.domain.vo.IndexQuote

interface IndexQuoteProvider {
    fun supports(id: IndexId): Boolean

    fun quote(id: IndexId): IndexQuote
}
