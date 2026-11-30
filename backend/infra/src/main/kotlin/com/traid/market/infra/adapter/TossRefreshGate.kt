package com.traid.market.infra.adapter

import com.traid.support.toss.TossCredentialProvider
import com.traid.support.toss.TossTokenStore
import org.springframework.beans.factory.ObjectProvider
import org.springframework.stereotype.Component

/**
 * 토스는 토큰을 발급할 때마다 이전 토큰을 무효로 만든다.
 * 토큰을 저장할 수 없으면(마스터 키 없음) 앱과 엔진이 서로의 토큰을 무효로 만들지 않게 주기 갱신을 하지 않는다.
 */
fun interface TossRefreshGate {
    fun allowed(): Boolean
}

@Component
class TossTokenRefreshGate(
    private val tokens: ObjectProvider<TossTokenStore>,
    private val credentials: ObjectProvider<TossCredentialProvider>,
) : TossRefreshGate {
    override fun allowed(): Boolean {
        val store = tokens.ifAvailable ?: return true
        val configured = credentials.ifAvailable?.enabled ?: return true
        return !configured || store.canPersist()
    }
}
