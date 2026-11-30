package com.traid.market.infra.adapter

import com.traid.market.command.application.IndexQuoteProvider
import com.traid.market.command.domain.vo.IndexId
import com.traid.market.command.domain.vo.IndexQuote
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component

@Component
@Profile("!fake")
@ConditionalOnExpression("'\${traid.kis.app-key:}' == '' or '\${traid.kis.app-secret:}' == ''")
class NightFuturesNotConfigured : IndexQuoteProvider {
    override fun supports(id: IndexId) = id == IndexId.KOSPI200_NIGHT_FUTURES

    override fun quote(id: IndexId) = IndexQuote.unconfigured(id, "출처 미설정")
}
