package com.traid.market.infra.adapter

import com.traid.market.command.application.IndexQuoteProvider
import com.traid.market.command.domain.vo.IndexId
import com.traid.market.command.domain.vo.IndexQuote
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component

/** 한투 키(KIS_APP_KEY, KIS_APP_SECRET)가 없으면 코스피200 야간선물 출처가 없다. 화면에는 "출처 미설정"으로 보인다. */
@Component
@Profile("!fake")
@ConditionalOnExpression("'\${traid.kis.app-key:}' == '' or '\${traid.kis.app-secret:}' == ''")
class NightFuturesNotConfigured : IndexQuoteProvider {
    override fun supports(id: IndexId) = id == IndexId.KOSPI200_NIGHT_FUTURES

    override fun quote(id: IndexId) = IndexQuote.unconfigured(id, "출처 미설정")
}
