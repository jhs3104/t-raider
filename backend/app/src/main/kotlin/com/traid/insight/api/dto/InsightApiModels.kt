package com.traid.insight.api.dto

import java.time.Instant

// 화면(web)이 그대로 쓰는 JSON 모양. 필드 이름을 바꾸면 화면이 깨진다.

data class ThemeCandidateDto(
    val name: String,
    val firstSeenAt: Instant,
    val articleCount: Int,
    val status: String,
)

data class ThemeCandidateApproval(
    val name: String,
    val status: String,
)
