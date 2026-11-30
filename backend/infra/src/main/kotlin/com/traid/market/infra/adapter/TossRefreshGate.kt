package com.traid.market.infra.adapter

import com.traid.support.toss.TossCredentialProvider
import com.traid.support.toss.TossTokenStore
import org.springframework.beans.factory.ObjectProvider
import org.springframework.stereotype.Component

/**
 * 1분 주기 갱신이 토스를 불러도 되는가. 토스는 발급할 때마다 이전 토큰을 무효로 만든다. 토큰을 저장소에 남길 수 없는데(마스터 키 없음,
 * 메모리 저장소) 토스 키가 설정되어 있으면 앱과 엔진이 1분마다 서로의 토큰을 무효로 만들 수 있으므로 주기 갱신을 하지 않는다.
 * 화면 요청이 부르는 갱신은 이 문을 거치지 않는다.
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
        val store = tokens.ifAvailable ?: return true // 토스 어댑터가 없다(fake 프로필 등)
        val configured = credentials.ifAvailable?.enabled ?: return true
        return !configured || store.canPersist()
    }
}
