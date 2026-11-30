package com.traid.support.web.dto

import com.traid.support.toss.CredentialSource
import java.time.Instant

// 화면(web)이 그대로 쓰는 JSON 모양. 필드 이름을 바꾸면 화면이 깨진다.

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
    /** 저장된 키를 풀 수 없을 때 새 키로 바꾸겠다는 명시. */
    val replaceUnreadable: Boolean = false,
) {
    override fun toString() = "TossCredentialRequest(***)"
}
