package com.traid.support.web

import com.traid.support.toss.CredentialSource
import com.traid.support.toss.TossCredentialProvider
import com.traid.support.toss.TossCredentialService
import jakarta.servlet.http.HttpServletRequest
import org.springframework.beans.factory.ObjectProvider
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import java.net.InetAddress
import java.time.Instant

data class TossCredentialStatusDto(
    val configured: Boolean,
    val source: CredentialSource,
    val clientIdHint: String?,
    val updatedAt: Instant?,
)

/** 비밀을 담는 요청이라 toString에 값을 넣지 않는다. */
data class TossCredentialRequest(
    val clientId: String = "",
    val clientSecret: String = "",
) {
    override fun toString() = "TossCredentialRequest(***)"
}

/**
 * 토스 키 관리. 루프백에서 온 요청만 받는다(그 밖은 403). 비밀은 응답에도 로그에도 내지 않는다.
 * 키를 저장하기 전에 그 키로 토큰을 발급해 보고, 실패하면 저장하지 않는다.
 */
@RestController
class TossCredentialController(
    private val credentials: TossCredentialProvider,
    private val service: ObjectProvider<TossCredentialService>,
) {
    @GetMapping("/api/settings/toss-credential")
    fun status(request: HttpServletRequest): TossCredentialStatusDto {
        requireLoopback(request)
        return status()
    }

    @PutMapping("/api/settings/toss-credential")
    fun put(
        request: HttpServletRequest,
        @RequestBody body: TossCredentialRequest,
    ): TossCredentialStatusDto {
        requireLoopback(request)
        val id = body.clientId.trim()
        val secret = body.clientSecret.trim()
        if (id.isEmpty() || secret.isEmpty()) throw BadRequestException(INVALID)
        val svc = service.ifAvailable ?: throw ApiStatusException(HttpStatus.SERVICE_UNAVAILABLE, "이 실행 모드에서는 토스 키를 바꿀 수 없습니다")
        try {
            svc.replace(id, secret)
        } catch (e: Exception) {
            // 원인에 키나 토큰이 들어 있을 수 있어 종류도 알리지 않는다.
            throw BadRequestException(INVALID)
        }
        return status()
    }

    @DeleteMapping("/api/settings/toss-credential")
    fun delete(request: HttpServletRequest): TossCredentialStatusDto {
        requireLoopback(request)
        credentials.delete()
        return status()
    }

    private fun status(): TossCredentialStatusDto {
        val c = credentials.current()
        return TossCredentialStatusDto(c != null, c?.source ?: CredentialSource.NONE, c?.hint, c?.updatedAt)
    }

    private fun requireLoopback(request: HttpServletRequest) {
        val loopback = runCatching { InetAddress.getByName(request.remoteAddr).isLoopbackAddress }.getOrDefault(false)
        if (!loopback) throw ApiStatusException(HttpStatus.FORBIDDEN, "이 기계에서만 쓸 수 있습니다")
    }

    private companion object {
        const val INVALID = "토스 키를 확인하지 못했습니다. 값을 다시 확인해 주세요"
    }
}
