package com.traid.support.web.controller

import com.traid.support.toss.TossCredentialProvider
import com.traid.support.toss.TossCredentialService
import com.traid.support.web.dto.TossCredentialRequest
import com.traid.support.web.dto.TossCredentialStatusDto
import com.traid.support.web.error.ApiStatusException
import com.traid.support.web.error.BadRequestException
import org.springframework.beans.factory.ObjectProvider
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/**
 * 토스 키 관리. 로컬 전용 검사는 LocalOnlyApiFilter가 /api 전체에 건다. 비밀은 응답에도 로그에도 내지 않는다.
 * 키를 저장하기 전에 그 키로 토큰을 발급해 보고, 실패하면 저장하지 않는다.
 */
@RestController
class TossCredentialController(
    private val credentials: TossCredentialProvider,
    private val service: ObjectProvider<TossCredentialService>,
) {
    @GetMapping("/api/settings/toss-credential")
    fun status(): TossCredentialStatusDto = state()

    @PutMapping("/api/settings/toss-credential")
    fun put(
        @RequestBody body: TossCredentialRequest,
    ): TossCredentialStatusDto {
        val id = body.clientId.trim()
        val secret = body.clientSecret.trim()
        if (id.isEmpty() || secret.isEmpty()) throw BadRequestException(INVALID)
        val svc = service.ifAvailable ?: throw ApiStatusException(HttpStatus.SERVICE_UNAVAILABLE, "이 실행 모드에서는 토스 키를 바꿀 수 없습니다")
        try {
            svc.replace(id, secret, body.replaceUnreadable)
        } catch (e: Exception) {
            // 원인에 키나 토큰이 들어 있을 수 있어 종류도 알리지 않는다.
            throw BadRequestException(INVALID)
        }
        return state()
    }

    @DeleteMapping("/api/settings/toss-credential")
    fun delete(): TossCredentialStatusDto {
        credentials.delete()
        return state()
    }

    private fun state(): TossCredentialStatusDto {
        val c = credentials.current()
        return TossCredentialStatusDto(c != null, credentials.source(), c?.hint, c?.updatedAt)
    }

    private companion object {
        const val INVALID = "토스 키를 확인하지 못했습니다. 값을 다시 확인해 주세요"
    }
}
