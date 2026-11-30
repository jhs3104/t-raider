package com.traid.market.command.application

import com.traid.market.command.domain.vo.IndexId
import com.traid.market.command.domain.vo.IndexQuote

interface IndexQuoteProvider {
    fun supports(id: IndexId): Boolean

    /** 실패하면 예외를 던진다. 지수판이 잡아서 값 없는 줄로 바꾼다. */
    fun quote(id: IndexId): IndexQuote
}
