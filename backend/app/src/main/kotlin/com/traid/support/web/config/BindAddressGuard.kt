package com.traid.support.web.config

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.net.InetAddress

/**
 * 서버가 받는 주소가 루프백이 아니면 기동하지 않는다. SERVER_ADDRESS를 빈 값으로 내보내면 모든 주소에 묶이기 때문에
 * 빈 값도 막는다. 일부러 열 때만 TRAID_ALLOW_NON_LOOPBACK=true로 허용한다.
 */
@Component
class BindAddressGuard(
    @Value("\${server.address:}") address: String?,
    @Value("\${traid.allow-non-loopback:false}") allowNonLoopback: Boolean,
) {
    init {
        check(allowNonLoopback || isLoopback(address)) {
            "서버 주소가 루프백이 아니다. SERVER_ADDRESS를 127.0.0.1로 두거나, 일부러 열 때만 TRAID_ALLOW_NON_LOOPBACK=true를 설정하라"
        }
    }

    companion object {
        fun isLoopback(address: String?): Boolean {
            if (address.isNullOrBlank()) return false
            return runCatching { InetAddress.getByName(address.trim()).isLoopbackAddress }.getOrDefault(false)
        }
    }
}
