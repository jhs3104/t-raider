package com.traid.market.infra

import com.traid.market.command.application.IndexQuoteProvider
import com.traid.market.command.domain.IndexId
import com.traid.market.command.domain.IndexQuote
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component

/** 코스피200 야간선물은 확인된 출처가 없다(external-apis.md). 화면에는 "출처 미설정"으로 보인다. */
@Component
@Profile("!fake")
class NightFuturesNotConfigured : IndexQuoteProvider {
    override fun supports(id: IndexId) = id == IndexId.KOSPI200_NIGHT_FUTURES

    override fun quote(id: IndexId) = IndexQuote.unconfigured(id, "출처 미설정")
}
